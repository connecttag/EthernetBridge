package com.bridge.ethernet.model

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class RelayProtocol {
    TCP,
    UDP
}

@Serializable
enum class WireGuardMode {
    WITHOUT_WIREGUARD,
    WITH_WIREGUARD
}

@Serializable
enum class BridgeThemeMode {
    DARK,
    LIGHT,
    SYSTEM
}

@Serializable
data class PortForwardRule(
    val id: String,
    val name: String,
    val protocol: RelayProtocol = RelayProtocol.TCP,
    val listenPort: Int,
    val targetIp: String,
    val targetPort: Int,
    val bindOutboundToEthernet: Boolean = true,
    val enabled: Boolean = true
)

@Serializable
data class EthernetBridgeSettings(
    val wireGuardMode: WireGuardMode = WireGuardMode.WITHOUT_WIREGUARD,
    val enableRootNat: Boolean = false,
    val enableUserspaceProxy: Boolean = true,
    val userspaceProxyPort: Int = 1080,
    val userspaceProxyAllowAllLan: Boolean = true,
    val autoConfigureStaticIp: Boolean = true,
    val ethernetAddressMode: EthernetAddressMode = EthernetAddressMode.AUTOMATIC_LOCAL,
    val ethernetLocalAddress: String = "",
    val ethernetPeerAddress: String = "",
    val ethernetPrefixLength: Int = 24,
    // Automation & Auto-Start Options
    val autoStartOnBoot: Boolean = false,
    val autoStartOnAppLaunch: Boolean = false,
    val autoStartOnEthernetLink: Boolean = true,
    val pauseOnEthernetDisconnect: Boolean = false,
    val autoConnectWireGuard: Boolean = true,
    // Stability, Network Tuning & Power Options
    val enableConnectionWatchdog: Boolean = true,
    val watchdogIntervalSec: Int = 15,
    val connectTimeoutSec: Int = 5,
    val bufferSizeBytes: Int = 8192,
    val tcpNoDelay: Boolean = true,
    val keepCpuAwake: Boolean = true,
    val keepScreenOn: Boolean = false,
    // UI & Diagnostics Options
    val themeMode: BridgeThemeMode = BridgeThemeMode.DARK,
    val maxLogLines: Int = 100,
    val rules: List<PortForwardRule> = emptyList()
)

data class EthernetInterfaceInfo(
    val connected: Boolean = false,
    val interfaceName: String = "",
    val ipv4Addresses: List<String> = emptyList(),
    val gateway: String = "",
    val macAddress: String = "",
    val wifiOrLanIp: String = "",
    val writeSettingsGranted: Boolean = false,
    val staticIpStatus: String = ""
)

data class RelayTrafficStats(
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val activeSessions: Int = 0,
    val isRunning: Boolean = false,
    val rootNatActive: Boolean = false,
    val rootNatSummary: String = "",
    val userspaceProxyActive: Boolean = false,
    val userspaceProxyPort: Int = 1080,
    val listeningRules: Int = 0,
    val failedRules: Int = 0
)

data class DiscoveredEthernetDevice(
    val ip: String,
    val openPorts: List<Int>
)

class EthernetBridgePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ethernet_bridge_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prettyJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    fun load(): EthernetBridgeSettings {
        val raw = prefs.getString("settings_json", null) ?: return EthernetBridgeSettings()
        return runCatching {
            val decoded = json.decodeFromString<EthernetBridgeSettings>(raw)
            if (!raw.contains("\"ethernetAddressMode\"") && !decoded.autoConfigureStaticIp) {
                decoded.copy(ethernetAddressMode = EthernetAddressMode.SYSTEM)
            } else decoded
        }.getOrDefault(EthernetBridgeSettings())
    }

    fun save(settings: EthernetBridgeSettings) {
        prefs.edit().putString("settings_json", json.encodeToString(settings)).apply()
    }

    fun exportJson(settings: EthernetBridgeSettings): String =
        prettyJson.encodeToString(settings)

    fun importJson(rawJson: String): Result<EthernetBridgeSettings> = runCatching {
        json.decodeFromString<EthernetBridgeSettings>(rawJson.trim())
    }
}
