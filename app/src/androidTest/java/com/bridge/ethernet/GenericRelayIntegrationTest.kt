package com.bridge.ethernet

import androidx.test.platform.app.InstrumentationRegistry
import com.bridge.ethernet.model.*
import com.bridge.ethernet.network.EthernetInterfaceMonitor
import com.bridge.ethernet.relay.EthernetRelayEngine
import java.net.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class GenericRelayIntegrationTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private fun freePort(): Int = ServerSocket(0, 1, loopback).use { it.localPort }
    private fun engine(scope: CoroutineScope): EthernetRelayEngine {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return EthernetRelayEngine(context, EthernetInterfaceMonitor(context), scope)
    }
    private suspend fun ready(relay: EthernetRelayEngine) = withTimeout(5_000) {
        while (relay.stats.value.listeningRules != 1) delay(10)
    }
    private fun config(protocol: RelayProtocol, port: Int, target: Int) = EthernetBridgeSettings(
        autoConfigureStaticIp = false, ethernetAddressMode = EthernetAddressMode.SYSTEM,
        bufferSizeBytes = 512, rules = listOf(PortForwardRule("test", "Binary service", protocol,
            port, "127.0.0.1", target, bindOutboundToEthernet = false)))

    @Test fun tcpBinaryDataAndHalfCloseSurviveRelayAndRestart() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val relay = engine(scope)
        val listenPort = freePort()
        try {
            ServerSocket(0, 1, loopback).use { target ->
                val echo = scope.async { target.accept().use { connection ->
                    val bytes = connection.getInputStream().readBytes()
                    connection.getOutputStream().write(bytes)
                } }
                val settings = config(RelayProtocol.TCP, listenPort, target.localPort)
                relay.start(settings); ready(relay)
                val payload = ByteArray(200_000) { (it * 31).toByte() }
                Socket().use { client ->
                    client.soTimeout = 5_000
                    client.connect(InetSocketAddress(loopback, listenPort), 2_000)
                    client.getOutputStream().write(payload)
                    client.shutdownOutput()
                    assertArrayEquals(payload, client.getInputStream().readBytes())
                }
                echo.await()
                withTimeout(3_000) { while (relay.stats.value.activeSessions != 0) delay(10) }
                assertEquals(payload.size.toLong(), relay.stats.value.rxBytes)
                assertEquals(payload.size.toLong(), relay.stats.value.txBytes)
                withTimeout(3_000) { relay.stop() }
                assertFalse(relay.stats.value.isRunning)
                relay.start(settings); ready(relay)
                assertEquals(1, relay.stats.value.listeningRules)
            }
        } finally { relay.stop(); scope.cancel() }
    }

    @Test fun udpPreservesLargeAndEmptyDatagramsWithoutAnyLogin() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val relay = engine(scope)
        try {
            DatagramSocket(0, loopback).use { target ->
                target.soTimeout = 5_000
                target.receiveBufferSize = 262_144
                target.sendBufferSize = 262_144
                val echo = scope.async {
                    repeat(2) {
                        val packet = DatagramPacket(ByteArray(65_535), 65_535)
                        target.receive(packet)
                        android.util.Log.i("EthernetRelayTest", "UDP echo received ${packet.length} bytes")
                        target.send(DatagramPacket(packet.data, packet.offset, packet.length, packet.address, packet.port))
                    }
                }
                val port = freePort()
                relay.start(config(RelayProtocol.UDP, port, target.localPort)); ready(relay)
                DatagramSocket().use { client ->
                    client.soTimeout = 5_000
                    client.receiveBufferSize = 262_144
                    for (payload in listOf(ByteArray(60_000) { (it * 17).toByte() }, byteArrayOf())) {
                        client.send(DatagramPacket(payload, payload.size, loopback, port))
                        val response = DatagramPacket(ByteArray(65_535), 65_535)
                        try { client.receive(response) }
                        catch (timeout: SocketTimeoutException) {
                            throw AssertionError("UDP payload=${payload.size}; stats=${relay.stats.value}; logs=${relay.logs.value}", timeout)
                        }
                        assertArrayEquals(payload, response.data.copyOfRange(response.offset, response.offset + response.length))
                    }
                }
                echo.await()
                assertEquals(60_000L, relay.stats.value.rxBytes)
                assertEquals(60_000L, relay.stats.value.txBytes)
            }
        } finally { relay.stop(); scope.cancel() }
    }
}
