package com.example

import com.example.model.GatewayStatus
import com.example.network.GatewayTelemetryStore
import com.example.network.HostBeaconBroadcaster
import com.example.network.TunPacketRelay
import com.example.network.UpstreamPoolKey
import com.example.network.UpstreamSocketPoolManager
import com.example.service.ClientProxyVpnService
import com.example.service.ProxyGatewayService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class BatteryOptimizationUnitTest {

    @Test
    fun clientProxyVpnService_demandDrivenRadioLocksReleaseWhenIdleAndHoldOnStreams() {
        assertTrue(
            ClientProxyVpnService.shouldHoldRadioLocks(
                activeStreams = 1,
                millisSinceLastTraffic = 600_000L
            )
        )
        assertTrue(
            ClientProxyVpnService.shouldHoldRadioLocks(
                activeStreams = 0,
                millisSinceLastTraffic = ClientProxyVpnService.IDLE_LOCK_RELEASE_MS - 1L
            )
        )
        assertFalse(
            ClientProxyVpnService.shouldHoldRadioLocks(
                activeStreams = 0,
                millisSinceLastTraffic = ClientProxyVpnService.IDLE_LOCK_RELEASE_MS
            )
        )
    }

    @Test
    fun clientProxyVpnService_adaptiveTickerAndScreenOffHeartbeatCadence() {
        assertEquals(
            ClientProxyVpnService.TICKER_ACTIVE_MS,
            ClientProxyVpnService.computeTickerDelayMs(
                isIdleSample = false,
                millisSinceLastTraffic = 60_000L,
                isScreenInteractive = false
            )
        )
        assertEquals(
            ClientProxyVpnService.TICKER_ACTIVE_MS,
            ClientProxyVpnService.computeTickerDelayMs(
                isIdleSample = true,
                millisSinceLastTraffic = 5_000L,
                isScreenInteractive = false
            )
        )
        assertEquals(
            ClientProxyVpnService.TICKER_IDLE_INTERACTIVE_MS,
            ClientProxyVpnService.computeTickerDelayMs(
                isIdleSample = true,
                millisSinceLastTraffic = 30_000L,
                isScreenInteractive = true
            )
        )
        assertEquals(
            ClientProxyVpnService.TICKER_IDLE_SCREEN_OFF_MS,
            ClientProxyVpnService.computeTickerDelayMs(
                isIdleSample = true,
                millisSinceLastTraffic = 30_000L,
                isScreenInteractive = false
            )
        )

        // Screen-off idle skips 15s TCP probe and stretches cleanly to 45s
        assertFalse(
            ClientProxyVpnService.shouldProbeHostHeartbeat(
                tickCount = 5,
                secondsSinceLastTraffic = 30L,
                secondsSinceLastProbe = 30L,
                consecutiveHostFails = 0,
                isScreenInteractive = false
            )
        )
        assertTrue(
            ClientProxyVpnService.shouldProbeHostHeartbeat(
                tickCount = 5,
                secondsSinceLastTraffic = 45L,
                secondsSinceLastProbe = ClientProxyVpnService.IDLE_SCREEN_OFF_HEARTBEAT_INTERVAL_SEC,
                consecutiveHostFails = 0,
                isScreenInteractive = false
            )
        )
    }

    @Test
    fun proxyGatewayService_demandDrivenRadioLocksAndTickerCadence() {
        assertTrue(
            ProxyGatewayService.shouldHoldRadioLocks(
                activeConnections = 2,
                millisSinceLastTraffic = 300_000L
            )
        )
        assertFalse(
            ProxyGatewayService.shouldHoldRadioLocks(
                activeConnections = 0,
                millisSinceLastTraffic = ProxyGatewayService.IDLE_LOCK_RELEASE_MS
            )
        )
        assertEquals(
            ProxyGatewayService.TICKER_IDLE_SCREEN_OFF_MS,
            ProxyGatewayService.computeTickerDelayMs(
                isIdle = true,
                millisSinceLastTraffic = 20_000L,
                isScreenInteractive = false
            )
        )
        assertEquals(
            ProxyGatewayService.TICKER_IDLE_INTERACTIVE_MS,
            ProxyGatewayService.computeTickerDelayMs(
                isIdle = true,
                millisSinceLastTraffic = 20_000L,
                isScreenInteractive = true
            )
        )
    }

    @Test
    fun tunPacketRelay_sweeperRelaxesWhenKeepAliveSessionsHaveNoUnackedSegments() {
        assertEquals(
            TunPacketRelay.SWEEPER_IDLE_INTERVAL_MS,
            TunPacketRelay.computeSweeperDelayMs(
                activeSessionCount = 12,
                hasUnackedSegments = false
            )
        )
        assertEquals(
            TunPacketRelay.SWEEPER_ACTIVE_INTERVAL_MS,
            TunPacketRelay.computeSweeperDelayMs(
                activeSessionCount = 12,
                hasUnackedSegments = true
            )
        )
    }

    @Test
    fun hostBeaconBroadcaster_scalesFromFastBurstToScreenAwareSteadyCadence() {
        assertEquals(
            HostBeaconBroadcaster.BEACON_BURST_INTERVAL_MS,
            HostBeaconBroadcaster.computePulseIntervalMs(pulseIndex = 0, isScreenInteractive = false)
        )
        assertEquals(
            HostBeaconBroadcaster.BEACON_BURST_INTERVAL_MS,
            HostBeaconBroadcaster.computePulseIntervalMs(pulseIndex = 5, isScreenInteractive = false)
        )
        assertEquals(
            HostBeaconBroadcaster.BEACON_STEADY_INTERACTIVE_MS,
            HostBeaconBroadcaster.computePulseIntervalMs(pulseIndex = 6, isScreenInteractive = true)
        )
        assertEquals(
            HostBeaconBroadcaster.BEACON_STEADY_SCREEN_OFF_MS,
            HostBeaconBroadcaster.computePulseIntervalMs(pulseIndex = 6, isScreenInteractive = false)
        )
    }

    @Test
    fun gatewayTelemetryStore_normalizesBandwidthAcrossElapsedScreenOffIntervals() {
        GatewayTelemetryStore.setStatus(GatewayStatus.RUNNING)
        val beforeUp = GatewayTelemetryStore.telemetry.value.totalBytesUp
        val beforeDown = GatewayTelemetryStore.telemetry.value.totalBytesDown

        GatewayTelemetryStore.recordBytes(
            clientIp = "192.168.49.10",
            upBytes = 120_000L,
            downBytes = 240_000L
        )
        GatewayTelemetryStore.publishSecondTick(
            allowIdleSkip = false,
            elapsedMsOverride = 12_000L
        )

        val snap = GatewayTelemetryStore.telemetry.value
        assertEquals(beforeUp + 120_000L, snap.totalBytesUp)
        assertEquals(beforeDown + 240_000L, snap.totalBytesDown)
        assertEquals(10_000L, snap.currentUpBps)
        assertEquals(20_000L, snap.currentDownBps)
        GatewayTelemetryStore.setStatus(GatewayStatus.STOPPED)
    }

    @Test
    fun upstreamSocketPoolManager_reaperSleepsWhenEmptyAndWakesOnRelease() = runBlocking {
        var fakeNow = 1_000L
        val pool = UpstreamSocketPoolManager(
            idleTtlMs = 2_000L,
            reaperIntervalMs = 50L,
            nowProvider = { fakeNow }
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        pool.startReaper(scope)

        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val client = Socket("127.0.0.1", server.localPort)
            val accepted = server.accept()
            val key = UpstreamPoolKey("example.org", 80, "test")
            assertTrue(pool.release(key, client, "127.0.0.1", bypassedNonVpn = false))
            assertEquals(1, pool.totalCount())

            fakeNow += 3_000L
            delay(180L)
            assertEquals(0, pool.totalCount())
            runCatching { accepted.close() }
        }
        pool.stopReaper()
        scope.cancel()
    }
}
