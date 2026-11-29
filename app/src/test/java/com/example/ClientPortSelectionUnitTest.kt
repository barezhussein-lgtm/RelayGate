package com.example

import com.example.model.ClientPortSelection
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientPortSelectionUnitTest {

    @Test
    fun clientPortSelection_defaultsToAllThreePorts() {
        val selection = ClientPortSelection()
        assertEquals(3, selection.activeCount)
        assertTrue(selection.isValid)
        assertEquals("ALL 3 PORTS", selection.countBadge)
        assertEquals(listOf("HTTP", "SOCKS5", "DoH"), selection.activePortNames)
    }

    @Test
    fun clientPortSelection_rejectsZeroPortsAndNormalizes() {
        val empty = ClientPortSelection(useHttp = false, useSocks = false, useDns = false)
        assertEquals(0, empty.activeCount)
        assertFalse(empty.isValid)

        val normalized = empty.normalizedOrDefault()
        assertEquals(3, normalized.activeCount)
        assertTrue(normalized.isValid)

        val config = GatewayConfig(
            clientUseHttpPort = false,
            clientUseSocksPort = false,
            clientUseDnsPort = false
        )
        assertEquals(3, config.clientPortSelection.activeCount)
    }

    @Test
    fun withTargetCount_switchesCleanlyBetweenOneTwoAndThreePorts() {
        val allThree = ClientPortSelection(useHttp = true, useSocks = true, useDns = true)

        val twoPorts = allThree.withTargetCount(2)
        assertEquals(2, twoPorts.activeCount)
        assertEquals("2 PORTS", twoPorts.countBadge)
        assertTrue(twoPorts.useHttp)
        assertFalse(twoPorts.useSocks)
        assertTrue(twoPorts.useDns)

        val onePort = twoPorts.withTargetCount(1)
        assertEquals(1, onePort.activeCount)
        assertEquals("1 PORT", onePort.countBadge)
        assertTrue(onePort.useHttp)
        assertFalse(onePort.useSocks)
        assertFalse(onePort.useDns)

        // Preserves existing single port when already at 1 port
        val socksOnly = ClientPortSelection(useHttp = false, useSocks = true, useDns = false)
        assertEquals(socksOnly, socksOnly.withTargetCount(1))

        // Expanding SOCKS5-only to 2 ports keeps SOCKS5 and adds DoH
        val socksAndDns = socksOnly.withTargetCount(2)
        assertEquals(ClientPortSelection(useHttp = false, useSocks = true, useDns = true), socksAndDns)

        // Switching back to 3 enables all 3
        assertEquals(allThree, socksOnly.withTargetCount(3))
    }

    @Test
    fun hostCompatibility_httpOnlyIgnoresHostSocksAndDnsOff() {
        val host = DiscoveredRelayHost(
            hostIp = "192.168.49.1",
            httpRunning = true,
            socksRunning = false,
            dnsRunning = false,
            authRequired = false
        )
        val httpOnly = ClientPortSelection(useHttp = true, useSocks = false, useDns = false)
        assertFalse(host.hasBlockingIssueFor(httpOnly))
        assertNull(host.compatibilityWarningFor(httpOnly))

        // In All-3 mode, same host warns about SOCKS5 and DoH being OFF
        val allThree = ClientPortSelection()
        assertFalse(host.hasBlockingIssueFor(allThree))
        assertNotNull(host.compatibilityWarningFor(allThree))
    }

    @Test
    fun hostCompatibility_socksOnlyWorksEvenWhenHostHttpIsOff() {
        val host = DiscoveredRelayHost(
            hostIp = "192.168.49.1",
            httpPort = 8080,
            socksPort = 1088,
            dnsPort = 5353,
            httpRunning = false,
            socksRunning = true,
            dnsRunning = false,
            authRequired = false
        )
        val socksOnly = ClientPortSelection(useHttp = false, useSocks = true, useDns = false)
        assertFalse(host.hasBlockingIssueFor(socksOnly))
        assertNull(host.compatibilityWarningFor(socksOnly))
        assertEquals(1088, socksOnly.primaryPortFor(host))
        assertEquals("192.168.49.1 • SOCKS5 :1088", socksOnly.endpointSummary(host))
    }

    @Test
    fun hostCompatibility_dohOnlyAllowedEvenWhenHostProxyAuthIsEnabled() {
        val host = DiscoveredRelayHost(
            hostIp = "192.168.49.1",
            httpRunning = true,
            socksRunning = true,
            dnsRunning = true,
            authRequired = true
        )
        val dohOnly = ClientPortSelection(useHttp = false, useSocks = false, useDns = true)
        assertFalse(host.hasBlockingIssueFor(dohOnly))
        assertNull(host.compatibilityWarningFor(dohOnly))

        // Adding HTTP or SOCKS5 while Host Auth is ON is blocked
        val httpAndDoh = ClientPortSelection(useHttp = true, useSocks = false, useDns = true)
        assertTrue(host.hasBlockingIssueFor(httpAndDoh))
        assertNotNull(host.compatibilityWarningFor(httpAndDoh))
    }

    @Test
    fun hostCompatibility_blocksWhenOnlySelectedPortIsDisabledOnHost() {
        val host = DiscoveredRelayHost(
            hostIp = "192.168.49.1",
            httpRunning = true,
            socksRunning = false,
            dnsRunning = false
        )
        val socksOnly = ClientPortSelection(useHttp = false, useSocks = true, useDns = false)
        val dohOnly = ClientPortSelection(useHttp = false, useSocks = false, useDns = true)
        val socksAndDoh = ClientPortSelection(useHttp = false, useSocks = true, useDns = true)

        assertTrue(host.hasBlockingIssueFor(socksOnly))
        assertTrue(host.hasBlockingIssueFor(dohOnly))
        assertTrue(host.hasBlockingIssueFor(socksAndDoh))
        assertNotNull(host.compatibilityWarningFor(socksOnly))
        assertNotNull(host.compatibilityWarningFor(dohOnly))
        assertNotNull(host.compatibilityWarningFor(socksAndDoh))
    }
}
