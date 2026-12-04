package com.example

import com.example.model.ClientTunnelState
import com.example.model.GatewayConfig
import com.example.network.HostBeaconBroadcaster
import com.example.network.RelayHostDiscovery
import com.example.service.ClientProxyVpnService
import com.example.service.ClientProxyVpnService.Companion.HostProbeOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException

class ClientHostAutoDisconnectUnitTest {

    @Test
    fun hostGoodbyePayload_isIgnoredByDiscoveryAndParsedByGoodbyeHelper() {
        val cfg = GatewayConfig(
            httpEnabled = true,
            httpPort = 8080,
            socksEnabled = true,
            socksPort = 1080,
            dnsEnabled = true,
            dnsPort = 5353
        )
        val goodbyeJson = HostBeaconBroadcaster.buildGoodbyePayload("192.168.49.1", cfg)
        assertTrue(goodbyeJson.contains("\"status\":\"stopped\""))

        // Discovery parser must NOT surface a stopped Host as an active host
        assertNull(RelayHostDiscovery.parseBeaconPacket(goodbyeJson, senderIpFallback = "192.168.49.1"))

        // Goodbye parser extracts valid private LAN IP
        assertEquals(
            "192.168.49.1",
            RelayHostDiscovery.parseGoodbyeHostIp(goodbyeJson, senderIpFallback = null)
        )
        assertEquals(
            "192.168.43.1",
            RelayHostDiscovery.parseGoodbyeHostIp(
                """{"service":"RelayGate","status":"stopped"}""",
                senderIpFallback = "192.168.43.1"
            )
        )

        // Active beacon payload is NOT treated as goodbye and IS parsed as a live host
        val liveJson = HostBeaconBroadcaster.buildBeaconPayload("192.168.49.1", vpnActive = true, config = cfg)
        assertNull(RelayHostDiscovery.parseGoodbyeHostIp(liveJson, senderIpFallback = "192.168.49.1"))
        val parsedLive = RelayHostDiscovery.parseBeaconPacket(liveJson, senderIpFallback = "192.168.49.1")
        assertNotNull(parsedLive)
        assertEquals("192.168.49.1", parsedLive?.hostIp)

        // Reject public IPs and non-RelayGate packets
        assertNull(
            RelayHostDiscovery.parseGoodbyeHostIp(
                """{"service":"RelayGate","ip":"8.8.8.8","status":"stopped"}""",
                senderIpFallback = "8.8.8.8"
            )
        )
        assertNull(
            RelayHostDiscovery.parseGoodbyeHostIp(
                """{"service":"OtherApp","ip":"192.168.49.1","status":"stopped"}""",
                senderIpFallback = "192.168.49.1"
            )
        )
    }

    @Test
    fun classifyTcpConnectFailure_distinguishesConnectionRefusedFromUnreachable() {
        assertEquals(
            HostProbeOutcome.CONNECTION_REFUSED,
            ClientProxyVpnService.classifyTcpConnectFailure(ConnectException("failed to connect: ECONNREFUSED (Connection refused)"))
        )
        assertEquals(
            HostProbeOutcome.CONNECTION_REFUSED,
            ClientProxyVpnService.classifyTcpConnectFailure(ConnectException("Connection refused"))
        )
        assertEquals(
            HostProbeOutcome.UNREACHABLE,
            ClientProxyVpnService.classifyTcpConnectFailure(ConnectException("ENETUNREACH (Network is unreachable)"))
        )
        assertEquals(
            HostProbeOutcome.UNREACHABLE,
            ClientProxyVpnService.classifyTcpConnectFailure(NoRouteToHostException("No route to host"))
        )
        assertEquals(
            HostProbeOutcome.UNREACHABLE,
            ClientProxyVpnService.classifyTcpConnectFailure(SocketTimeoutException("connect timed out"))
        )
    }

    @Test
    fun shouldDisconnectOnHostLoss_enforcesFastRefusedAndBoundedUnreachableThresholds() {
        assertFalse(ClientProxyVpnService.shouldDisconnectOnHostLoss(HostProbeOutcome.REACHABLE, 5, 5))

        // Connection refused disconnects after 2 rapid consecutive confirmations
        assertFalse(ClientProxyVpnService.shouldDisconnectOnHostLoss(HostProbeOutcome.CONNECTION_REFUSED, 1, 0))
        assertTrue(ClientProxyVpnService.shouldDisconnectOnHostLoss(HostProbeOutcome.CONNECTION_REFUSED, 2, 0))

        // Timeout / unreachable tolerates brief Wi-Fi jitter and disconnects at 3
        assertFalse(ClientProxyVpnService.shouldDisconnectOnHostLoss(HostProbeOutcome.UNREACHABLE, 0, 1))
        assertFalse(ClientProxyVpnService.shouldDisconnectOnHostLoss(HostProbeOutcome.UNREACHABLE, 0, 2))
        assertTrue(ClientProxyVpnService.shouldDisconnectOnHostLoss(HostProbeOutcome.UNREACHABLE, 0, 3))
    }

    @Test
    fun computeBackgroundDiscoveryIntervalMs_adaptsForLanScreenAndAge() {
        assertEquals(
            ClientProxyVpnService.BG_DISCOVERY_NO_LAN_MS,
            ClientProxyVpnService.computeBackgroundDiscoveryIntervalMs(
                attempt = 1,
                hasWifiOrLan = false,
                isScreenInteractive = true
            )
        )
        assertEquals(
            ClientProxyVpnService.BG_DISCOVERY_SCREEN_OFF_MS,
            ClientProxyVpnService.computeBackgroundDiscoveryIntervalMs(
                attempt = 1,
                hasWifiOrLan = true,
                isScreenInteractive = false
            )
        )
        assertEquals(
            ClientProxyVpnService.BG_DISCOVERY_FAST_MS,
            ClientProxyVpnService.computeBackgroundDiscoveryIntervalMs(
                attempt = 3,
                hasWifiOrLan = true,
                isScreenInteractive = true
            )
        )
        assertEquals(
            ClientProxyVpnService.BG_DISCOVERY_STEADY_MS,
            ClientProxyVpnService.computeBackgroundDiscoveryIntervalMs(
                attempt = 12,
                hasWifiOrLan = true,
                isScreenInteractive = true
            )
        )
    }

    @Test
    fun clientTunnelState_autoConnectWatchActiveDefaultsFalse() {
        val state = ClientTunnelState()
        assertFalse(state.autoConnectWatchActive)
    }
}
