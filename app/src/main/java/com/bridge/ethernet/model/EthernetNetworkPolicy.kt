package com.bridge.ethernet.model

import java.net.Inet6Address
import java.net.InetAddress
import kotlinx.serialization.Serializable

@Serializable
enum class EthernetAddressMode { SYSTEM, AUTOMATIC_LOCAL, MANUAL_LOCAL }

/** Address and rule validation independent of Android's network owner and UI. */
object EthernetNetworkPolicy {
    const val MAX_UDP_PACKET_BYTES = 65_535

    fun ipv4(raw: String, allowLoopback: Boolean = false): Long? {
        val parts = raw.trim().split('.')
        if (parts.size != 4 || parts.any { it.isEmpty() || it.any { c -> c !in '0'..'9' } }) return null
        val octets = parts.map { it.toIntOrNull() ?: return null }
        if (octets.any { it !in 0..255 } || octets[0] !in 1..223 || (!allowLoopback && octets[0] == 127)) return null
        return octets.fold(0L) { result, value -> (result shl 8) or value.toLong() }
    }

    fun hostValid(raw: String): Boolean {
        val host = raw.trim()
        if (host.isEmpty() || host.length > 253 || host.any { it.isWhitespace() || it.isISOControl() } ||
            host.any { it in "/\\@?#" }) return false
        if (':' in host) return runCatching {
            InetAddress.getByName(host.substringBefore('%')) is Inet6Address
        }.getOrDefault(false)
        if (host.all { it in '0'..'9' || it == '.' }) return ipv4(host, allowLoopback = true) != null
        return host.removeSuffix(".").split('.').all { label ->
            label.length in 1..63 && label.first().isLetterOrDigit() && label.last().isLetterOrDigit() &&
                label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
        }
    }

    fun ruleValid(rule: PortForwardRule): Boolean = rule.id.isNotBlank() &&
        rule.listenPort in 1..65535 && rule.targetPort in 1..65535 && hostValid(rule.targetIp)

    private fun mask(prefix: Int): Long = (0xffff_ffffL shl (32 - prefix)) and 0xffff_ffffL

    fun sameSubnet(a: String, b: String, prefix: Int): Boolean {
        if (prefix !in 1..32) return false
        val first = ipv4(a.substringBefore('/')) ?: return false
        val second = ipv4(b.substringBefore('/')) ?: return false
        return (first and mask(prefix)) == (second and mask(prefix))
    }

    fun usableLocalHost(address: String, prefix: Int): Boolean {
        if (prefix !in 1..30) return false
        val value = ipv4(address) ?: return false
        val network = value and mask(prefix)
        val broadcast = network or (0xffff_ffffL xor mask(prefix))
        return value != network && value != broadcast
    }

    fun staticPairValid(phone: String, peer: String, prefix: Int): Boolean =
        phone.trim() != peer.trim() && usableLocalHost(phone, prefix) && usableLocalHost(peer, prefix) &&
            sameSubnet(phone, peer, prefix)

    fun phoneAddressFor(peer: String, prefix: Int = 24): String {
        require(usableLocalHost(peer, prefix)) { "ETHERNET_PEER_ADDRESS_INVALID" }
        val remote = requireNotNull(ipv4(peer))
        val network = remote and mask(prefix)
        val broadcast = network or (0xffff_ffffL xor mask(prefix))
        val address = sequenceOf(network + 50, network + 51, network + 1, network + 2)
            .first { it > network && it < broadcast && it != remote }
        return (3 downTo 0).joinToString(".") { ((address shr (it * 8)) and 255).toString() }
    }
}
