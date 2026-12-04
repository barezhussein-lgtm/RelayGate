package com.example

import com.example.model.AutoTuningGoal
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.network.AutoTuningEngine
import com.example.network.AutoTuningInputs
import com.example.network.DataPlaneEfficiencyState
import com.example.network.PowerModeCoordinator
import com.example.network.PowerPosture
import com.example.network.PowerPostureState
import com.example.ui.GatewayViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class Wave3AdaptiveStandbyUnitTest {

    @Before
    fun setUp() {
        PowerModeCoordinator.resetForTest(
            screenInteractive = true,
            gatewayRunning = false,
            clientConnected = false,
            activeStreams = 0
        )
    }

    @Test
    fun computePosture_mapsInteractiveTunnelEcoAndDeepEventWaitCorrectly() {
        assertEquals(
            PowerPosture.ACTIVE_BOOST,
            PowerModeCoordinator.computePosture(
                screenInteractive = true,
                gatewayRunning = false,
                clientConnected = false,
                activeStreams = 0
            )
        )
        assertEquals(
            PowerPosture.ACTIVE_BOOST,
            PowerModeCoordinator.computePosture(
                screenInteractive = true,
                gatewayRunning = true,
                clientConnected = true,
                activeStreams = 12
            )
        )
        assertEquals(
            PowerPosture.TUNNEL_ECO_IDLE,
            PowerModeCoordinator.computePosture(
                screenInteractive = false,
                gatewayRunning = true,
                clientConnected = false,
                activeStreams = 0
            )
        )
        assertEquals(
            PowerPosture.TUNNEL_ECO_IDLE,
            PowerModeCoordinator.computePosture(
                screenInteractive = false,
                gatewayRunning = false,
                clientConnected = true,
                activeStreams = 0
            )
        )
        assertEquals(
            PowerPosture.TUNNEL_ECO_IDLE,
            PowerModeCoordinator.computePosture(
                screenInteractive = false,
                gatewayRunning = false,
                clientConnected = false,
                activeStreams = 1
            )
        )
        assertEquals(
            PowerPosture.DEEP_EVENT_WAIT,
            PowerModeCoordinator.computePosture(
                screenInteractive = false,
                gatewayRunning = false,
                clientConnected = false,
                activeStreams = 0
            )
        )
    }

    @Test
    fun reportWorkload_andScreenTransitions_trackDeepWaitAndWakeups() {
        PowerModeCoordinator.onScreenInteractiveChanged(false, reason = "screen_off")
        val afterScreenOff = PowerModeCoordinator.state.value
        assertFalse(afterScreenOff.screenInteractive)
        assertEquals(PowerPosture.DEEP_EVENT_WAIT, afterScreenOff.posture)
        assertEquals(1L, afterScreenOff.deepWaitEnteredCount)
        assertTrue(PowerModeCoordinator.isDeepEventWait())

        PowerModeCoordinator.reportWorkload(gatewayRunning = true, activeStreams = 2)
        val afterGatewayUp = PowerModeCoordinator.state.value
        assertEquals(PowerPosture.TUNNEL_ECO_IDLE, afterGatewayUp.posture)
        assertEquals(1L, afterGatewayUp.eventWakeupCount)
        assertEquals("workload_active", afterGatewayUp.lastWakeReason)
        assertFalse(PowerModeCoordinator.isDeepEventWait())

        PowerModeCoordinator.reportWorkload(gatewayRunning = false, activeStreams = 0)
        assertEquals(PowerPosture.DEEP_EVENT_WAIT, PowerModeCoordinator.state.value.posture)
        assertEquals(2L, PowerModeCoordinator.state.value.deepWaitEnteredCount)

        PowerModeCoordinator.onScreenInteractiveChanged(true, reason = "user_present")
        val afterUnlock = PowerModeCoordinator.state.value
        assertTrue(afterUnlock.screenInteractive)
        assertEquals(PowerPosture.ACTIVE_BOOST, afterUnlock.posture)
        assertEquals(2L, afterUnlock.eventWakeupCount)
        assertEquals("user_present", afterUnlock.lastWakeReason)
    }

    @Test
    fun awaitAnyWakeup_unblocksImmediatelyOnScreenOnOrOsEventWakeup() = runBlocking {
        PowerModeCoordinator.onScreenInteractiveChanged(false, reason = "screen_off")

        val wakeFromNetwork = async {
            withTimeout(2_000L) {
                PowerModeCoordinator.awaitAnyWakeup()
            }
        }
        delay(20L)
        PowerModeCoordinator.notifyEventWakeup("wifi_connected")
        assertEquals("wifi_connected", wakeFromNetwork.await())

        val wakeFromScreen = async {
            withTimeout(2_000L) {
                PowerModeCoordinator.awaitAnyWakeup()
            }
        }
        delay(20L)
        PowerModeCoordinator.onScreenInteractiveChanged(true, reason = "screen_on")
        assertEquals("screen_on", wakeFromScreen.await())
    }

    @Test
    fun awaitWakeupOrTimeout_returnsNullWhenSilentAndReasonWhenSignaled() = runBlocking {
        PowerModeCoordinator.onScreenInteractiveChanged(false, reason = "screen_off")
        val timedOut = PowerModeCoordinator.awaitWakeupOrTimeout(35L)
        assertNull(timedOut)

        val deferredWake = async {
            PowerModeCoordinator.awaitWakeupOrTimeout(2_000L)
        }
        delay(20L)
        PowerModeCoordinator.notifyEventWakeup("scan_results")
        assertEquals("scan_results", deferredWake.await())
    }

    @Test
    fun autoTuning_shouldRunDohBenchmark_skipsWhenScreenOffIdleAndRunsWhenActive() {
        val enabledConfig = GatewayConfig(
            autoTuningEnabled = true,
            autoTuneDohProvider = true,
            autoTuningGoal = AutoTuningGoal.BALANCED
        )
        val idleScreenOffInputs = AutoTuningInputs(
            config = enabledConfig,
            gatewayRunning = true,
            activeClientCount = 0,
            currentTotalBps = 0L,
            isScreenInteractive = false,
            nowMs = 500_000L
        )
        assertFalse(
            AutoTuningEngine.shouldRunDohBenchmark(
                inputs = idleScreenOffInputs,
                lastDohBenchMs = 0L
            )
        )

        val activeTrafficScreenOffInputs = idleScreenOffInputs.copy(
            activeClientCount = 1,
            currentTotalBps = 128_000L
        )
        assertTrue(
            AutoTuningEngine.shouldRunDohBenchmark(
                inputs = activeTrafficScreenOffInputs,
                lastDohBenchMs = 0L
            )
        )

        val interactiveInputs = idleScreenOffInputs.copy(
            isScreenInteractive = true
        )
        assertTrue(
            AutoTuningEngine.shouldRunDohBenchmark(
                inputs = interactiveInputs,
                lastDohBenchMs = 0L
            )
        )
        assertFalse(
            AutoTuningEngine.shouldRunDohBenchmark(
                inputs = interactiveInputs,
                lastDohBenchMs = 450_000L,
                nowMs = 500_000L
            )
        )
    }

    @Test
    fun wave3ImmutableStateModels_exposeIsolatedTelemetryAndEfficiencyFields() {
        val posture = PowerPostureState(
            posture = PowerPosture.TUNNEL_ECO_IDLE,
            screenInteractive = false,
            gatewayRunning = true,
            clientConnected = false,
            activeStreams = 4,
            deepWaitEnteredCount = 2L,
            eventWakeupCount = 5L,
            lastWakeReason = "traffic_pulse"
        )
        val efficiency = DataPlaneEfficiencyState(
            nioActiveSessions = 4,
            nioTotalSessions = 42L,
            directPoolAvailable = 16,
            directPoolInUse = 4,
            directPoolHitRatePercent = 91,
            httpPoolActive = 3,
            httpPoolHitRatePercent = 84
        )
        val liveMetrics = GatewayViewModel.GatewayLiveMetrics(
            status = GatewayStatus.RUNNING,
            uptimeSeconds = 120L,
            activeConnections = 4,
            clientCount = 2,
            currentDownBps = 1_500_000L,
            currentUpBps = 350_000L
        )

        assertEquals(PowerPosture.TUNNEL_ECO_IDLE, posture.posture)
        assertEquals(91, efficiency.directPoolHitRatePercent)
        assertEquals(4, efficiency.nioActiveSessions)
        assertEquals(GatewayStatus.RUNNING, liveMetrics.status)
        assertEquals(1_500_000L, liveMetrics.currentDownBps)
    }
}
