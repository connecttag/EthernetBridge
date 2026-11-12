package com.bridge.ethernet.vpn

import android.content.Context
import android.content.Intent
import com.bridge.ethernet.model.EthernetBridgePreferences
import com.bridge.ethernet.network.EthernetInterfaceMonitor
import com.bridge.ethernet.network.ManagedEthernetLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connecttag.wireguard.android.AndroidBackend
import org.connecttag.wireguard.android.AndroidNetworkMonitor
import org.connecttag.wireguard.config.ConfigCodec
import org.connecttag.wireguard.config.SecretExport
import org.connecttag.wireguard.core.ApplicationId
import org.connecttag.wireguard.core.Capabilities
import org.connecttag.wireguard.core.IpAddress
import org.connecttag.wireguard.core.IpNetwork
import org.connecttag.wireguard.core.PlatformKeys
import org.connecttag.wireguard.core.RuntimePolicy
import org.connecttag.wireguard.core.TunnelConfig
import org.connecttag.wireguard.core.TunnelId
import org.connecttag.wireguard.runtime.BackendSnapshot
import org.connecttag.wireguard.runtime.Confirmation
import org.connecttag.wireguard.runtime.ObservedStatus
import org.connecttag.wireguard.runtime.RestoreOrigin
import org.connecttag.wireguard.runtime.TunnelBackend
import org.connecttag.wireguard.runtime.TunnelController
import org.connecttag.wireguard.storage.AndroidSecretBlobs
import org.connecttag.wireguard.storage.EncryptedProfileStore

object FlavorVpnProvider {
    fun create(context: Context, scope: CoroutineScope): VpnBridgeController =
        WireGuardFlavorVpnController(context, scope)
}

private class WireGuardFlavorVpnController(
    context: Context,
    private val scope: CoroutineScope
) : VpnBridgeController {
    private val appContext = context.applicationContext
    override val isWireGuardFlavor: Boolean = true
    override val maxConfigChars: Int = ConfigCodec.MAX_INPUT_CHARS

    private val tunnelId = TunnelId("wg_eth0")
    private val secretStore = AndroidSecretBlobs(appContext, ApplicationId("com.bridge.ethernet"))
    private val profileStore = EncryptedProfileStore(secretStore)
    private val rawBackend = AndroidBackend(appContext, "wg_eth0", bootRestoreSupported = true, foregroundNotification = false)

    @Volatile
    private var activeEffectiveConfig: TunnelConfig? = null

    private val backend = object : TunnelBackend {
        override val nativeName: String get() = rawBackend.nativeName

        override suspend fun capabilities(config: TunnelConfig, policy: RuntimePolicy): Capabilities =
            rawBackend.capabilities(config, policy)

        override suspend fun apply(config: TunnelConfig, policy: RuntimePolicy) {
            val effective = bypassLocalPhysicalSubnets(config)
            rawBackend.apply(effective, policy)
            activeEffectiveConfig = effective
        }

        override suspend fun stop() {
            activeEffectiveConfig = null
            rawBackend.stop()
        }

        override suspend fun delete() {
            activeEffectiveConfig = null
            rawBackend.delete()
        }

        override suspend fun snapshot(config: TunnelConfig): BackendSnapshot {
            val effective = activeEffectiveConfig ?: bypassLocalPhysicalSubnets(config)
            return rawBackend.snapshot(effective)
        }

        override suspend fun updatePolicy(config: TunnelConfig, policy: RuntimePolicy) {
            val effective = activeEffectiveConfig ?: bypassLocalPhysicalSubnets(config)
            rawBackend.updatePolicy(effective, policy)
        }

        override suspend fun releaseProtection() = rawBackend.releaseProtection()
    }

    private val controller = TunnelController(
        id = tunnelId,
        backend = backend,
        store = profileStore,
        parentScope = scope,
        network = AndroidNetworkMonitor(appContext)
    )

    private val _state = MutableStateFlow(VpnTunnelSnapshot(isSupportedByFlavor = true))
    override val state: StateFlow<VpnTunnelSnapshot> = _state.asStateFlow()

    private val _configText = MutableStateFlow("")
    override val configText: StateFlow<String> = _configText.asStateFlow()

    init {
        scope.launch {
            controller.state.collect { sdkState ->
                val peer = sdkState.observation?.peers?.firstOrNull()
                val mappedStatus = when (sdkState.status) {
                    ObservedStatus.UP -> VpnTunnelStatus.UP
                    ObservedStatus.STARTING -> VpnTunnelStatus.STARTING
                    ObservedStatus.DOWN -> VpnTunnelStatus.DOWN
                    ObservedStatus.FAILED, ObservedStatus.UNKNOWN -> VpnTunnelStatus.FAILED
                }
                val assignedIp = sdkState.configuration
                    ?.networkInterface
                    ?.addresses
                    ?.firstOrNull()
                    ?.address
                    ?.value
                    .orEmpty()
                _state.value = VpnTunnelSnapshot(
                    isSupportedByFlavor = true,
                    status = mappedStatus,
                    tunnelIp = assignedIp,
                    rxKilobytes = (peer?.rxBytes ?: 0L) / 1024L,
                    txKilobytes = (peer?.txBytes ?: 0L) / 1024L,
                    errorCode = sdkState.failure?.name.orEmpty()
                )
            }
        }
    }

    override fun installAlwaysOnHook() {
        AndroidBackend.installAlwaysOnHandler {
            scope.launch {
                controller.restoreOrStart(autoStart = true, origin = RestoreOrigin.SYSTEM_ALWAYS_ON)
            }
        }
    }

    override fun prepareVpnIntent(): Intent? = rawBackend.prepareIntent()

    override suspend fun loadSavedConfigText(): String = withContext(Dispatchers.IO) {
        val stored = runCatching {
            controller.draft() ?: profileStore.read(tunnelId)
        }.getOrNull()
        val exported = stored?.let { ConfigCodec.exportWgQuick(it.configuration, SecretExport.INCLUDE) }.orEmpty()
        _configText.value = exported
        exported
    }

    override suspend fun saveConfigText(rawConf: String, autoConnect: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val parsed = ConfigCodec.parsePayload(rawConf.trim())
            val policy = RuntimePolicy(
                autoConnect = autoConnect,
                restoreOnBoot = autoConnect,
                reconnectOnNetworkChange = true
            )
            controller.replaceStoppedProfile(parsed, policy).getOrThrow()
            _configText.value = ConfigCodec.exportWgQuick(parsed, SecretExport.INCLUDE)
        }
    }

    override suspend fun startTunnel(): Result<Unit> = withContext(Dispatchers.IO) {
        val draft = runCatching { controller.draft() }.getOrNull()
        if (draft != null) {
            controller.applyDraft(Confirmation.InterfaceReady)
        } else {
            controller.start(required = Confirmation.InterfaceReady)
        }
    }

    override suspend fun stopTunnel(persistStop: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        controller.stop(persistIntent = persistStop)
    }

    override fun generateKeyPair(): Pair<String, String> {
        val pair = PlatformKeys.generate()
        return pair.privateKey.export() to pair.publicKey.value
    }

    /**
     * When a peer is configured with `AllowedIPs = 0.0.0.0/0` (or a broad supernet),
     * Android's VpnService routing rule (priority 13000) precedes Ethernet's explicit network rule (priority 16000).
     * Excluding the local physical Ethernet (/24) and Wi-Fi (/24) subnets from the VPN route table ensures
     * `eth0` camera/device traffic and local LAN/ADB traffic never get swallowed by `tun0`.
     */
    private fun bypassLocalPhysicalSubnets(config: TunnelConfig): TunnelConfig {
        val tunnelSubnets24 = config.networkInterface.addresses
            .filter { !it.address.ipv6 }
            .mapNotNull { ipv4ToSubnet24(it.address.value) }
            .toSet()

        val excludedSubnets24 = mutableSetOf<Long>()
        EthernetInterfaceMonitor.findFirstEthernetIpv4Address()
            ?.let(::ipv4ToSubnet24)
            ?.takeIf { it !in tunnelSubnets24 }
            ?.let(excludedSubnets24::add)

        EthernetInterfaceMonitor.findWifiOrLanIpv4Address()
            .takeIf { it.isNotBlank() }
            ?.let(::ipv4ToSubnet24)
            ?.takeIf { it !in tunnelSubnets24 }
            ?.let(excludedSubnets24::add)

        runCatching {
            EthernetBridgePreferences(appContext).load().rules
                .filter { it.bindOutboundToEthernet && ManagedEthernetLink.isValidUnicastIpv4(it.targetIp) }
                .mapNotNull { ipv4ToSubnet24(it.targetIp) }
                .filter { it !in tunnelSubnets24 }
                .forEach(excludedSubnets24::add)
        }

        if (excludedSubnets24.isEmpty()) return config

        val updatedPeers = config.peers.map { peer ->
            val expandedAllowed = peer.allowedIps.flatMap { net ->
                if (net.address.ipv6 || net.prefixLength >= 24) {
                    listOf(net)
                } else {
                    var blocks = listOf(CidrBlockV4(ipv4ToLong(net.address.value), net.prefixLength))
                    for (ex24 in excludedSubnets24) {
                        blocks = blocks.flatMap { it.subtract24(ex24) }
                    }
                    blocks.map { IpNetwork(IpAddress(longToIpv4(it.base)), it.prefix) }
                }
            }
            peer.copy(allowedIps = expandedAllowed)
        }
        return config.copy(peers = updatedPeers)
    }

    private data class CidrBlockV4(val base: Long, val prefix: Int) {
        fun subtract24(target24Base: Long): List<CidrBlockV4> {
            if (prefix >= 24) {
                return if ((base and 0xFFFFFF00L) == target24Base) emptyList() else listOf(this)
            }
            val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
            if ((target24Base and mask) != (base and mask)) {
                return listOf(this)
            }
            val bit = 1L shl (31 - prefix)
            val left = CidrBlockV4(base and mask, prefix + 1)
            val right = CidrBlockV4((base and mask) or bit, prefix + 1)
            return left.subtract24(target24Base) + right.subtract24(target24Base)
        }
    }

    private fun ipv4ToLong(ip: String): Long {
        val parts = ip.substringBefore('/').trim().split('.')
        if (parts.size != 4) return 0L
        return ((parts[0].toLong() and 0xFF) shl 24) or
            ((parts[1].toLong() and 0xFF) shl 16) or
            ((parts[2].toLong() and 0xFF) shl 8) or
            (parts[3].toLong() and 0xFF)
    }

    private fun ipv4ToSubnet24(ip: String): Long? {
        if (!ManagedEthernetLink.isValidUnicastIpv4(ip.substringBefore('/').trim())) return null
        return ipv4ToLong(ip) and 0xFFFFFF00L
    }

    private fun longToIpv4(value: Long): String =
        "${(value ushr 24) and 0xFF}.${(value ushr 16) and 0xFF}.${(value ushr 8) and 0xFF}.${value and 0xFF}"
}
