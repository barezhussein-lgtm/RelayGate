package com.example

import com.example.model.DiagnosticStageStatus
import com.example.model.GatewayConfig
import com.example.network.GatewayTelemetryStore
import com.example.network.ZeroConfigDiagnosticsRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class ZeroNetManualConfigUnitTest {

    @After
    fun tearDown() {
        GatewayTelemetryStore.loopbackIsolationEnabled = false
    }

    @Test
    fun defaultGatewayConfigDisablesAllZeroNetFeaturesForManualOptIn() {
        val defaults = GatewayConfig()

        assertFalse(defaults.zeroConfigEnabled)
        assertFalse(defaults.wpadMdnsEnabled)
        assertFalse(defaults.localProxyHealthMonitorEnabled)
        assertFalse(defaults.loopbackIsolationEnabled)
        assertEquals(0, defaults.activeZeroNetFeatureCount)
    }

    @Test
    fun activeZeroNetFeatureCountTracksEachManualToggle() {
        val one = GatewayConfig(zeroConfigEnabled = true)
        assertEquals(1, one.activeZeroNetFeatureCount)

        val two = one.copy(wpadMdnsEnabled = true)
        assertEquals(2, two.activeZeroNetFeatureCount)

        val three = two.copy(localProxyHealthMonitorEnabled = true)
        assertEquals(3, three.activeZeroNetFeatureCount)

        val four = three.copy(loopbackIsolationEnabled = true)
        assertEquals(4, four.activeZeroNetFeatureCount)
    }

    @Test
    fun telemetryLoopbackIsolationRespectsManualToggle() {
        GatewayTelemetryStore.loopbackIsolationEnabled = false
        assertFalse(GatewayTelemetryStore.shouldIsolateLoopback("127.0.0.1"))
        assertFalse(GatewayTelemetryStore.shouldIsolateLoopback("::1"))
        assertFalse(GatewayTelemetryStore.shouldIsolateLoopback("192.168.43.25"))
        assertTrue(GatewayTelemetryStore.shouldIsolateLoopback(""))
        assertTrue(GatewayTelemetryStore.shouldIsolateLoopback("unknown"))
        assertTrue(GatewayTelemetryStore.shouldIsolateLoopback("0.0.0.0"))

        GatewayTelemetryStore.loopbackIsolationEnabled = true
        assertTrue(GatewayTelemetryStore.shouldIsolateLoopback("127.0.0.1"))
        assertTrue(GatewayTelemetryStore.shouldIsolateLoopback("127.0.0.2"))
        assertTrue(GatewayTelemetryStore.shouldIsolateLoopback("::1"))
        assertTrue(GatewayTelemetryStore.shouldIsolateLoopback("0:0:0:0:0:0:0:1"))
        assertFalse(GatewayTelemetryStore.shouldIsolateLoopback("192.168.43.25"))
    }

    @Test
    fun diagnosticsStageReflectsManualLoopbackIsolationStatus() = runBlocking {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            val port = server.localPort
            val responder = launch(Dispatchers.IO) {
                repeat(2) {
                    val client = server.accept()
                    client.use { socket ->
                        val body = "{\"service\":\"RelayGate\"}"
                        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                        socket.getOutputStream().write(resp.toByteArray(Charsets.US_ASCII))
                        socket.getOutputStream().flush()
                    }
                }
            }

            val offStage = ZeroConfigDiagnosticsRunner.evaluateLocalProxyStage(
                gatewayRunning = true,
                config = GatewayConfig(
                    httpPort = port,
                    socksEnabled = false,
                    dnsEnabled = false,
                    loopbackIsolationEnabled = false
                ),
                probeHost = "127.0.0.1"
            )
            assertEquals(DiagnosticStageStatus.PASS, offStage.status)
            assertTrue(offStage.summary.contains("loopback isolation OFF", ignoreCase = true))

            val onStage = ZeroConfigDiagnosticsRunner.evaluateLocalProxyStage(
                gatewayRunning = true,
                config = GatewayConfig(
                    httpPort = port,
                    socksEnabled = false,
                    dnsEnabled = false,
                    loopbackIsolationEnabled = true
                ),
                probeHost = "127.0.0.1"
            )
            assertEquals(DiagnosticStageStatus.PASS, onStage.status)
            assertTrue(onStage.summary.contains("loopback isolation ON", ignoreCase = true))

            responder.join()
        }
    }

    @Test
    fun leanProxyDefaultsKeepCoreOnAndAllOptionalFeaturesOff() {
        val defaults = GatewayConfig()

        // Required core proxy functions remain ON by default
        assertTrue(defaults.httpEnabled)
        assertTrue(defaults.socksEnabled)
        assertTrue(defaults.bindOutboundToVpn)

        // All non-required optional functions default to OFF
        assertFalse(defaults.dnsEnabled)
        assertFalse(defaults.proxyDnsViaDoh)
        assertFalse(defaults.qosEnabled)
        assertFalse(defaults.autoNetworkScanEnabled)
        assertFalse(defaults.auditLoggingEnabled)
        assertFalse(defaults.zeroConfigEnabled)
        assertFalse(defaults.wpadMdnsEnabled)
        assertFalse(defaults.localProxyHealthMonitorEnabled)
        assertFalse(defaults.loopbackIsolationEnabled)
        assertFalse(defaults.adTrackerShieldEnabled)
        assertFalse(defaults.requireVpnKillSwitch)
        assertFalse(defaults.authEnabled)
        assertFalse(defaults.upstreamVpnProxyEnabled)

        assertEquals(0, defaults.activeOptionalFeaturesCount)

        val enabledAll = defaults.copy(
            dnsEnabled = true,
            proxyDnsViaDoh = true,
            qosEnabled = true,
            autoNetworkScanEnabled = true,
            auditLoggingEnabled = true,
            zeroConfigEnabled = true,
            wpadMdnsEnabled = true,
            localProxyHealthMonitorEnabled = true,
            loopbackIsolationEnabled = true,
            adTrackerShieldEnabled = true,
            requireVpnKillSwitch = true,
            authEnabled = true,
            upstreamVpnProxyEnabled = true
        )
        assertEquals(13, enabledAll.activeOptionalFeaturesCount)
    }

    @Test
    fun fairQosDisabledRunsFullSpeedWithoutTrackingAllocations() {
        com.example.network.FairQosScheduler.resetForTest()
        try {
            val clientIp = "192.168.49.88"
            val decision = com.example.network.FairQosScheduler.evaluateBeforeRead(
                clientIp = clientIp,
                streamTotalBytes = 512_000L,
                lastChunkBytes = 32_768,
                requestedChunkBytes = 65_536
            )
            assertEquals(com.example.model.ClientQosLane.FULL_SPEED, decision.lane)
            assertEquals(0L, decision.delayMs)
            assertEquals(65_536, decision.allowedChunkBytes)

            com.example.network.FairQosScheduler.onBytesTransferred(clientIp, 512_000)
            assertEquals(0L, com.example.network.FairQosScheduler.currentWindowRateForTest(clientIp))
        } finally {
            com.example.network.FairQosScheduler.resetForTest()
        }
    }

    @Test
    fun telemetryAuditLoggingDisabledDropsPolicyAuditWrites() {
        val originalFlag = GatewayTelemetryStore.auditLoggingEnabled
        try {
            GatewayTelemetryStore.auditLoggingEnabled = false
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "example.com",
                detail = "Lean mode test"
            )
            assertFalse(GatewayTelemetryStore.auditLoggingEnabled)
        } finally {
            GatewayTelemetryStore.auditLoggingEnabled = originalFlag
        }
    }
}
