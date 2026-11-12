package com.bridge.ethernet.network

import android.content.Context
import android.content.Intent
import android.net.LinkAddress
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.bridge.ethernet.model.EthernetAddressMode
import com.bridge.ethernet.model.EthernetBridgeSettings
import com.bridge.ethernet.model.EthernetNetworkPolicy
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.util.concurrent.Executor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Configures a local-only static IPv4 subnet on Android's USB/RJ45 Ethernet interface
 * using TetheringManager (CONNECTIVITY_SCOPE_LOCAL) when connected directly to an
 * Ethernet device without a DHCP server, while keeping Wi-Fi / SIM / WireGuard
 * as the active upstream connection.
 */
object ManagedEthernetLink {
    private val changes = Mutex()
    private var requestedAddresses: Pair<String, String>? = null

    fun hasWriteSettingsPermission(context: Context): Boolean =
        Settings.System.canWrite(context)

    fun createWriteSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun isValidUnicastIpv4(ip: String): Boolean {
        return EthernetNetworkPolicy.ipv4(ip) != null
    }

    fun sameSubnet24(ipA: String, ipB: String): Boolean {
        return EthernetNetworkPolicy.sameSubnet(ipA, ipB, 24)
    }

    fun phoneAddressFor(targetIp: String): String {
        return EthernetNetworkPolicy.phoneAddressFor(targetIp)
    }

    suspend fun applySettings(context: Context, settings: EthernetBridgeSettings,
        currentAddresses: List<String>): Result<String> {
        val current = currentAddresses.map { it.substringBefore('/').trim() }
            .firstOrNull { isValidUnicastIpv4(it) && !it.startsWith("169.254.") }
        if (settings.ethernetAddressMode == EthernetAddressMode.SYSTEM) {
            return current?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("ETHERNET_SYSTEM_ADDRESS_PENDING"))
        }
        if (settings.ethernetAddressMode == EthernetAddressMode.AUTOMATIC_LOCAL) {
            // Preserve the DHCP/static address and its real prefix/gateway. Never readdress per client.
            if (current != null) return Result.success(current)
            val peer = settings.ethernetPeerAddress.trim().takeIf { isValidUnicastIpv4(it) }
                ?: settings.rules.firstOrNull { it.enabled && it.bindOutboundToEthernet && isValidUnicastIpv4(it.targetIp) }?.targetIp
                ?: return Result.failure(IllegalArgumentException("ETHERNET_PEER_ADDRESS_REQUIRED"))
            return ensureForTarget(context, peer, currentAddresses)
        }
        val local = settings.ethernetLocalAddress.trim()
        val peer = settings.ethernetPeerAddress.trim()
        if (!EthernetNetworkPolicy.staticPairValid(local, peer, settings.ethernetPrefixLength)) {
            return Result.failure(IllegalArgumentException("ETHERNET_STATIC_ADDRESSES_INVALID"))
        }
        return start(context, local, peer, settings.ethernetPrefixLength).map { local }
    }

    suspend fun ensureForTarget(
        context: Context,
        targetIp: String,
        currentEthIpv4s: List<String>
    ): Result<String> {
        val cleanTarget = targetIp.trim()
        if (!isValidUnicastIpv4(cleanTarget)) {
            return Result.failure(IllegalArgumentException("ETHERNET_TARGET_ADDRESS_INVALID"))
        }
        val existingMatch = currentEthIpv4s
            .map { it.substringBefore('/').trim() }
            .firstOrNull { sameSubnet24(it, cleanTarget) && it != cleanTarget }
        if (existingMatch != null) {
            return Result.success(existingMatch)
        }
        val phoneIp = runCatching { phoneAddressFor(cleanTarget) }.getOrElse { return Result.failure(it) }
        return start(context, phoneIp, cleanTarget).map { phoneIp }
    }

    suspend fun start(context: Context, phoneIp: String, targetIp: String, prefix: Int = 24): Result<Unit> = changes.withLock {
        try {
            check(EthernetNetworkPolicy.staticPairValid(phoneIp, targetIp, prefix)) { "ETHERNET_STATIC_ADDRESSES_INVALID" }
            check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { "ETHERNET_MANAGEMENT_UNAVAILABLE" }
            check(Settings.System.canWrite(context)) { "WRITE_SETTINGS_REQUIRED" }
            val addresses = "$phoneIp/$prefix" to "$targetIp/$prefix"
            val existingIp = EthernetInterfaceMonitor.findFirstEthernetIpv4Address()
            if (requestedAddresses == addresses && existingIp == phoneIp) {
                return@withLock Result.success(Unit)
            }

            val manager = requireNotNull(context.getSystemService("tethering")) { "TETHERING_SERVICE_UNAVAILABLE" }
            val managerType = Class.forName("android.net.TetheringManager")
            val builderType = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
            val requestType = Class.forName("android.net.TetheringManager\$TetheringRequest")
            val callbackType = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
            check(callbackType.isInterface) { "ETHERNET_MANAGEMENT_UNAVAILABLE" }
            val ethernetType = managerType.getField("TETHERING_ETHERNET").getInt(null)

            if ((requestedAddresses != null && requestedAddresses != addresses) ||
                (existingIp != null && existingIp != phoneIp)
            ) {
                runCatching {
                    managerType.getMethod("stopTethering", Int::class.javaPrimitiveType)
                        .invoke(manager, ethernetType)
                }
                delay(500)
                requestedAddresses = null
            }

            val builder = builderType.getConstructor(Int::class.javaPrimitiveType).newInstance(ethernetType)
            val addressConstructor = LinkAddress::class.java.getConstructor(
                InetAddress::class.java,
                Int::class.javaPrimitiveType
            )
            val local = addressConstructor.newInstance(InetAddress.getByName(phoneIp), prefix)
            val remote = addressConstructor.newInstance(InetAddress.getByName(targetIp), prefix)
            builderType.getMethod("setStaticIpv4Addresses", LinkAddress::class.java, LinkAddress::class.java)
                .invoke(builder, local, remote)
            builderType.getMethod("setConnectivityScope", Int::class.javaPrimitiveType)
                .invoke(builder, managerType.getField("CONNECTIVITY_SCOPE_LOCAL").getInt(null))
            val request = builderType.getMethod("build").invoke(builder)

            val ready = CompletableDeferred<Int>()
            val callback = Proxy.newProxyInstance(callbackType.classLoader, arrayOf(callbackType)) { proxy, method, args ->
                when (method.name) {
                    "onTetheringStarted" -> {
                        ready.complete(0)
                        null
                    }
                    "onTetheringFailed" -> {
                        ready.complete((args?.firstOrNull() as? Int) ?: -1)
                        null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.firstOrNull()
                    "toString" -> "EthernetBridgeTetheringCallback"
                    else -> null
                }
            }

            managerType.getMethod("startTethering", requestType, Executor::class.java, callbackType)
                .invoke(manager, request, Executor { it.run() }, callback)

            val code = withTimeoutOrNull(15_000) { ready.await() } ?: error("ETHERNET_SETUP_TIMEOUT")
            check(code == 0) { "ETHERNET_SETUP_FAILED_$code" }
            val assigned = withTimeoutOrNull(3_000) {
                while (EthernetInterfaceMonitor.findFirstEthernetIpv4Address() != phoneIp) delay(100)
                true
            } == true
            check(assigned) { "ETHERNET_ADDRESS_NOT_ASSIGNED" }
            requestedAddresses = addresses
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun stop(context: Context): Result<Unit> = changes.withLock {
        try {
            val type = Class.forName("android.net.TetheringManager")
            val manager = requireNotNull(context.getSystemService("tethering"))
            type.getMethod("stopTethering", Int::class.javaPrimitiveType)
                .invoke(manager, type.getField("TETHERING_ETHERNET").getInt(null))
            requestedAddresses = null
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}
