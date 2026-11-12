package com.bridge.ethernet

import com.bridge.ethernet.model.BridgeThemeMode
import com.bridge.ethernet.model.EthernetBridgeSettings
import com.bridge.ethernet.model.PortForwardRule
import com.bridge.ethernet.model.RelayProtocol
import com.bridge.ethernet.model.WireGuardMode
import com.bridge.ethernet.network.ManagedEthernetLink
import com.bridge.ethernet.relay.EthernetUserspaceProxy
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EthernetBridgeModelsTest {

    @Test
    fun settingsAndForwardingRulesRoundTrip() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val original = EthernetBridgeSettings(
            wireGuardMode = WireGuardMode.WITH_WIREGUARD,
            enableRootNat = true,
            autoConfigureStaticIp = true,
            autoStartOnBoot = true,
            autoStartOnAppLaunch = true,
            autoStartOnEthernetLink = true,
            pauseOnEthernetDisconnect = true,
            autoConnectWireGuard = true,
            connectTimeoutSec = 10,
            bufferSizeBytes = 16384,
            tcpNoDelay = true,
            keepCpuAwake = true,
            keepScreenOn = true,
            themeMode = BridgeThemeMode.LIGHT,
            maxLogLines = 250,
            rules = listOf(
                PortForwardRule(
                    id = "r1",
                    name = "Camera-RTSP",
                    protocol = RelayProtocol.TCP,
                    listenPort = 8554,
                    targetIp = "192.168.1.50",
                    targetPort = 554,
                    bindOutboundToEthernet = true,
                    enabled = true
                ),
                PortForwardRule(
                    id = "r2",
                    name = "Telemetry-UDP",
                    protocol = RelayProtocol.UDP,
                    listenPort = 14550,
                    targetIp = "192.168.1.10",
                    targetPort = 14550,
                    bindOutboundToEthernet = true,
                    enabled = false
                )
            )
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<EthernetBridgeSettings>(encoded)
        assertEquals(original, decoded)
        assertEquals(2, decoded.rules.size)
        assertEquals(RelayProtocol.UDP, decoded.rules[1].protocol)
        assertEquals(false, decoded.rules[1].enabled)
    }

    @Test
    fun managedEthernetLinkSubnetAndStaticAddressCalculation() {
        assertEquals("192.168.1.50", ManagedEthernetLink.phoneAddressFor("192.168.1.64"))
        assertEquals("192.168.1.51", ManagedEthernetLink.phoneAddressFor("192.168.1.50"))
        assertTrue(ManagedEthernetLink.sameSubnet24("192.168.1.50/24", "192.168.1.64"))
        assertFalse(ManagedEthernetLink.sameSubnet24("192.168.2.50/24", "192.168.1.64"))
    }

    @Test
    fun userspaceProxyResolvesAbsoluteHttpAndDirectPrefix() {
        val settings = EthernetBridgeSettings(
            ethernetPeerAddress = "192.168.1.64",
            userspaceProxyAllowAllLan = true
        )
        val absEndpoint = EthernetUserspaceProxy.resolveHttpTarget(
            method = "GET",
            rawUri = "http://192.168.1.64/doc/page/login.asp",
            httpVersion = "HTTP/1.1",
            headerLines = listOf("GET http://192.168.1.64/doc/page/login.asp HTTP/1.1", "Host: 192.168.1.64"),
            settings = settings
        )
        assertNotNull(absEndpoint)
        assertEquals("192.168.1.64", absEndpoint?.host)
        assertEquals(80, absEndpoint?.port)

        val prefixEndpoint = EthernetUserspaceProxy.resolveHttpTarget(
            method = "GET",
            rawUri = "/ip/192.168.1.65:8080/live",
            httpVersion = "HTTP/1.1",
            headerLines = listOf("GET /ip/192.168.1.65:8080/live HTTP/1.1", "Host: 10.0.18.132:1080"),
            settings = settings
        )
        assertNotNull(prefixEndpoint)
        assertEquals("192.168.1.65", prefixEndpoint?.host)
        assertEquals(8080, prefixEndpoint?.port)
    }
}
