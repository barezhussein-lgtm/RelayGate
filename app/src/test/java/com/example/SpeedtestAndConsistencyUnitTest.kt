package com.example

import com.example.model.DiscoveredRelayHost
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.network.DomainRoutingEngine
import com.example.network.HostBeaconBroadcaster
import com.example.network.RelayHostDiscovery
import com.example.network.SocketRelayEngine
import com.example.network.UpstreamVpnProxyDialer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class SpeedtestAndConsistencyUnitTest {

    @Test
    fun pacScriptRoutesBypassRulesToHostProxyNotGuestDirect() {
        val config = GatewayConfig(
            httpEnabled = true,
            httpPort = 8080,
            socksEnabled = true,
            socksPort = 1080,
            domainRoutingRules = listOf(
                DomainRoutingRule("speedtest.net", DomainRouteAction.BYPASS, "Ookla"),
                DomainRoutingRule("media.example.com", DomainRouteAction.SOCKS5, "SOCKS")
            )
        )
        val pac = DomainRoutingEngine.buildPacScript("192.168.49.1", config)

        // BYPASS rules must route to the Host proxy so Wi-Fi Direct guests don't drop off the network
        assertTrue(pac.contains("""if (h === "speedtest.net" || dnsDomainIs(h, ".speedtest.net"))"""))
        assertTrue(pac.contains("""return "PROXY 192.168.49.1:8080; SOCKS5 192.168.49.1:1080; DIRECT"; // Host VPN Bypass"""))
        assertTrue(pac.contains("""return "SOCKS5 192.168.49.1:1080; PROXY 192.168.49.1:8080; DIRECT";"""))
    }

    @Test
    fun speedtestBypassPresetsIncludeExpectedServicesAndValidPatterns() {
        val ids = DomainRoutingEngine.SPEEDTEST_BYPASS_PRESETS.map { it.id }.toSet()
        assertTrue(ids.contains("ookla"))
        assertTrue(ids.contains("fast"))
        assertTrue(ids.contains("nperf"))

        DomainRoutingEngine.SPEEDTEST_BYPASS_PRESETS.forEach { preset ->
            assertTrue("Preset ${preset.id} should have domains", preset.domains.isNotEmpty())
            preset.domains.forEach { domain ->
                assertNotNull(
                    "Preset ${preset.id} domain '$domain' must be valid",
                    DomainRoutingEngine.normalizeAndValidatePattern(domain)
                )
            }
        }
    }

    @Test
    fun beaconPayloadAndDiscoveryParseHostCapabilityAndAuthFlags() {
        val authConfig = GatewayConfig(
            httpEnabled = true,
            socksEnabled = false,
            dnsEnabled = false,
            authEnabled = true,
            httpPort = 8888,
            socksPort = 1088,
            dnsPort = 5355
        )
        val payload = HostBeaconBroadcaster.buildBeaconPayload(
            hostIp = "192.168.49.1",
            config = authConfig,
            vpnActive = true,
            httpRunning = true,
            socksRunning = false,
            dnsRunning = false
        )
        val parsed = RelayHostDiscovery.parseBeaconPacket(payload)
        assertNotNull(parsed)
        assertEquals("192.168.49.1", parsed!!.hostIp)
        assertEquals(8888, parsed.httpPort)
        assertTrue(parsed.httpRunning)
        assertFalse(parsed.socksRunning)
        assertFalse(parsed.dnsRunning)
        assertTrue(parsed.authRequired)
        assertTrue(parsed.hasClientModeBlockingIssue)
        assertTrue(parsed.clientCompatibilityWarning!!.contains("Proxy Authentication"))
    }

    @Test
    fun discoveredHostCompatibilityFlagsDistinguishBlockingVsDegradedVsHealthy() {
        val healthy = DiscoveredRelayHost(
            hostIp = "192.168.49.1",
            httpRunning = true,
            socksRunning = true,
            dnsRunning = true,
            authRequired = false
        )
        assertFalse(healthy.hasClientModeBlockingIssue)
        assertNull(healthy.clientCompatibilityWarning)

        val degradedNoSocks = healthy.copy(socksRunning = false)
        assertFalse(degradedNoSocks.hasClientModeBlockingIssue)
        assertNotNull(degradedNoSocks.clientCompatibilityWarning)
        assertTrue(degradedNoSocks.clientCompatibilityWarning!!.contains("SOCKS5"))

        val blockedHttpOff = healthy.copy(httpRunning = false)
        assertTrue(blockedHttpOff.hasClientModeBlockingIssue)
        assertNotNull(blockedHttpOff.clientCompatibilityWarning)
    }

    @Test
    fun relayBidirectionalWithCloseClientOnRemoteEofExitsPromptlyWithoutKeepAliveStall() {
        runBlocking {
        // Simulates a plain HTTP Connection: close response where client keeps upload open
        val clientListener = ServerSocket(0)
        val remoteListener = ServerSocket(0)
        try {
            val clientSide = Socket("127.0.0.1", clientListener.localPort)
            val proxyClientSock = clientListener.accept()

            val proxyRemoteSock = Socket("127.0.0.1", remoteListener.localPort)
            val remoteSide = remoteListener.accept()

            val responsePayload = "HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\nPONG"
            remoteSide.getOutputStream().write(responsePayload.toByteArray(Charsets.US_ASCII))
            remoteSide.getOutputStream().flush()
            remoteSide.close() // Remote finishes and sends EOF

            val startedMs = System.currentTimeMillis()
            SocketRelayEngine.relayBidirectional(
                clientSocket = proxyClientSock,
                clientIn = proxyClientSock.getInputStream(),
                clientOut = proxyClientSock.getOutputStream(),
                remoteSocket = proxyRemoteSock,
                remoteIn = proxyRemoteSock.getInputStream(),
                remoteOut = proxyRemoteSock.getOutputStream(),
                clientIp = "127.0.0.1",
                recordTelemetry = false,
                closeClientOnRemoteEof = true
            )
            val elapsedMs = System.currentTimeMillis() - startedMs

            val received = ByteArray(responsePayload.length)
            var offset = 0
            val cin = clientSide.getInputStream()
            while (offset < received.size) {
                val n = cin.read(received, offset, received.size - offset)
                if (n <= 0) break
                offset += n
            }
            assertEquals(responsePayload, String(received, 0, offset, Charsets.US_ASCII))
            // Must finish rapidly instead of hanging on the 120s idle read timeout
            assertTrue("Expected prompt teardown (< 3000ms), got ${elapsedMs}ms", elapsedMs < 3_000L)

            runCatching { clientSide.close() }
            runCatching { proxyClientSock.close() }
            runCatching { proxyRemoteSock.close() }
        } finally {
            runCatching { clientListener.close() }
            runCatching { remoteListener.close() }
        }
        }
    }

    @Test
    fun upstreamHttpConnectRejectionOnCustomPortIncludesDiagnosticHint() {
        val mockHttpProxy = ServerSocket(0)
        try {
            val acceptThread = Thread {
                runCatching {
                    mockHttpProxy.accept().use { sock ->
                        val buf = ByteArray(1024)
                        sock.getInputStream().read(buf)
                        sock.getOutputStream().write(
                            "HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII)
                        )
                        sock.getOutputStream().flush()
                    }
                }
            }
            acceptThread.start()

            var thrown: IOException? = null
            try {
                UpstreamVpnProxyDialer.dialHttpConnectTunnel(
                    proxyHost = "127.0.0.1",
                    proxyPort = mockHttpProxy.localPort,
                    targetHost = "speedtest.example.com",
                    targetPort = 8080,
                    timeoutMs = 3_000
                )
            } catch (e: IOException) {
                thrown = e
            }
            acceptThread.join(2_000)

            assertNotNull("Expected HTTP CONNECT 403 failure", thrown)
            assertTrue(
                "Expected non-443 diagnostic hint in: ${thrown?.message}",
                thrown!!.message!!.contains("8080") && thrown.message!!.contains("SOCKS5")
            )
        } finally {
            runCatching { mockHttpProxy.close() }
        }
    }
}
