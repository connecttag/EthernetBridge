package com.bridge.ethernet

import com.bridge.ethernet.model.*
import org.junit.Assert.*
import org.junit.Test

class EthernetNetworkPolicyTest {
    @Test fun manualProfilesUseTheirActualPrefixRatherThanAssuming24() {
        assertTrue(EthernetNetworkPolicy.staticPairValid("10.20.0.255", "10.20.1.4", 23))
        assertTrue(EthernetNetworkPolicy.staticPairValid("172.16.1.1", "172.16.200.3", 16))
        assertFalse(EthernetNetworkPolicy.staticPairValid("10.20.0.255", "10.20.1.4", 24))
        assertFalse(EthernetNetworkPolicy.staticPairValid("10.20.0.0", "10.20.0.4", 24))
        assertFalse(EthernetNetworkPolicy.staticPairValid("10.20.0.255", "10.20.0.4", 24))
        assertFalse(EthernetNetworkPolicy.staticPairValid("10.20.0.4", "10.20.0.4", 24))
        assertFalse(EthernetNetworkPolicy.staticPairValid("10.20.0.4", "10.20.0.5", 33))
    }

    @Test fun smallSubnetsGetAUsableDifferentPhoneAddress() {
        assertEquals("10.0.0.2", EthernetNetworkPolicy.phoneAddressFor("10.0.0.1", 30))
        assertEquals("10.0.0.1", EthernetNetworkPolicy.phoneAddressFor("10.0.0.2", 30))
        assertEquals("192.168.1.51", EthernetNetworkPolicy.phoneAddressFor("192.168.1.50"))
    }

    @Test fun rulesAcceptGeneralServiceHostsAndRejectUrlsAndInvalidPorts() {
        val rule = PortForwardRule("service", "Any TCP service", listenPort = 40000, targetIp = "controller.local", targetPort = 502)
        assertTrue(EthernetNetworkPolicy.ruleValid(rule))
        assertTrue(EthernetNetworkPolicy.ruleValid(rule.copy(targetIp = "2001:db8::7")))
        assertTrue(EthernetNetworkPolicy.ruleValid(rule.copy(targetIp = "127.0.0.1", bindOutboundToEthernet = false)))
        assertFalse(EthernetNetworkPolicy.ruleValid(rule.copy(targetIp = "http://user:pass@host")))
        assertFalse(EthernetNetworkPolicy.ruleValid(rule.copy(targetIp = "192.168.1.999")))
        assertFalse(EthernetNetworkPolicy.ruleValid(rule.copy(listenPort = 70000)))
        assertFalse(EthernetNetworkPolicy.ruleValid(rule.copy(targetPort = 0)))
        assertFalse(EthernetNetworkPolicy.ruleValid(rule.copy(targetIp = " ")))
    }
}
