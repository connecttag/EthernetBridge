package com.bridge.ethernet.relay

import com.bridge.ethernet.model.EthernetBridgeSettings
import com.bridge.ethernet.network.EthernetInterfaceMonitor
import com.bridge.ethernet.network.ManagedEthernetLink
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.net.URI

/**
 * Non-Root Userspace Direct Gateway (SOCKS5 + SOCKS4 + HTTP/CONNECT Proxy + Auto-PAC + Reverse Gateway).
 *
 * Allows any remote peer on WireGuard (or Wi-Fi LAN) to access Ethernet devices directly by their
 * real IPv4 address (e.g., `http://192.168.1.64`, `rtsp://192.168.1.64:554`) without requiring Root
 * on the Android phone. All outbound connections are bound directly to the physical Ethernet interface (`eth0`).
 */
object EthernetUserspaceProxy {

    data class TargetEndpoint(
        val host: String,
        val port: Int,
        val initialOutboundPayload: ByteArray = ByteArray(0)
    )

    fun handleClient(
        inbound: Socket,
        settings: EthernetBridgeSettings,
        ethernetMonitor: EthernetInterfaceMonitor,
        connectTimeoutMs: Int,
        useTcpNoDelay: Boolean,
        onConnected: (Socket, ByteArray) -> Unit
    ) {
        val input = inbound.getInputStream()
        val output = inbound.getOutputStream()

        val first = input.read()
        if (first < 0) return

        when (first) {
            0x05 -> handleSocks5(input, output, settings, ethernetMonitor, connectTimeoutMs, useTcpNoDelay, onConnected)
            0x04 -> handleSocks4(input, output, settings, ethernetMonitor, connectTimeoutMs, useTcpNoDelay, onConnected)
            else -> handleHttpOrGateway(
                firstByte = first,
                inbound = inbound,
                input = input,
                output = output,
                settings = settings,
                ethernetMonitor = ethernetMonitor,
                connectTimeoutMs = connectTimeoutMs,
                useTcpNoDelay = useTcpNoDelay,
                onConnected = onConnected
            )
        }
    }

    internal fun isTargetAllowed(targetHost: String, settings: EthernetBridgeSettings): Boolean {
        val clean = targetHost.trim()
        if (clean.isBlank()) return false
        if (settings.userspaceProxyAllowAllLan) return true
        val allowedIps = mutableSetOf<String>()
        if (settings.ethernetPeerAddress.isNotBlank()) {
            allowedIps.add(settings.ethernetPeerAddress.trim())
        }
        settings.rules.filter { it.enabled }.forEach { allowedIps.add(it.targetIp.trim()) }
        return clean in allowedIps
    }

    private fun handleSocks5(
        input: InputStream,
        output: OutputStream,
        settings: EthernetBridgeSettings,
        ethernetMonitor: EthernetInterfaceMonitor,
        connectTimeoutMs: Int,
        useTcpNoDelay: Boolean,
        onConnected: (Socket, ByteArray) -> Unit
    ) {
        val nMethods = input.read()
        if (nMethods <= 0) return
        val methods = ByteArray(nMethods)
        if (!readFully(input, methods)) return

        // Reply: SOCKS5, No Authentication (0x00)
        output.write(byteArrayOf(0x05, 0x00))
        output.flush()

        val header = ByteArray(4)
        if (!readFully(input, header)) return
        val version = header[0].toInt() and 0xFF
        val cmd = header[1].toInt() and 0xFF
        val atyp = header[3].toInt() and 0xFF
        if (version != 0x05 || cmd != 0x01) {
            // Command not supported
            output.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
            return
        }

        val targetHost: String = when (atyp) {
            0x01 -> {
                val ipBytes = ByteArray(4)
                if (!readFully(input, ipBytes)) return
                InetAddress.getByAddress(ipBytes).hostAddress ?: return
            }
            0x03 -> {
                val len = input.read()
                if (len <= 0) return
                val domainBytes = ByteArray(len)
                if (!readFully(input, domainBytes)) return
                String(domainBytes, Charsets.UTF_8)
            }
            0x04 -> {
                val ip6Bytes = ByteArray(16)
                if (!readFully(input, ip6Bytes)) return
                InetAddress.getByAddress(ip6Bytes).hostAddress ?: return
            }
            else -> return
        }

        val portBytes = ByteArray(2)
        if (!readFully(input, portBytes)) return
        val targetPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)

        if (!isTargetAllowed(targetHost, settings)) {
            output.write(byteArrayOf(0x05, 0x02, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
            return
        }

        val outbound = runCatching {
            connectBoundEthernet(ethernetMonitor, targetHost, targetPort, connectTimeoutMs, useTcpNoDelay)
        }.getOrElse {
            output.write(byteArrayOf(0x05, 0x04, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
            return
        }

        // SOCKS5 Success Reply
        output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
        output.flush()
        onConnected(outbound, ByteArray(0))
    }

    private fun handleSocks4(
        input: InputStream,
        output: OutputStream,
        settings: EthernetBridgeSettings,
        ethernetMonitor: EthernetInterfaceMonitor,
        connectTimeoutMs: Int,
        useTcpNoDelay: Boolean,
        onConnected: (Socket, ByteArray) -> Unit
    ) {
        val cmd = input.read()
        if (cmd != 0x01) return
        val portBytes = ByteArray(2)
        val ipBytes = ByteArray(4)
        if (!readFully(input, portBytes) || !readFully(input, ipBytes)) return
        val targetPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)

        // Read null-terminated user ID
        while (true) {
            val b = input.read()
            if (b <= 0) break
        }

        val targetHost = if (ipBytes[0].toInt() == 0 && ipBytes[1].toInt() == 0 && ipBytes[2].toInt() == 0 && ipBytes[3].toInt() != 0) {
            val domainBuf = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b <= 0) break
                domainBuf.write(b)
            }
            domainBuf.toString(Charsets.UTF_8.name())
        } else {
            InetAddress.getByAddress(ipBytes).hostAddress ?: return
        }

        if (!isTargetAllowed(targetHost, settings)) {
            output.write(byteArrayOf(0x00, 0x5B, 0, 0, 0, 0, 0, 0))
            output.flush()
            return
        }

        val outbound = runCatching {
            connectBoundEthernet(ethernetMonitor, targetHost, targetPort, connectTimeoutMs, useTcpNoDelay)
        }.getOrElse {
            output.write(byteArrayOf(0x00, 0x5B, 0, 0, 0, 0, 0, 0))
            output.flush()
            return
        }

        output.write(byteArrayOf(0x00, 0x5A, 0, 0, 0, 0, 0, 0))
        output.flush()
        onConnected(outbound, ByteArray(0))
    }

    private fun handleHttpOrGateway(
        firstByte: Int,
        inbound: Socket,
        input: InputStream,
        output: OutputStream,
        settings: EthernetBridgeSettings,
        ethernetMonitor: EthernetInterfaceMonitor,
        connectTimeoutMs: Int,
        useTcpNoDelay: Boolean,
        onConnected: (Socket, ByteArray) -> Unit
    ) {
        val headerBuf = ByteArrayOutputStream()
        headerBuf.write(firstByte)
        var matchState = 0
        while (headerBuf.size() < 32768) {
            val b = input.read()
            if (b < 0) break
            headerBuf.write(b)
            matchState = when {
                matchState == 0 && b == '\r'.code -> 1
                matchState == 1 && b == '\n'.code -> 2
                matchState == 2 && b == '\r'.code -> 3
                matchState == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (matchState == 4) break
        }

        val rawHeader = headerBuf.toString(Charsets.ISO_8859_1.name())
        val lines = rawHeader.split("\r\n")
        val requestLine = lines.firstOrNull()?.trim().orEmpty()
        val parts = requestLine.split(' ')
        if (parts.size < 2) return

        val method = parts[0].uppercase()
        val rawUri = parts[1]
        val httpVersion = if (parts.size >= 3) parts[2] else "HTTP/1.1"

        // 1. Serve Auto-PAC script (`GET /proxy.pac` or `GET /wpad.dat`)
        if (method == "GET" && (rawUri.equals("/proxy.pac", ignoreCase = true) || rawUri.equals("/wpad.dat", ignoreCase = true))) {
            val localHost = inbound.localAddress?.hostAddress?.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
            val proxyPort = settings.userspaceProxyPort.coerceIn(1024, 65535)
            val pacBody = buildPacScript(localHost, proxyPort, settings, ethernetMonitor)
            val bodyBytes = pacBody.toByteArray(Charsets.UTF_8)
            val responseHeader = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/x-ns-proxy-autoconfig; charset=utf-8\r\n")
                append("Content-Length: ${bodyBytes.size}\r\n")
                append("Cache-Control: no-cache\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.ISO_8859_1)
            output.write(responseHeader)
            output.write(bodyBytes)
            output.flush()
            return
        }

        // 2. Handle HTTPS / TCP Tunnel (`CONNECT host:port HTTP/1.1`)
        if (method == "CONNECT") {
            val hostPort = rawUri.split(':')
            val targetHost = hostPort.firstOrNull()?.trim().orEmpty()
            val targetPort = hostPort.getOrNull(1)?.toIntOrNull() ?: 443
            if (targetHost.isBlank() || !isTargetAllowed(targetHost, settings)) return

            val outbound = runCatching {
                connectBoundEthernet(ethernetMonitor, targetHost, targetPort, connectTimeoutMs, useTcpNoDelay)
            }.getOrElse {
                val errResp = "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n"
                output.write(errResp.toByteArray(Charsets.ISO_8859_1))
                output.flush()
                return
            }

            val okResp = "$httpVersion 200 Connection Established\r\n\r\n"
            output.write(okResp.toByteArray(Charsets.ISO_8859_1))
            output.flush()
            onConnected(outbound, ByteArray(0))
            return
        }

        // 3. Handle Standard HTTP Forward Proxy (`GET http://192.168.1.64/...`) or Direct Gateway (`GET /...`)
        val endpoint = resolveHttpTarget(method, rawUri, httpVersion, lines, settings)
            ?.takeIf { isTargetAllowed(it.host, settings) }
            ?: run {
                val errResp = "HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n"
                output.write(errResp.toByteArray(Charsets.ISO_8859_1))
                output.flush()
                return
            }

        val outbound = runCatching {
            connectBoundEthernet(ethernetMonitor, endpoint.host, endpoint.port, connectTimeoutMs, useTcpNoDelay)
        }.getOrElse {
            val errResp = "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n"
            output.write(errResp.toByteArray(Charsets.ISO_8859_1))
            output.flush()
            return
        }

        onConnected(outbound, endpoint.initialOutboundPayload)
    }

    internal fun resolveHttpTarget(
        method: String,
        rawUri: String,
        httpVersion: String,
        headerLines: List<String>,
        settings: EthernetBridgeSettings
    ): TargetEndpoint? {
        val hostHeader = headerLines.drop(1)
            .firstOrNull { it.startsWith("Host:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
            .orEmpty()

        // Case A: Absolute URI from HTTP Proxy client (`http://192.168.1.64/index.html`)
        if (rawUri.startsWith("http://", ignoreCase = true)) {
            val uri = runCatching { URI(rawUri) }.getOrNull() ?: return null
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
            val port = if (uri.port in 1..65535) uri.port else 80
            val relPath = buildString {
                append(uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
                if (!uri.rawQuery.isNullOrEmpty()) {
                    append('?').append(uri.rawQuery)
                }
            }
            val rewritten = rewriteHttpHeader(method, relPath, httpVersion, headerLines, "$host${if (port != 80) ":$port" else ""}")
            return TargetEndpoint(host, port, rewritten)
        }

        // Case B: URL-prefixed Direct Target (`/ip/192.168.1.64/...` or `/ip/192.168.1.64:80/...`)
        if (rawUri.startsWith("/ip/")) {
            val rest = rawUri.removePrefix("/ip/")
            val targetSegment = rest.substringBefore('/')
            val pathPart = "/" + rest.substringAfter('/', "")
            val host = targetSegment.substringBefore(':').trim()
            val port = targetSegment.substringAfter(':', "80").toIntOrNull() ?: 80
            if (host.isNotBlank()) {
                val rewritten = rewriteHttpHeader(method, pathPart, httpVersion, headerLines, "$host${if (port != 80) ":$port" else ""}")
                return TargetEndpoint(host, port, rewritten)
            }
        }

        // Case C: Host header already points to an Ethernet target IP (transparent HTTP proxy)
        val headerHostOnly = hostHeader.substringBefore(':').trim()
        val headerPort = hostHeader.substringAfter(':', "80").toIntOrNull() ?: 80
        val defaultTargetIp = primaryEthernetTargetIp(settings)
        val defaultTargetPort = primaryEthernetHttpPort(settings)

        val (finalHost, finalPort) = if (
            headerHostOnly.isNotBlank() &&
            ManagedEthernetLink.isValidUnicastIpv4(headerHostOnly) &&
            headerPort != settings.userspaceProxyPort
        ) {
            headerHostOnly to headerPort
        } else if (defaultTargetIp.isNotBlank()) {
            defaultTargetIp to defaultTargetPort
        } else {
            return null
        }

        val rewritten = rewriteHttpHeader(
            method = method,
            relativePath = rawUri.ifBlank { "/" },
            httpVersion = httpVersion,
            headerLines = headerLines,
            targetHostHeader = "$finalHost${if (finalPort != 80) ":$finalPort" else ""}"
        )
        return TargetEndpoint(finalHost, finalPort, rewritten)
    }

    private fun rewriteHttpHeader(
        method: String,
        relativePath: String,
        httpVersion: String,
        headerLines: List<String>,
        targetHostHeader: String
    ): ByteArray {
        val sb = StringBuilder()
        sb.append("$method $relativePath $httpVersion\r\n")
        var wroteHost = false
        for (i in 1 until headerLines.size) {
            val line = headerLines[i]
            if (line.isBlank()) continue
            if (line.startsWith("Proxy-Connection:", ignoreCase = true) ||
                line.startsWith("Proxy-Authorization:", ignoreCase = true)
            ) {
                continue
            }
            if (line.startsWith("Host:", ignoreCase = true)) {
                sb.append("Host: $targetHostHeader\r\n")
                wroteHost = true
            } else {
                sb.append(line).append("\r\n")
            }
        }
        if (!wroteHost) {
            sb.append("Host: $targetHostHeader\r\n")
        }
        sb.append("\r\n")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun primaryEthernetTargetIp(settings: EthernetBridgeSettings): String {
        val peer = settings.ethernetPeerAddress.trim()
        if (ManagedEthernetLink.isValidUnicastIpv4(peer)) return peer
        return settings.rules
            .firstOrNull { it.enabled && it.bindOutboundToEthernet && ManagedEthernetLink.isValidUnicastIpv4(it.targetIp) }
            ?.targetIp
            ?.trim()
            .orEmpty()
    }

    private fun primaryEthernetHttpPort(settings: EthernetBridgeSettings): Int {
        return settings.rules
            .firstOrNull { it.enabled && it.bindOutboundToEthernet && (it.targetPort == 80 || it.targetPort == 8080 || it.targetPort == 443) }
            ?.targetPort
            ?: 80
    }

    fun buildPacScript(
        proxyHost: String,
        proxyPort: Int,
        settings: EthernetBridgeSettings,
        ethernetMonitor: EthernetInterfaceMonitor
    ): String {
        val subnets24 = linkedSetOf<String>()
        ethernetMonitor.interfaceInfo.value.ipv4Addresses
            .map { it.substringBefore('/').trim() }
            .filter { ManagedEthernetLink.isValidUnicastIpv4(it) }
            .forEach { ip ->
                val p = ip.split('.')
                if (p.size == 4) subnets24.add("${p[0]}.${p[1]}.${p[2]}.0")
            }

        val peerIp = primaryEthernetTargetIp(settings)
        if (ManagedEthernetLink.isValidUnicastIpv4(peerIp)) {
            val p = peerIp.split('.')
            if (p.size == 4) subnets24.add("${p[0]}.${p[1]}.${p[2]}.0")
        }

        settings.rules
            .filter { it.enabled && ManagedEthernetLink.isValidUnicastIpv4(it.targetIp) }
            .forEach { rule ->
                val p = rule.targetIp.trim().split('.')
                if (p.size == 4) subnets24.add("${p[0]}.${p[1]}.${p[2]}.0")
            }

        if (subnets24.isEmpty()) {
            subnets24.add("192.168.1.0")
        }

        val conditions = subnets24.joinToString(" || ") { net ->
            "isInNet(host, \"$net\", \"255.255.255.0\")"
        }

        return """
            function FindProxyForURL(url, host) {
                if ($conditions) {
                    return "PROXY $proxyHost:$proxyPort; SOCKS5 $proxyHost:$proxyPort; DIRECT";
                }
                return "DIRECT";
            }
        """.trimIndent() + "\n"
    }

    private fun connectBoundEthernet(
        ethernetMonitor: EthernetInterfaceMonitor,
        targetHost: String,
        targetPort: Int,
        connectTimeoutMs: Int,
        useTcpNoDelay: Boolean
    ): Socket {
        val socket = ethernetMonitor.createBoundTcpSocket(true)
        try {
            runCatching {
                socket.tcpNoDelay = useTcpNoDelay
                socket.keepAlive = true
            }
            socket.connect(
                ethernetMonitor.targetAddress(targetHost, targetPort, true),
                connectTimeoutMs
            )
            return socket
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) return false
            offset += read
        }
        return true
    }
}
