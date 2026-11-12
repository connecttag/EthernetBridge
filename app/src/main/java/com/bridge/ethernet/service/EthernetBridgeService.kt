package com.bridge.ethernet.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.bridge.ethernet.EthernetBridgeApp
import com.bridge.ethernet.R
import com.bridge.ethernet.model.WireGuardMode
import com.bridge.ethernet.ui.MainActivity
import com.bridge.ethernet.vpn.VpnTunnelStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

class EthernetBridgeService : Service() {

    companion object {
        const val CHANNEL_ID = "ethernet_bridge_channel"
        const val NOTIFICATION_ID = 3001
        const val ACTION_START = "com.bridge.ethernet.ACTION_START"
        const val ACTION_STOP = "com.bridge.ethernet.ACTION_STOP"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val app: EthernetBridgeApp
        get() = application as EthernetBridgeApp

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        syncPowerLocks(app.settings.value.keepCpuAwake)
        observeStatesForNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            app.stopBridgeRuntime()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        syncPowerLocks(app.settings.value.keepCpuAwake)
        promoteToForeground(buildStatusNotification())
        if (intent?.action == ACTION_START || !app.relayEngine.stats.value.isRunning) {
            app.startBridgeRuntime()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        releasePowerLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeStatesForNotification() {
        serviceScope.launch {
            combine(
                app.ethernetMonitor.interfaceInfo,
                app.relayEngine.stats,
                app.vpnController.state,
                app.settings
            ) { _, _, _, currentSettings ->
                syncPowerLocks(currentSettings.keepCpuAwake)
                buildStatusNotification()
            }.collect { notification ->
                val nm = getSystemService(NotificationManager::class.java)
                nm?.notify(NOTIFICATION_ID, notification)
                delay(500)
            }
        }
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildStatusNotification(): Notification {
        val ethInfo = app.ethernetMonitor.interfaceInfo.value
        val ethText = if (ethInfo.connected) {
            getString(R.string.eth_status_connected, ethInfo.interfaceName)
        } else {
            getString(R.string.eth_status_disconnected)
        }

        val activeRuleCount = app.settings.value.rules.count { it.enabled }
        val vpnSnap = app.vpnController.state.value
        val vpnText = if (!app.vpnController.isWireGuardFlavor || app.settings.value.wireGuardMode == WireGuardMode.WITHOUT_WIREGUARD) {
            getString(R.string.vpn_status_disabled)
        } else {
            when (vpnSnap.status) {
                VpnTunnelStatus.UP -> if (vpnSnap.tunnelIp.isNotBlank()) {
                    "${getString(R.string.vpn_status_up)} (${vpnSnap.tunnelIp})"
                } else {
                    getString(R.string.vpn_status_up)
                }
                VpnTunnelStatus.STARTING -> getString(R.string.vpn_status_starting)
                VpnTunnelStatus.DOWN, VpnTunnelStatus.DISABLED -> getString(R.string.vpn_status_down)
                VpnTunnelStatus.FAILED -> getString(R.string.vpn_status_failed, vpnSnap.errorCode)
            }
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, EthernetBridgeService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ethernet_bridge)
            .setContentTitle(getString(R.string.notif_title_running))
            .setContentText(getString(R.string.notif_text_status, ethText, activeRuleCount, vpnText))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, getString(R.string.action_stop_bridge), stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)
    }

    @Suppress("DEPRECATION")
    private fun syncPowerLocks(shouldKeepAwake: Boolean) {
        if (shouldKeepAwake) {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EthernetBridge::WakeLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
            if (wifiLock?.isHeld != true) {
                val wm = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(lockMode, "EthernetBridge::WifiLock")?.apply {
                    setReferenceCounted(false)
                    runCatching { acquire() }
                }
            }
        } else {
            releasePowerLocks()
        }
    }

    private fun releasePowerLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        }
        wifiLock = null
    }
}
