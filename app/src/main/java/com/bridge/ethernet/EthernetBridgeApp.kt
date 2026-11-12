package com.bridge.ethernet

import android.app.Application
import android.content.Intent
import com.bridge.ethernet.model.DiscoveredEthernetDevice
import com.bridge.ethernet.model.EthernetBridgePreferences
import com.bridge.ethernet.model.EthernetBridgeSettings
import com.bridge.ethernet.model.PortForwardRule
import com.bridge.ethernet.model.RelayProtocol
import com.bridge.ethernet.model.WireGuardMode
import com.bridge.ethernet.model.EthernetNetworkPolicy
import com.bridge.ethernet.network.EthernetInterfaceMonitor
import com.bridge.ethernet.network.ManagedEthernetLink
import com.bridge.ethernet.relay.EthernetRelayEngine
import com.bridge.ethernet.service.EthernetBridgeService
import com.bridge.ethernet.vpn.FlavorVpnProvider
import com.bridge.ethernet.vpn.VpnBridgeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class EthernetBridgeApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val preferences by lazy { EthernetBridgePreferences(this) }

    private val _settings = MutableStateFlow(EthernetBridgeSettings())
    val settings: StateFlow<EthernetBridgeSettings> = _settings.asStateFlow()

    val ethernetMonitor by lazy { EthernetInterfaceMonitor(this) }
    val relayEngine by lazy { EthernetRelayEngine(this, ethernetMonitor, appScope) }
    val vpnController: VpnBridgeController by lazy { FlavorVpnProvider.create(this, appScope) }

    @Volatile
    private var pausedByDisconnect = false

    override fun onCreate() {
        super.onCreate()
        val loaded = deduplicateRulePorts(preferences.load())
        _settings.value = if (!vpnController.isWireGuardFlavor) {
            loaded.copy(wireGuardMode = WireGuardMode.WITHOUT_WIREGUARD)
        } else {
            loaded
        }
        preferences.save(_settings.value)
        ethernetMonitor.refresh()
        observeEthernetLinkChanges()

        if (vpnController.isWireGuardFlavor) {
            appScope.launch {
                vpnController.loadSavedConfigText()
            }
            vpnController.installAlwaysOnHook()
        }
    }

    private fun deduplicateRulePorts(settings: EthernetBridgeSettings): EthernetBridgeSettings {
        val seenActivePorts = mutableSetOf<Pair<com.bridge.ethernet.model.RelayProtocol, Int>>()
        val deduplicatedReversed = settings.rules.asReversed().map { rule ->
            if (!rule.enabled) {
                rule
            } else {
                val key = rule.protocol to rule.listenPort
                if (seenActivePorts.add(key)) {
                    rule
                } else {
                    rule.copy(enabled = false)
                }
            }
        }
        return settings.copy(rules = deduplicatedReversed.asReversed())
    }

    private fun observeEthernetLinkChanges() {
        appScope.launch {
            while (isActive) { ethernetMonitor.refresh(); delay(2_000) }
        }
        appScope.launch {
            var lastConnected = false
            ethernetMonitor.interfaceInfo.collect { info ->
                if (info.connected && !lastConnected) {
                    val current = _settings.value
                    if (current.autoStartOnEthernetLink || pausedByDisconnect || relayEngine.stats.value.isRunning) {
                        pausedByDisconnect = false
                        runCatching {
                            val serviceIntent = Intent(this@EthernetBridgeApp, EthernetBridgeService::class.java).apply {
                                action = EthernetBridgeService.ACTION_START
                            }
                            startForegroundService(serviceIntent)
                        }.onFailure {
                            startBridgeRuntime()
                        }
                    }
                } else if (!info.connected && lastConnected) {
                    if (_settings.value.pauseOnEthernetDisconnect && relayEngine.stats.value.isRunning) {
                        pausedByDisconnect = true
                        relayEngine.stop()
                    }
                }
                lastConnected = info.connected
            }
        }
        // Connection Watchdog
        appScope.launch {
            while (isActive) {
                val intervalMs = _settings.value.watchdogIntervalSec.coerceIn(5, 120) * 1000L
                delay(intervalMs)
                val current = _settings.value
                if (!current.enableConnectionWatchdog || !relayEngine.stats.value.isRunning) continue
                ethernetMonitor.refresh()
                val info = ethernetMonitor.interfaceInfo.value
                if (!info.connected) continue

                val hasValidIp = info.ipv4Addresses.any {
                    val clean = it.substringBefore('/').trim()
                    ManagedEthernetLink.isValidUnicastIpv4(clean) && !clean.startsWith("169.254.")
                }
                if (current.autoConfigureStaticIp && !hasValidIp) {
                    val res = ManagedEthernetLink.applySettings(this@EthernetBridgeApp, current, info.ipv4Addresses)
                    res.onSuccess { assigned ->
                        ethernetMonitor.updateStaticIpStatus(assigned)
                        relayEngine.appendExternalLog(getString(R.string.log_watchdog_recovered_ip, assigned))
                    }
                }

                val enabledCount = current.rules.count { it.enabled && EthernetNetworkPolicy.ruleValid(it) }
                if (enabledCount > 0 && relayEngine.stats.value.listeningRules < enabledCount) {
                    relayEngine.appendExternalLog(getString(R.string.log_watchdog_restarting_rules))
                    relayEngine.start(current)
                }
            }
        }
    }

    fun updateSettings(updated: EthernetBridgeSettings) {
        val normalized = if (!vpnController.isWireGuardFlavor) {
            updated.copy(wireGuardMode = WireGuardMode.WITHOUT_WIREGUARD)
        } else {
            updated
        }
        _settings.value = normalized
        preferences.save(normalized)
    }

    fun resetSettingsToDefault() {
        updateSettings(EthernetBridgeSettings())
    }

    fun exportSettingsJson(): String =
        preferences.exportJson(_settings.value)

    fun importSettingsJson(rawJson: String): Result<Unit> =
        preferences.importJson(rawJson).map { imported ->
            val deduplicated = deduplicateRulePorts(imported)
            updateSettings(deduplicated)
            if (relayEngine.stats.value.isRunning) {
                appScope.launch { relayEngine.start(_settings.value) }
            }
        }

    fun applyDiscoveredDevice(device: DiscoveredEthernetDevice) {
        val current = _settings.value
        val portMappings = mapOf(
            80 to Triple("HTTP", RelayProtocol.TCP, 8080),
            554 to Triple("RTSP", RelayProtocol.TCP, 8554),
            8000 to Triple("SDK", RelayProtocol.TCP, 8000),
            443 to Triple("HTTPS", RelayProtocol.TCP, 8443),
            22 to Triple("SSH", RelayProtocol.TCP, 2222)
        )
        val generatedRules = device.openPorts.mapNotNull { targetPort ->
            val spec = portMappings[targetPort] ?: Triple("TCP-$targetPort", RelayProtocol.TCP, targetPort.coerceAtLeast(1024))
            PortForwardRule(
                id = "auto-${device.ip}-$targetPort",
                name = "${spec.first}-${device.ip.substringAfterLast('.')}",
                protocol = spec.second,
                listenPort = spec.third,
                targetIp = device.ip,
                targetPort = targetPort,
                bindOutboundToEthernet = true,
                enabled = true
            )
        }
        val merged = deduplicateRulePorts(
            current.copy(
                ethernetPeerAddress = device.ip,
                rules = current.rules.filterNot { existing ->
                    generatedRules.any { it.protocol == existing.protocol && it.listenPort == existing.listenPort }
                } + generatedRules
            )
        )
        updateSettings(merged)
        if (relayEngine.stats.value.isRunning) {
            appScope.launch { relayEngine.start(merged) }
        }
    }

    fun addRule(rule: PortForwardRule) {
        if (!EthernetNetworkPolicy.ruleValid(rule)) return
        val current = _settings.value
        val existingAdjusted = if (rule.enabled) {
            current.rules.map { existing ->
                if (existing.id != rule.id && existing.protocol == rule.protocol && existing.listenPort == rule.listenPort) {
                    existing.copy(enabled = false)
                } else {
                    existing
                }
            }
        } else {
            current.rules
        }
        val updated = current.copy(rules = if (existingAdjusted.any { it.id == rule.id }) {
            existingAdjusted.map { if (it.id == rule.id) rule else it }
        } else existingAdjusted + rule)
        updateSettings(updated)
        if (relayEngine.stats.value.isRunning) {
            appScope.launch { relayEngine.start(updated) }
        }
    }

    fun toggleRuleEnabled(ruleId: String, enabled: Boolean) {
        val current = _settings.value
        val targetRule = current.rules.firstOrNull { it.id == ruleId }
        val updatedRules = current.rules.map { rule ->
            when {
                rule.id == ruleId -> rule.copy(enabled = enabled)
                enabled && targetRule != null &&
                    rule.protocol == targetRule.protocol &&
                    rule.listenPort == targetRule.listenPort -> rule.copy(enabled = false)
                else -> rule
            }
        }
        val updated = current.copy(rules = updatedRules)
        updateSettings(updated)
        if (relayEngine.stats.value.isRunning) {
            appScope.launch { relayEngine.start(updated) }
        }
    }

    fun removeRule(ruleId: String) {
        val current = _settings.value
        val updated = current.copy(rules = current.rules.filterNot { it.id == ruleId })
        updateSettings(updated)
        if (relayEngine.stats.value.isRunning) {
            appScope.launch { relayEngine.start(updated) }
        }
    }

    fun ensureStaticEthernetIpNow(onResult: (Result<String>) -> Unit = {}) {
        appScope.launch {
            ethernetMonitor.refresh()
            val result = if (!ethernetMonitor.interfaceInfo.value.connected) {
                Result.failure(IllegalStateException("ETHERNET_ADAPTER_NOT_CONNECTED"))
            } else ManagedEthernetLink.applySettings(
                this@EthernetBridgeApp, _settings.value,
                ethernetMonitor.interfaceInfo.value.ipv4Addresses
            )
            result.onSuccess { assigned ->
                ethernetMonitor.updateStaticIpStatus(assigned)
                relayEngine.appendExternalLog(getString(R.string.log_static_ip_ready, assigned))
            }.onFailure { err ->
                val reason = err.message ?: "STATIC_IP_ERROR"
                ethernetMonitor.updateStaticIpStatus(reason)
                relayEngine.appendExternalLog(getString(R.string.log_static_ip_failed, reason))
            }
            onResult(result)
        }
    }

    fun startBridgeRuntime() {
        appScope.launch {
            pausedByDisconnect = false
            val current = _settings.value
            ethernetMonitor.refresh()
            if (
                vpnController.isWireGuardFlavor &&
                current.wireGuardMode == WireGuardMode.WITH_WIREGUARD &&
                current.autoConnectWireGuard
            ) {
                if (vpnController.prepareVpnIntent() == null) {
                    vpnController.startTunnel()
                }
            } else if (vpnController.isWireGuardFlavor && current.wireGuardMode == WireGuardMode.WITHOUT_WIREGUARD) {
                vpnController.stopTunnel(persistStop = false)
            }
            relayEngine.start(current)
        }
    }

    fun stopBridgeRuntime() {
        appScope.launch {
            pausedByDisconnect = false
            relayEngine.stop()
            if (vpnController.isWireGuardFlavor && _settings.value.wireGuardMode == WireGuardMode.WITH_WIREGUARD) {
                vpnController.stopTunnel(persistStop = false)
            }
        }
    }
}
