package com.example

import com.example.model.GatewayConfig
import com.example.model.ProxyHealthStatus
import com.example.network.DohResolver
import com.example.network.GatewayTelemetryStore
import com.example.network.HttpHttpsProxyServer
import com.example.network.LocalProxyHealthMonitor
import com.example.network.ProxySecurityGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

class LocalProxyHealthMonitorUnitTest {

    private fun allocateFreeLoopbackPort(): Int = ServerSocket().use { sock ->
        sock.reuseAddress = false
        sock.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        sock.localPort
    }

    @Test
    fun pingLocalProxyPort_returnsHealthyAgainstLiveLoopbackProxyServer() = runBlocking {
        val port = allocateFreeLoopbackPort()
        val cfg = GatewayConfig(
            bindAddress = "127.0.0.1",
            httpEnabled = true,
            httpPort = port
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = HttpHttpsProxyServer(
            dohResolver = DohResolver(),
            configProvider = { cfg },
            preferredLanIpProvider = { "127.0.0.1" },
            isVpnAllowed = { true }
        )
        try {
            val boundPort = server.startOnLoopback(scope, preferredPort = port, allowEphemeralFallback = false)
            delay(50)

            val bytesDownBefore = GatewayTelemetryStore.telemetry.value.totalBytesDown
            val bytesUpBefore = GatewayTelemetryStore.telemetry.value.totalBytesUp

            val result = LocalProxyHealthMonitor.pingLocalProxyPort(
                host = "127.0.0.1",
                port = boundPort
            )
            assertEquals(ProxyHealthStatus.HEALTHY, result.status)
            assertEquals("127.0.0.1", result.host)
            assertEquals(boundPort, result.port)
            assertTrue("Expected positive latency, got ${result.latencyMs}", result.latencyMs >= 1L)
            assertTrue(result.detail.contains("127.0.0.1:$boundPort"))

            // Loopback health-check /status replies must not inflate client telemetry throughput counters
            assertEquals(bytesDownBefore, GatewayTelemetryStore.telemetry.value.totalBytesDown)
            assertEquals(bytesUpBefore, GatewayTelemetryStore.telemetry.value.totalBytesUp)
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun pingLocalProxyPort_returnsUnreachableAgainstClosedLoopbackPort() = runBlocking {
        val closedPort = allocateFreeLoopbackPort()
        val result = LocalProxyHealthMonitor.pingLocalProxyPort(
            host = "127.0.0.1",
            port = closedPort,
            timeoutMs = 800
        )
        assertEquals(ProxyHealthStatus.UNREACHABLE, result.status)
        assertEquals("127.0.0.1", result.host)
        assertEquals(closedPort, result.port)
    }

    @Test
    fun pingLocalProxyPort_returnsDegradedWhenNonRelayGateServiceOccupiesPort() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dummyServer = ServerSocket().apply {
            reuseAddress = false
            bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        }
        val dummyPort = dummyServer.localPort
        val acceptJob = scope.launch {
            runCatching {
                dummyServer.accept().use { client ->
                    client.soTimeout = 1000
                    val buf = ByteArray(512)
                    client.getInputStream().read(buf)
                    val reply = "HTTP/1.1 200 OK\r\nContent-Length: 14\r\nConnection: close\r\n\r\n{\"app\":\"other\"}"
                    client.getOutputStream().write(reply.toByteArray(Charsets.US_ASCII))
                    client.getOutputStream().flush()
                }
            }
        }

        try {
            val result = LocalProxyHealthMonitor.pingLocalProxyPort(
                host = "127.0.0.1",
                port = dummyPort,
                timeoutMs = 1_000
            )
            assertEquals(ProxyHealthStatus.DEGRADED, result.status)
            assertEquals(dummyPort, result.port)
        } finally {
            acceptJob.cancel()
            runCatching { dummyServer.close() }
            scope.cancel()
        }
    }

    @Test
    fun selfProxyGuard_blocksRelayGateListeningPortsOnLoopbackAndLan() {
        val cfg = GatewayConfig(httpPort = 8080, socksPort = 1080, dnsPort = 5353, dnsEnabled = true)

        assertTrue(
            ProxySecurityGuard.isSelfProxyTarget(
                targetHost = "127.0.0.1",
                targetPort = 8080,
                config = cfg,
                localLanIp = "192.168.43.1"
            )
        )
        assertTrue(
            ProxySecurityGuard.isSelfProxyTarget(
                targetHost = "localhost",
                targetPort = 1080,
                config = cfg,
                localLanIp = "192.168.43.1"
            )
        )
        assertTrue(
            ProxySecurityGuard.isSelfProxyTarget(
                targetHost = "192.168.43.1",
                targetPort = 5353,
                config = cfg,
                localLanIp = "192.168.43.1"
            )
        )
        assertFalse(
            ProxySecurityGuard.isSelfProxyTarget(
                targetHost = "example.com",
                targetPort = 8080,
                config = cfg,
                localLanIp = "192.168.43.1"
            )
        )
        assertFalse(
            ProxySecurityGuard.isSelfProxyTarget(
                targetHost = "127.0.0.1",
                targetPort = 10808,
                config = cfg,
                localLanIp = "192.168.43.1"
            )
        )
    }
}
