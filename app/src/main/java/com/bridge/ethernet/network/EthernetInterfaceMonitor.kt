package com.bridge.ethernet.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import com.bridge.ethernet.model.DiscoveredEthernetDevice
import com.bridge.ethernet.model.EthernetInterfaceInfo
import java.io.File
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class EthernetInterfaceMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(ConnectivityManager::class.java)

    private val ethernetNetworks = CopyOnWriteArraySet<Network>()

    @Volatile
    var activeEthernetNetwork: Network? = null
        private set

    @Volatile
    private var lastStaticIpStatus: String = ""

    private val _interfaceInfo = MutableStateFlow(EthernetInterfaceInfo())
    val interfaceInfo: StateFlow<EthernetInterfaceInfo> = _interfaceInfo.asStateFlow()

    companion object {
        fun isEthernetInterfaceName(name: String): Boolean {
            val lower = name.lowercase()
            return lower.startsWith("eth") ||
                lower.startsWith("usb") ||
                lower.startsWith("enx") ||
                lower.startsWith("ecm") || lower.startsWith("ncm") ||
                lower.startsWith("rndis")
        }

        fun findFirstEthernetIpv4Address(): String? {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                for (iface in interfaces) {
                    if (isEthernetInterfaceName(iface.name)) {
                        for (addr in iface.inetAddresses) {
                            if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                                return addr.hostAddress
                            }
                        }
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }

        fun findWifiOrLanIpv4Address(): String {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val preferred = interfaces.firstOrNull {
                    it.isUp && !it.isLoopback && (
                        it.name.startsWith("wlan") ||
                            it.name.startsWith("ap") ||
                            it.name.startsWith("swlan") ||
                            it.name.startsWith("wigig")
                        )
                }
                preferred?.inetAddresses?.toList()
                    ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    ?.hostAddress
                    ?: interfaces
                        .filter {
                            it.isUp &&
                                !it.isLoopback &&
                                !isEthernetInterfaceName(it.name) &&
                                !it.name.startsWith("tun") &&
                                !it.name.startsWith("wg") &&
                                !it.name.startsWith("rmnet") &&
                                !it.name.startsWith("ccmni")
                        }
                        .flatMap { it.inetAddresses.toList() }
                        .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                        ?.hostAddress
                    ?: ""
            } catch (_: Exception) {
                ""
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            ethernetNetworks.add(network)
            activeEthernetNetwork = network
            refresh()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            ethernetNetworks.add(network)
            activeEthernetNetwork = network
            refresh()
        }

        override fun onLost(network: Network) {
            ethernetNetworks.remove(network)
            if (activeEthernetNetwork == network) {
                activeEthernetNetwork = ethernetNetworks.firstOrNull()
            }
            refresh()
        }
    }

    init {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            connectivityManager?.registerNetworkCallback(request, networkCallback)
        }
        refresh()
    }

    fun updateStaticIpStatus(status: String) {
        lastStaticIpStatus = status
        refresh()
    }

    fun resolveEthernetNetwork(): Network? {
        val cm = connectivityManager ?: return null
        activeEthernetNetwork?.let { return it }
        ethernetNetworks.firstOrNull()?.let { return it }
        return try {
            cm.allNetworks.firstOrNull { network ->
                val caps = cm.getNetworkCapabilities(network)
                caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } ?: cm.allNetworks.firstOrNull { network ->
                val lp = cm.getLinkProperties(network)
                val iface = lp?.interfaceName.orEmpty()
                isEthernetInterfaceName(iface)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun refresh() {
        val cm = connectivityManager
        val ethNet = resolveEthernetNetwork()
        activeEthernetNetwork = ethNet
        val wifiIp = findWifiOrLanIpv4Address()
        val writeGranted = ManagedEthernetLink.hasWriteSettingsPermission(appContext)

        val fallbackIf = runCatching {
            Collections.list(NetworkInterface.getNetworkInterfaces()).firstOrNull { ni ->
                isEthernetInterfaceName(ni.name) &&
                    ni.isUp &&
                    !ni.isLoopback &&
                    runCatching {
                        File("/sys/class/net/${ni.name}/carrier").readText().trim() != "0"
                    }.getOrDefault(true)
            }
        }.getOrNull()

        if (ethNet != null && cm != null) {
            val lp = cm.getLinkProperties(ethNet)
            val ifName = lp?.interfaceName?.ifBlank { fallbackIf?.name.orEmpty() }.orEmpty()
            val cmIpv4List = lp?.linkAddresses
                ?.filter { it.address is Inet4Address && !it.address.isLoopbackAddress }
                ?.map { "${it.address.hostAddress}/${it.prefixLength}" }
                .orEmpty()
            val fallbackIpv4List = fallbackIf?.interfaceAddresses
                ?.filter { it.address is Inet4Address && !it.address.isLoopbackAddress }
                ?.map { "${it.address.hostAddress}/${it.networkPrefixLength}" }
                .orEmpty()
            val ipv4List = (cmIpv4List + fallbackIpv4List).distinct()
            val gw = lp?.routes
                ?.mapNotNull { it.gateway?.hostAddress }
                ?.firstOrNull { it != "0.0.0.0" && !it.contains(':') }
                .orEmpty()
            val mac = readMacAddress(ifName.ifBlank { "eth0" })
            _interfaceInfo.value = EthernetInterfaceInfo(
                connected = true,
                interfaceName = ifName.ifBlank { "eth0" },
                ipv4Addresses = ipv4List,
                gateway = gw,
                macAddress = mac,
                wifiOrLanIp = wifiIp,
                writeSettingsGranted = writeGranted,
                staticIpStatus = lastStaticIpStatus
            )
            return
        }

        if (fallbackIf != null) {
            val ipv4s = fallbackIf.interfaceAddresses
                .filter { it.address is Inet4Address && !it.address.isLoopbackAddress }
                .map { "${it.address.hostAddress}/${it.networkPrefixLength}" }
            val macBytes = runCatching { fallbackIf.hardwareAddress }.getOrNull()
            val mac = macBytes?.joinToString(":") { "%02X".format(it) }.orEmpty()
            _interfaceInfo.value = EthernetInterfaceInfo(
                connected = true,
                interfaceName = fallbackIf.name,
                ipv4Addresses = ipv4s,
                gateway = "",
                macAddress = mac,
                wifiOrLanIp = wifiIp,
                writeSettingsGranted = writeGranted,
                staticIpStatus = lastStaticIpStatus
            )
        } else {
            _interfaceInfo.value = EthernetInterfaceInfo(
                connected = false,
                wifiOrLanIp = wifiIp,
                writeSettingsGranted = writeGranted,
                staticIpStatus = lastStaticIpStatus
            )
        }
    }

    /**
     * Protects a TCP Socket from active VpnService routing (e.g. WireGuard AllowedIPs = 0.0.0.0/0)
     * and binds it to the physical Ethernet interface (via Network handle or local IPv4 address).
     */
    fun bindAndProtectSocket(socket: Socket, bindToEthernet: Boolean = true) {
        if (!bindToEthernet) return
        // Touch reuseAddress so Android allocates the underlying native fd before VpnService.protect()
        runCatching { socket.reuseAddress }
        runCatching { VpnService().protect(socket) }
        if (bindToEthernet) {
            val ethNet = resolveEthernetNetwork()
            var boundToNetwork = false
            if (ethNet != null) {
                boundToNetwork = runCatching { ethNet.bindSocket(socket) }.isSuccess
            }
            if (!boundToNetwork) {
                val localEthIp = findFirstEthernetIpv4Address()
                if (!localEthIp.isNullOrBlank()) {
                    socket.bind(InetSocketAddress(InetAddress.getByName(localEthIp), 0))
                } else throw java.net.SocketException("ETHERNET_ADDRESS_UNAVAILABLE")
            }
        }
        runCatching { VpnService().protect(socket) }
    }

    fun createBoundTcpSocket(bindToEthernet: Boolean): Socket {
        val socket = Socket()
        try { bindAndProtectSocket(socket, bindToEthernet) }
        catch (error: Exception) { socket.close(); throw error }
        return socket
    }

    fun bindDatagramSocket(socket: DatagramSocket, bindToEthernet: Boolean) {
        runCatching { socket.reuseAddress = true }
        runCatching { VpnService().protect(socket) }
        if (bindToEthernet) {
            val ethNet = resolveEthernetNetwork()
            if (ethNet != null) {
                runCatching { ethNet.bindSocket(socket) }
            }
        }
        runCatching { VpnService().protect(socket) }
    }

    fun createBoundDatagramSocket(bindToEthernet: Boolean): DatagramSocket {
        if (!bindToEthernet) {
            return DatagramSocket()
        }
        val ethNet = resolveEthernetNetwork()
        val localEthIp = findFirstEthernetIpv4Address()
        if (ethNet == null && localEthIp.isNullOrBlank()) throw java.net.SocketException("ETHERNET_ADDRESS_UNAVAILABLE")
        val socket = if (ethNet == null && !localEthIp.isNullOrBlank()) {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    runCatching { VpnService().protect(this) }
                    bind(InetSocketAddress(InetAddress.getByName(localEthIp), 0))
                }
        } else {
            DatagramSocket()
        }
        try {
            runCatching { VpnService().protect(socket) }
            ethNet?.bindSocket(socket)
        } catch (error: Exception) { socket.close(); throw error }
        return socket
    }

    fun targetAddress(host: String, port: Int, viaEthernet: Boolean): InetSocketAddress {
        val address = if (viaEthernet) resolveEthernetNetwork()?.getByName(host.trim()) else null
        return InetSocketAddress(address ?: InetAddress.getByName(host.trim()), port)
    }

    suspend fun probeTargetReachable(
        targetIp: String,
        targetPort: Int,
        timeoutMs: Int = 2000,
        viaEthernet: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            createBoundTcpSocket(bindToEthernet = viaEthernet).use { socket ->
                socket.connect(targetAddress(targetIp, targetPort, viaEthernet), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun scanEthernetSubnet(
        subnetSeedIp: String = "",
        portsToProbe: List<Int> = listOf(80, 554, 8000, 443, 22, 8080)
    ): List<DiscoveredEthernetDevice> = withContext(Dispatchers.IO) {
        refresh()
        val localEthIp = findFirstEthernetIpv4Address().orEmpty()
        val baseSeed = localEthIp.ifBlank { subnetSeedIp.trim() }.ifBlank { "192.168.1.1" }
        val parts = baseSeed.substringBefore('/').split('.')
        val prefix3 = if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}" else "192.168.1"

        val semaphore = Semaphore(48)
        val discovered = coroutineScope {
            (1..254).map { hostNum ->
                async {
                    val ip = "$prefix3.$hostNum"
                    if (ip == localEthIp) return@async null
                    semaphore.withPermit {
                        val openPorts = mutableListOf<Int>()
                        for (port in portsToProbe) {
                            if (probeTargetReachable(ip, port, timeoutMs = 180, viaEthernet = true)) {
                                openPorts.add(port)
                            }
                        }
                        if (openPorts.isNotEmpty()) {
                            DiscoveredEthernetDevice(ip = ip, openPorts = openPorts.sorted())
                        } else {
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        discovered.sortedBy { it.ip.substringAfterLast('.').toIntOrNull() ?: 0 }
    }

    private fun readMacAddress(ifName: String): String {
        if (ifName.isBlank()) return ""
        return runCatching {
            val ni = NetworkInterface.getByName(ifName) ?: return@runCatching ""
            ni.hardwareAddress?.joinToString(":") { "%02X".format(it) }.orEmpty()
        }.getOrDefault("")
    }
}
