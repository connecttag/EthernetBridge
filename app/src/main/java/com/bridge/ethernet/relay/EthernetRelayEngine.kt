package com.bridge.ethernet.relay

import android.content.Context
import com.bridge.ethernet.R
import com.bridge.ethernet.model.EthernetBridgeSettings
import com.bridge.ethernet.model.PortForwardRule
import com.bridge.ethernet.model.RelayProtocol
import com.bridge.ethernet.model.RelayTrafficStats
import com.bridge.ethernet.model.EthernetNetworkPolicy
import com.bridge.ethernet.network.EthernetInterfaceMonitor
import com.bridge.ethernet.network.ManagedEthernetLink
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EthernetRelayEngine(
    context: Context,
    private val ethernetMonitor: EthernetInterfaceMonitor,
    externalScope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val relayScope = CoroutineScope(externalScope.coroutineContext + SupervisorJob(externalScope.coroutineContext[Job]) + Dispatchers.IO)
    private val lifecycle = Mutex()
    private val listeningRules = AtomicInteger(0)
    private val failedRules = AtomicInteger(0)

    private val ruleJobs = CopyOnWriteArrayList<Job>()
    private val openSockets = CopyOnWriteArrayList<Closeable>()

    private val rxCounter = AtomicLong(0L)
    private val txCounter = AtomicLong(0L)
    private val activeSessionsCounter = AtomicInteger(0)
    @Volatile private var maxRetainedLogLines: Int = 100

    private val _stats = MutableStateFlow(RelayTrafficStats())
    val stats: StateFlow<RelayTrafficStats> = _stats.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun appendExternalLog(entry: String) {
        appendLog(entry)
    }

    private fun appendLog(entry: String) {
        val limit = maxRetainedLogLines.coerceIn(20, 500)
        _logs.update { (it + entry).takeLast(limit) }
    }

    private fun publishStats(running: Boolean = _stats.value.isRunning) {
        _stats.update { it.copy(
            rxBytes = rxCounter.get(),
            txBytes = txCounter.get(),
            activeSessions = activeSessionsCounter.get().coerceAtLeast(0),
            isRunning = running,
            listeningRules = listeningRules.get().coerceAtLeast(0),
            failedRules = failedRules.get().coerceAtLeast(0)
        ) }
    }

    suspend fun start(settings: EthernetBridgeSettings) = lifecycle.withLock { withContext(Dispatchers.IO) {
        stopInternal()
        failedRules.set(0)
        maxRetainedLogLines = settings.maxLogLines.coerceIn(20, 500)
        ethernetMonitor.refresh()

        if (settings.autoConfigureStaticIp && ethernetMonitor.interfaceInfo.value.connected) {
                val currentIps = ethernetMonitor.interfaceInfo.value.ipv4Addresses
                val result = ManagedEthernetLink.applySettings(appContext, settings, currentIps)
                result.onSuccess { assignedIp ->
                    ethernetMonitor.updateStaticIpStatus(assignedIp)
                    appendLog(appContext.getString(R.string.log_static_ip_ready, assignedIp))
                }.onFailure { err ->
                    val reason = err.message ?: "STATIC_IP_ERROR"
                    ethernetMonitor.updateStaticIpStatus(reason)
                    appendLog(appContext.getString(R.string.log_static_ip_failed, reason))
                }
        } else {
            ethernetMonitor.updateStaticIpStatus("")
        }

        val ethIfName = ethernetMonitor.interfaceInfo.value.interfaceName.ifBlank { "eth0" }
        val natApplied = if (settings.enableRootNat) {
            configureRootNat(enable = true, ethInterface = ethIfName)
        } else {
            false
        }

        _stats.value = RelayTrafficStats(
            rxBytes = rxCounter.get(),
            txBytes = txCounter.get(),
            activeSessions = 0,
            isRunning = true,
            rootNatActive = natApplied,
            rootNatSummary = if (natApplied) appContext.getString(R.string.root_nat_route_summary, ethIfName) else "",
            userspaceProxyActive = false,
            userspaceProxyPort = settings.userspaceProxyPort.coerceIn(1024, 65535)
        )

        ethernetMonitor.refresh()
        if (settings.enableUserspaceProxy) {
            startUserspaceProxy(settings)
        }
        settings.rules.filter { it.enabled }.forEach { rule ->
            if (!EthernetNetworkPolicy.ruleValid(rule)) {
                failedRules.incrementAndGet()
                appendLog(appContext.getString(R.string.log_rule_invalid, rule.name))
                publishStats()
                return@forEach
            }
            if (rule.bindOutboundToEthernet && !ethernetMonitor.interfaceInfo.value.connected) {
                appendLog(appContext.getString(R.string.log_rule_waiting_ethernet, rule.name))
                return@forEach
            }
            when (rule.protocol) {
                RelayProtocol.TCP -> startTcpRule(rule, settings)
                RelayProtocol.UDP -> startUdpRule(rule, settings)
            }
        }
    } }

    suspend fun stop() = lifecycle.withLock { withContext(Dispatchers.IO) { stopInternal() } }

    private suspend fun stopInternal() {
        val retiring = ruleJobs.toList()
        ruleJobs.forEach { it.cancel() }
        ruleJobs.clear()

        openSockets.forEach { runCatching { it.close() } }
        openSockets.clear()
        retiring.joinAll()
        listeningRules.set(0)

        activeSessionsCounter.set(0)
        if (_stats.value.rootNatActive) {
            val ethIfName = ethernetMonitor.interfaceInfo.value.interfaceName.ifBlank { "eth0" }
            configureRootNat(enable = false, ethInterface = ethIfName)
        }
        _stats.value = _stats.value.copy(
            isRunning = false,
            activeSessions = 0,
            rootNatActive = false,
            rootNatSummary = "",
            userspaceProxyActive = false,
            listeningRules = 0
        )
    }

    private fun startUserspaceProxy(settings: EthernetBridgeSettings) {
        val proxyPort = settings.userspaceProxyPort.coerceIn(1024, 65535)
        val bufSize = settings.bufferSizeBytes.coerceIn(512, 65536)
        val connectTimeoutMs = settings.connectTimeoutSec.coerceIn(1, 60) * 1000
        val useTcpNoDelay = settings.tcpNoDelay

        val job = relayScope.launch {
            val server = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(proxyPort))
                }
            }.getOrElse { err ->
                appendLog(appContext.getString(R.string.log_userspace_proxy_failed, proxyPort, err.message ?: "BIND_FAILED"))
                return@launch
            }

            openSockets.add(server)
            _stats.update { it.copy(userspaceProxyActive = true, userspaceProxyPort = proxyPort) }
            appendLog(appContext.getString(R.string.log_userspace_proxy_started, proxyPort))

            try {
                while (isActive && !server.isClosed) {
                    val inbound = runCatching { server.accept() }.getOrNull() ?: break
                    runCatching { inbound.tcpNoDelay = useTcpNoDelay }
                    openSockets.add(inbound)

                    launch {
                        activeSessionsCounter.incrementAndGet()
                        publishStats()

                        var outbound: java.net.Socket? = null
                        try {
                            EthernetUserspaceProxy.handleClient(
                                inbound = inbound,
                                settings = settings,
                                ethernetMonitor = ethernetMonitor,
                                connectTimeoutMs = connectTimeoutMs,
                                useTcpNoDelay = useTcpNoDelay
                            ) { connectedSocket, initialPayload ->
                                outbound = connectedSocket
                                openSockets.add(connectedSocket)
                                if (initialPayload.isNotEmpty()) {
                                    val outStream = connectedSocket.getOutputStream()
                                    outStream.write(initialPayload)
                                    outStream.flush()
                                    txCounter.addAndGet(initialPayload.size.toLong())
                                    publishStats()
                                }
                            }

                            val connection = outbound
                            if (connection != null && !connection.isClosed && !inbound.isClosed) {
                                val upJob = launch {
                                    val buf = ByteArray(bufSize)
                                    try {
                                        val input = inbound.getInputStream()
                                        val output = connection.getOutputStream()
                                        while (isActive && !inbound.isClosed && !connection.isClosed) {
                                            val n = input.read(buf)
                                            if (n <= 0) break
                                            output.write(buf, 0, n)
                                            output.flush()
                                            txCounter.addAndGet(n.toLong())
                                            publishStats()
                                        }
                                    } catch (_: Exception) {
                                    } finally {
                                        runCatching { connection.shutdownOutput() }
                                    }
                                }

                                val downJob = launch {
                                    val buf = ByteArray(bufSize)
                                    try {
                                        val input = connection.getInputStream()
                                        val output = inbound.getOutputStream()
                                        while (isActive && !inbound.isClosed && !connection.isClosed) {
                                            val n = input.read(buf)
                                            if (n <= 0) break
                                            output.write(buf, 0, n)
                                            output.flush()
                                            rxCounter.addAndGet(n.toLong())
                                            publishStats()
                                        }
                                    } catch (_: Exception) {
                                    } finally {
                                        runCatching { inbound.shutdownOutput() }
                                    }
                                }

                                joinAll(upJob, downJob)
                            }
                        } catch (_: Exception) {
                        } finally {
                            runCatching { inbound.close() }
                            runCatching { outbound?.close() }
                            openSockets.remove(inbound)
                            openSockets.remove(outbound)
                            activeSessionsCounter.decrementAndGet()
                            publishStats()
                        }
                    }.invokeOnCompletion {
                        runCatching { inbound.close() }
                        openSockets.remove(inbound)
                    }
                }
            } finally {
                runCatching { server.close() }
                openSockets.remove(server)
                _stats.update { it.copy(userspaceProxyActive = false) }
            }
        }
        ruleJobs.add(job)
    }

    private fun startTcpRule(rule: PortForwardRule, settings: EthernetBridgeSettings) {
        val bufSize = settings.bufferSizeBytes.coerceIn(512, 65536)
        val connectTimeoutMs = settings.connectTimeoutSec.coerceIn(1, 60) * 1000
        val useTcpNoDelay = settings.tcpNoDelay

        val job = relayScope.launch {
            val server = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(rule.listenPort))
                }
            }.getOrElse { err ->
                failedRules.incrementAndGet()
                publishStats()
                appendLog(
                    appContext.getString(
                        R.string.log_rule_bind_error,
                        rule.name,
                        rule.listenPort,
                        err.message ?: "BIND_FAILED"
                    )
                )
                return@launch
            }

            openSockets.add(server)
            listeningRules.incrementAndGet()
            publishStats()
            appendLog(
                appContext.getString(
                    R.string.log_rule_started,
                    rule.protocol.name,
                    rule.name,
                    rule.listenPort,
                    rule.targetIp,
                    rule.targetPort
                )
            )

            try {
                while (isActive && !server.isClosed) {
                    val inbound = runCatching { server.accept() }.getOrNull() ?: break
                    runCatching { inbound.tcpNoDelay = useTcpNoDelay }
                    openSockets.add(inbound)

                    launch {
                        activeSessionsCounter.incrementAndGet()
                        publishStats()

                        var outbound: java.net.Socket? = null
                        try {
                            val connection = ethernetMonitor.createBoundTcpSocket(rule.bindOutboundToEthernet)
                            outbound = connection
                            openSockets.add(connection)
                            runCatching { connection.tcpNoDelay = useTcpNoDelay; connection.keepAlive = true }
                            connection.connect(
                                ethernetMonitor.targetAddress(rule.targetIp, rule.targetPort, rule.bindOutboundToEthernet),
                                connectTimeoutMs
                            )

                            val upJob = launch {
                                val buf = ByteArray(bufSize)
                                try {
                                    val input = inbound.getInputStream()
                                    val output = connection.getOutputStream()
                                    while (isActive && !inbound.isClosed && !connection.isClosed) {
                                        val n = input.read(buf)
                                        if (n <= 0) break
                                        output.write(buf, 0, n)
                                        output.flush()
                                        txCounter.addAndGet(n.toLong())
                                        publishStats()
                                    }
                                } catch (_: Exception) {
                                } finally {
                                    runCatching { connection.shutdownOutput() }
                                }
                            }

                            val downJob = launch {
                                val buf = ByteArray(bufSize)
                                try {
                                    val input = connection.getInputStream()
                                    val output = inbound.getOutputStream()
                                    while (isActive && !inbound.isClosed && !connection.isClosed) {
                                        val n = input.read(buf)
                                        if (n <= 0) break
                                        output.write(buf, 0, n)
                                        output.flush()
                                        rxCounter.addAndGet(n.toLong())
                                        publishStats()
                                    }
                                } catch (_: Exception) {
                                } finally {
                                    runCatching { inbound.shutdownOutput() }
                                }
                            }

                            joinAll(upJob, downJob)
                        } catch (connectErr: Exception) {
                            appendLog(
                                appContext.getString(
                                    R.string.log_rule_connect_error,
                                    rule.name,
                                    rule.targetIp,
                                    rule.targetPort,
                                    connectErr.message ?: "CONNECT_ERROR"
                                )
                            )
                        } finally {
                            runCatching { inbound.close() }
                            runCatching { outbound?.close() }
                            openSockets.remove(inbound)
                            openSockets.remove(outbound)
                            activeSessionsCounter.decrementAndGet()
                            publishStats()
                        }
                    }
                    .invokeOnCompletion {
                        runCatching { inbound.close() }
                        openSockets.remove(inbound)
                    }
                }
            } finally {
                runCatching { server.close() }
                openSockets.remove(server)
                listeningRules.decrementAndGet()
                publishStats()
            }
        }
        ruleJobs.add(job)
    }

    private class UdpClientSession(
        val clientAddress: InetSocketAddress,
        val ethSocket: DatagramSocket,
        val replyJob: Job,
        @Volatile var lastActiveMillis: Long = android.os.SystemClock.elapsedRealtime()
    ) : Closeable {
        override fun close() {
            replyJob.cancel()
            runCatching { ethSocket.close() }
        }
    }

    private fun startUdpRule(rule: PortForwardRule, settings: EthernetBridgeSettings) {
        val bufSize = EthernetNetworkPolicy.MAX_UDP_PACKET_BYTES

        val job = relayScope.launch {
            val listenSocket = runCatching {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    receiveBufferSize = 262_144
                    sendBufferSize = 262_144
                    bind(InetSocketAddress(rule.listenPort))
                }
            }.getOrElse { err ->
                failedRules.incrementAndGet()
                publishStats()
                appendLog(
                    appContext.getString(
                        R.string.log_rule_bind_error,
                        rule.name,
                        rule.listenPort,
                        err.message ?: "UDP_BIND_FAILED"
                    )
                )
                return@launch
            }

            openSockets.add(listenSocket)
            listeningRules.incrementAndGet()
            publishStats()
            appendLog(
                appContext.getString(
                    R.string.log_rule_started,
                    rule.protocol.name,
                    rule.name,
                    rule.listenPort,
                    rule.targetIp,
                    rule.targetPort
                )
            )

            val targetAddress = runCatching {
                ethernetMonitor.targetAddress(rule.targetIp, rule.targetPort, rule.bindOutboundToEthernet)
            }.getOrNull()

            val sessions = ConcurrentHashMap<InetSocketAddress, UdpClientSession>()
            val lastErrorAt = AtomicLong(0)
            fun packetError(error: Exception) {
                val now = android.os.SystemClock.elapsedRealtime()
                val previous = lastErrorAt.get()
                if (now - previous > 5_000 && lastErrorAt.compareAndSet(previous, now)) {
                    appendLog(appContext.getString(R.string.log_udp_error, rule.name,
                        error.message ?: error.javaClass.simpleName))
                }
            }

            val reaperJob = launch {
                while (isActive && !listenSocket.isClosed) {
                    delay(15_000)
                    val now = android.os.SystemClock.elapsedRealtime()
                    val expired = sessions.entries.filter { now - it.value.lastActiveMillis > 60_000L }
                    if (expired.isNotEmpty()) {
                        expired.forEach { (addr, session) ->
                            if (sessions.remove(addr, session)) {
                                session.close()
                                openSockets.remove(session.ethSocket)
                                activeSessionsCounter.decrementAndGet()
                            }
                        }
                        publishStats()
                    }
                }
            }

            try {
                val buf = ByteArray(bufSize)
                while (isActive && !listenSocket.isClosed) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        listenSocket.receive(pkt)
                        if (targetAddress != null) {
                            val clientAddr = InetSocketAddress(pkt.address, pkt.port)
                            val session = sessions.computeIfAbsent(clientAddr) { addr ->
                                val sock = ethernetMonitor.createBoundDatagramSocket(rule.bindOutboundToEthernet)
                                sock.receiveBufferSize = 262_144
                                sock.sendBufferSize = 262_144
                                // Keep sendto's explicit destination: connected Android UDP sockets
                                // can suppress empty datagrams. Filter replies explicitly instead.
                                openSockets.add(sock)
                                activeSessionsCounter.incrementAndGet()
                                publishStats()
                                val replyJob = launch {
                                    val replyBuf = ByteArray(bufSize)
                                    while (isActive && !sock.isClosed && !listenSocket.isClosed) {
                                        val replyPkt = DatagramPacket(replyBuf, replyBuf.size)
                                        try {
                                            sock.receive(replyPkt)
                                            if (replyPkt.address != targetAddress.address || replyPkt.port != targetAddress.port) continue
                                            run {
                                                sessions[addr]?.lastActiveMillis = android.os.SystemClock.elapsedRealtime()
                                                listenSocket.send(
                                                    DatagramPacket(
                                                        replyPkt.data,
                                                        replyPkt.offset,
                                                        replyPkt.length,
                                                        addr.address,
                                                        addr.port
                                                    )
                                                )
                                                rxCounter.addAndGet(replyPkt.length.toLong())
                                                publishStats()
                                            }
                                        } catch (error: Exception) {
                                            if (sock.isClosed || listenSocket.isClosed) break
                                            packetError(error)
                                        }
                                    }
                                }
                                UdpClientSession(addr, sock, replyJob)
                            }
                            session.lastActiveMillis = android.os.SystemClock.elapsedRealtime()
                            session.ethSocket.send(
                                DatagramPacket(
                                    pkt.data,
                                    pkt.offset,
                                    pkt.length,
                                    targetAddress.address,
                                    targetAddress.port
                                )
                            )
                            txCounter.addAndGet(pkt.length.toLong())
                            publishStats()
                        }
                    } catch (error: Exception) {
                        if (listenSocket.isClosed) break
                        packetError(error)
                    }
                }
            } finally {
                reaperJob.cancel()
                sessions.values.forEach { session ->
                    session.close()
                    openSockets.remove(session.ethSocket)
                }
                sessions.clear()
                runCatching { listenSocket.close() }
                openSockets.remove(listenSocket)
                listeningRules.decrementAndGet()
                publishStats()
            }
        }
        ruleJobs.add(job)
    }

    private fun configureRootNat(enable: Boolean, ethInterface: String): Boolean {
        val safeIf = ethInterface.replace(Regex("[^A-Za-z0-9_.-]"), "")
        if (safeIf.isBlank()) return false
        val cmd = if (enable) {
            "sysctl -w net.ipv4.ip_forward=1 && iptables -t nat -C POSTROUTING -o $safeIf -j MASQUERADE 2>/dev/null || iptables -t nat -A POSTROUTING -o $safeIf -j MASQUERADE"
        } else {
            "iptables -t nat -D POSTROUTING -o $safeIf -j MASQUERADE 2>/dev/null"
        }
        return runCatching {
            val process = ProcessBuilder("su", "-c", cmd).start()
            process.waitFor() == 0
        }.getOrDefault(false)
    }
}
