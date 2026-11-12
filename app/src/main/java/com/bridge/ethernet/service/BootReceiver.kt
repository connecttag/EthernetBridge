package com.bridge.ethernet.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bridge.ethernet.model.EthernetBridgePreferences

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val prefs = EthernetBridgePreferences(context)
            if (prefs.load().autoStartOnBoot) {
                val serviceIntent = Intent(context, EthernetBridgeService::class.java).apply {
                    this.action = EthernetBridgeService.ACTION_START
                }
                context.startForegroundService(serviceIntent)
            }
        }
    }
}
