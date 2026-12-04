package com.example

import com.example.model.AutoTuneDomain
import com.example.model.AutoTuningBaselineSnapshot
import com.example.model.AutoTuningGoal
import com.example.model.DohProvider
import com.example.model.GatewayConfig
import com.example.model.MemoryHealthTier
import com.example.model.ProxyHealthStatus
import com.example.model.ThemeMode
import com.example.model.ThroughputProfile
import com.example.network.AutoTuningEngine
import com.example.network.AutoTuningInputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTuningEngineUnitTest {

    @Test
    fun gatewayConfigDefaultsKeepAutoTuningOffAndAllFourPermissionsReady() {
        val defaults = GatewayConfig()
        assertFalse(defaults.autoTuningEnabled)
        assertEquals(AutoTuningGoal.MAX_SPEED_LATENCY, defaults.autoTuningGoal)
        assertTrue(defaults.autoTuneProxyQos)
        assertTrue(defaults.autoTuneClientVpn)
        assertTrue(defaults.autoTuneDohProvider)
        assertTrue(defaults.autoTuneSafetyDiscovery)
        assertEquals(4, defaults.activeAutoTunePermissionsCount)
        assertNull(defaults.autoTuningBaselineRaw)
    }

    @Test
    fun snapshotSerializationAndRestoreRoundTripPreservesManualSettingsAndUnrelatedFields() {
        val original = GatewayConfig(
            httpPort = 8899,
            socksPort = 9988,
            themeMode = ThemeMode.LIGHT,
            qosEnabled = false,
            throughputProfile = ThroughputProfile.BALANCED_RAM,
            backpressureBudgetMb = 3,
            dohProvider = DohProvider.QUAD9,
            customDohUrl = "https://dns.example.org/dns-query",
            activeCustomDohProviderId = "custom_1",
            proxyDnsViaDoh = false,
            dnsEnabled = false,
            bindOutboundToVpn = false,
            requireVpnKillSwitch = true,
            zeroConfigEnabled = false,
            localProxyHealthMonitorEnabled = false,
            clientMtu = 1380,
            clientBypassLan = false,
            clientAutoReconnect = false,
            clientQuicFastFailover = false,
            clientMeteredDataSaver = true
        )

        val serialized = AutoTuningBaselineSnapshot.fromConfig(original).serialize()
        val parsed = AutoTuningBaselineSnapshot.deserialize(serialized)
        assertNotNull(parsed)

        // Simulate aggressive Auto Tuning mutations
        val mutatedByAutoTune = original.copy(
            qosEnabled = true,
            throughputProfile = ThroughputProfile.MAX_THROUGHPUT,
            backpressureBudgetMb = 10,
            dohProvider = DohProvider.CLOUDFLARE,
            activeCustomDohProviderId = null,
            bindOutboundToVpn = true,
            requireVpnKillSwitch = false,
            localProxyHealthMonitorEnabled = true,
            clientMtu = 1420,
            clientBypassLan = true,
            clientAutoReconnect = true,
            clientQuicFastFailover = true,
            clientMeteredDataSaver = false,
            autoTuningEnabled = true
        )

        val restored = parsed!!.restoreOnto(mutatedByAutoTune).copy(
            autoTuningEnabled = false,
            autoTuningBaselineRaw = null
        )

        assertEquals(original.qosEnabled, restored.qosEnabled)
        assertEquals(original.throughputProfile, restored.throughputProfile)
        assertEquals(original.backpressureBudgetMb, restored.backpressureBudgetMb)
        assertEquals(original.dohProvider, restored.dohProvider)
        assertEquals(original.customDohUrl, restored.customDohUrl)
        assertEquals(original.activeCustomDohProviderId, restored.activeCustomDohProviderId)
        assertEquals(original.bindOutboundToVpn, restored.bindOutboundToVpn)
        assertEquals(original.requireVpnKillSwitch, restored.requireVpnKillSwitch)
        assertEquals(original.localProxyHealthMonitorEnabled, restored.localProxyHealthMonitorEnabled)
        assertEquals(original.clientMtu, restored.clientMtu)
        assertEquals(original.clientBypassLan, restored.clientBypassLan)
        assertEquals(original.clientAutoReconnect, restored.clientAutoReconnect)
        assertEquals(original.clientQuicFastFailover, restored.clientQuicFastFailover)
        assertEquals(original.clientMeteredDataSaver, restored.clientMeteredDataSaver)
        // Unrelated fields preserved
        assertEquals(8899, restored.httpPort)
        assertEquals(9988, restored.socksPort)
        assertEquals(ThemeMode.LIGHT, restored.themeMode)
    }

    @Test
    fun disabledAutoTuningNeverMutatesConfig() {
        val cfg = GatewayConfig(autoTuningEnabled = false)
        val result = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = cfg,
                activeClientCount = 4,
                dohLatenciesMs = mapOf(DohProvider.CLOUDFLARE to 12L, DohProvider.GOOGLE to 90L),
                forceImmediate = true
            )
        )
        assertFalse(result.changed)
        assertEquals(cfg, result.nextConfig)
        assertTrue(result.decisions.isEmpty())
    }

    @Test
    fun maxSpeedLatencyOptimizesBuffersQosDohMtuAndFailOpenSafety() {
        val manual = GatewayConfig(
            autoTuningEnabled = true,
            autoTuningGoal = AutoTuningGoal.MAX_SPEED_LATENCY,
            throughputProfile = ThroughputProfile.BALANCED_RAM,
            backpressureBudgetMb = 2,
            qosEnabled = false,
            dohProvider = DohProvider.QUAD9,
            clientMtu = 1380,
            clientBypassLan = false,
            clientAutoReconnect = false,
            clientQuicFastFailover = false,
            clientMeteredDataSaver = true,
            bindOutboundToVpn = false,
            requireVpnKillSwitch = true,
            localProxyHealthMonitorEnabled = false
        )
        val baseline = AutoTuningBaselineSnapshot.fromConfig(manual)

        val result = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = manual,
                baseline = baseline,
                gatewayRunning = true,
                activeClientCount = 3,
                currentTotalBps = 8_000_000L,
                memoryTier = MemoryHealthTier.OPTIMAL,
                vpnActive = false,
                hasUpstreamVpnProxy = false,
                dohLatenciesMs = mapOf(
                    DohProvider.QUAD9 to 82L,
                    DohProvider.CLOUDFLARE to 18L,
                    DohProvider.GOOGLE to 24L
                ),
                nowMs = 500_000L,
                forceImmediate = true
            )
        )

        assertTrue(result.changed)
        assertTrue(result.dohSwitched)
        assertEquals(ThroughputProfile.MAX_THROUGHPUT, result.nextConfig.throughputProfile)
        assertEquals(10, result.nextConfig.backpressureBudgetMb)
        assertTrue(result.nextConfig.qosEnabled)
        assertEquals(DohProvider.CLOUDFLARE, result.nextConfig.dohProvider)
        assertEquals(1420, result.nextConfig.clientMtu)
        assertTrue(result.nextConfig.clientQuicFastFailover)
        assertTrue(result.nextConfig.clientAutoReconnect)
        assertTrue(result.nextConfig.clientBypassLan)
        assertFalse(result.nextConfig.clientMeteredDataSaver)
        assertTrue(result.nextConfig.bindOutboundToVpn)
        assertFalse(result.nextConfig.requireVpnKillSwitch)
        assertTrue(result.nextConfig.localProxyHealthMonitorEnabled)
        assertEquals(4, result.decisions.size)
        assertTrue(result.activeDiffSummary.isNotEmpty())
    }

    @Test
    fun permissionScopesStrictlyPreventUnauthorizedModifications() {
        val restricted = GatewayConfig(
            autoTuningEnabled = true,
            autoTuningGoal = AutoTuningGoal.MAX_SPEED_LATENCY,
            autoTuneProxyQos = false,
            autoTuneClientVpn = false,
            autoTuneDohProvider = false,
            autoTuneSafetyDiscovery = false,
            throughputProfile = ThroughputProfile.BALANCED_RAM,
            backpressureBudgetMb = 2,
            dohProvider = DohProvider.QUAD9,
            clientMtu = 1280,
            requireVpnKillSwitch = true
        )

        val noPermsResult = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = restricted,
                gatewayRunning = true,
                activeClientCount = 5,
                dohLatenciesMs = mapOf(DohProvider.QUAD9 to 120L, DohProvider.CLOUDFLARE to 10L),
                forceImmediate = true
            )
        )
        assertFalse(noPermsResult.changed)
        assertEquals(restricted, noPermsResult.nextConfig)

        // Grant only DoH permission
        val dohOnly = restricted.copy(autoTuneDohProvider = true)
        val dohOnlyResult = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = dohOnly,
                gatewayRunning = true,
                activeClientCount = 5,
                dohLatenciesMs = mapOf(DohProvider.QUAD9 to 120L, DohProvider.CLOUDFLARE to 10L),
                forceImmediate = true
            )
        )
        assertTrue(dohOnlyResult.changed)
        assertEquals(DohProvider.CLOUDFLARE, dohOnlyResult.nextConfig.dohProvider)
        // Other 3 domains untouched
        assertEquals(ThroughputProfile.BALANCED_RAM, dohOnlyResult.nextConfig.throughputProfile)
        assertEquals(2, dohOnlyResult.nextConfig.backpressureBudgetMb)
        assertEquals(1280, dohOnlyResult.nextConfig.clientMtu)
        assertTrue(dohOnlyResult.nextConfig.requireVpnKillSwitch)
        assertEquals(listOf(AutoTuneDomain.DOH_DNS), dohOnlyResult.decisions.map { it.domain })
    }

    @Test
    fun emergencyMemoryPressureOverridesRoutineCooldownToPreventOom() {
        val aggressive = GatewayConfig(
            autoTuningEnabled = true,
            autoTuningGoal = AutoTuningGoal.MAX_SPEED_LATENCY,
            throughputProfile = ThroughputProfile.MAX_THROUGHPUT,
            backpressureBudgetMb = 10,
            qosEnabled = false
        )

        val now = 100_000L
        val result = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = aggressive,
                memoryTier = MemoryHealthTier.PRESSURE,
                nowMs = now,
                lastMutationMs = now - 3_000L, // Within 20s routine cooldown
                forceImmediate = false
            )
        )

        assertTrue(result.changed)
        assertEquals(ThroughputProfile.BALANCED_RAM, result.nextConfig.throughputProfile)
        assertEquals(2, result.nextConfig.backpressureBudgetMb)
        assertEquals(AutoTuneDomain.PROXY_QOS, result.decisions.first().domain)
    }

    @Test
    fun dohSwitchRequiresMinimumMarginAndRespectsSwitchCooldown() {
        val cfg = GatewayConfig(
            autoTuningEnabled = true,
            autoTuneProxyQos = false,
            autoTuneClientVpn = false,
            autoTuneSafetyDiscovery = false,
            dohProvider = DohProvider.GOOGLE
        )

        // Margin is only 10ms (< 15ms threshold) -> should NOT switch
        val smallMargin = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = cfg,
                dohLatenciesMs = mapOf(DohProvider.GOOGLE to 25L, DohProvider.CLOUDFLARE to 15L),
                nowMs = 300_000L,
                forceImmediate = false
            )
        )
        assertFalse(smallMargin.dohSwitched)
        assertEquals(DohProvider.GOOGLE, smallMargin.nextConfig.dohProvider)

        // Margin is 20ms (>= 15ms), but switched 30s ago (< 120s cooldown) -> holds steady
        val blockedByCooldown = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = cfg,
                dohLatenciesMs = mapOf(DohProvider.GOOGLE to 35L, DohProvider.CLOUDFLARE to 15L),
                nowMs = 300_000L,
                lastDohSwitchMs = 270_000L,
                forceImmediate = false
            )
        )
        assertFalse(blockedByCooldown.dohSwitched)
        assertEquals(DohProvider.GOOGLE, blockedByCooldown.nextConfig.dohProvider)
    }

    @Test
    fun mtuStepsDownUnderInstabilityAndHoldsDuringHysteresisWindow() {
        val cfg = GatewayConfig(
            autoTuningEnabled = true,
            autoTuningGoal = AutoTuningGoal.MAX_SPEED_LATENCY,
            autoTuneProxyQos = false,
            autoTuneDohProvider = false,
            autoTuneSafetyDiscovery = false,
            clientMtu = 1420
        )

        // High RTT -> immediate defensive clamp to 1280
        val stepDown = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = cfg,
                proxyHealthStatus = ProxyHealthStatus.HEALTHY,
                clientHostLatencyMs = 260L,
                nowMs = 100_000L,
                forceImmediate = false
            )
        )
        assertTrue(stepDown.mtuSteppedDown)
        assertEquals(1280, stepDown.nextConfig.clientMtu)

        // 20s later RTT recovers, but within 45s hysteresis window -> stays 1280
        val holdHysteresis = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = stepDown.nextConfig,
                clientHostLatencyMs = 15L,
                nowMs = 125_000L,
                lastMutationMs = 100_000L,
                lastMtuStepDownMs = 100_000L,
                forceImmediate = false
            )
        )
        assertEquals(1280, holdHysteresis.nextConfig.clientMtu)

        // After 50s -> safely steps back up to 1420
        val stepUpAfterCooldown = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = stepDown.nextConfig,
                clientHostLatencyMs = 15L,
                nowMs = 150_000L,
                lastMutationMs = 100_000L,
                lastMtuStepDownMs = 100_000L,
                forceImmediate = false
            )
        )
        assertEquals(1420, stepUpAfterCooldown.nextConfig.clientMtu)
    }

    @Test
    fun autoTuningSizesSocketPoolSelectsSecondFastestDohBackupAndAdaptsCadence() {
        val manual = GatewayConfig(
            autoTuningEnabled = true,
            autoTuningGoal = AutoTuningGoal.MAX_SPEED_LATENCY,
            dohProvider = DohProvider.QUAD9,
            dohBackupFailoverEnabled = false,
            dohBackupProvider = DohProvider.QUAD9,
            httpUpstreamPoolMaxTotal = 24,
            httpUpstreamPoolIdleTtlSec = 20
        )
        val baseline = AutoTuningBaselineSnapshot.fromConfig(manual)

        val activeEval = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = manual,
                baseline = baseline,
                gatewayRunning = true,
                activeClientCount = 4,
                currentTotalBps = 7_500_000L,
                memoryTier = MemoryHealthTier.OPTIMAL,
                dohLatenciesMs = mapOf(
                    DohProvider.CLOUDFLARE to 14L,
                    DohProvider.GOOGLE to 21L,
                    DohProvider.QUAD9 to 65L
                ),
                nowMs = 400_000L,
                forceImmediate = true
            )
        )

        assertTrue(activeEval.changed)
        assertEquals(40, activeEval.nextConfig.httpUpstreamPoolMaxTotal)
        assertEquals(25, activeEval.nextConfig.httpUpstreamPoolIdleTtlSec)
        assertEquals(DohProvider.CLOUDFLARE, activeEval.nextConfig.dohProvider)
        assertTrue(activeEval.nextConfig.dohBackupFailoverEnabled)
        assertEquals(DohProvider.GOOGLE, activeEval.nextConfig.dohBackupProvider)
        assertEquals(AutoTuningEngine.LOOP_INTERVAL_MS, activeEval.nextCheckDelayMs)

        // Baseline round-trip restores original pool cap & DoH backup config
        val serialized = baseline.serialize()
        val parsed = AutoTuningBaselineSnapshot.deserialize(serialized)!!
        val restored = parsed.restoreOnto(activeEval.nextConfig)
        assertEquals(24, restored.httpUpstreamPoolMaxTotal)
        assertEquals(20, restored.httpUpstreamPoolIdleTtlSec)
        assertFalse(restored.dohBackupFailoverEnabled)
        assertEquals(DohProvider.QUAD9, restored.dohBackupProvider)

        // Memory pressure shrinks pool to 8 sockets / 10s TTL and triggers fast 15s cadence
        val pressureEval = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = activeEval.nextConfig,
                baseline = baseline,
                gatewayRunning = true,
                memoryTier = MemoryHealthTier.PRESSURE,
                nowMs = 405_000L,
                lastMutationMs = 400_000L
            )
        )
        assertTrue(pressureEval.changed)
        assertEquals(8, pressureEval.nextConfig.httpUpstreamPoolMaxTotal)
        assertEquals(10, pressureEval.nextConfig.httpUpstreamPoolIdleTtlSec)
        assertEquals(AutoTuningEngine.FAST_LOOP_INTERVAL_MS, pressureEval.nextCheckDelayMs)
    }

    @Test
    fun ewmaDampensSingleRttSpikeAndIdlePausesLoopbackProbeAndSlowsCadence() {
        val cfg = GatewayConfig(
            autoTuningEnabled = true,
            autoTuningGoal = AutoTuningGoal.MAX_SPEED_LATENCY,
            autoTuneProxyQos = false,
            autoTuneDohProvider = false,
            clientMtu = 1420,
            localProxyHealthMonitorEnabled = true
        )
        val baseline = AutoTuningBaselineSnapshot.fromConfig(cfg.copy(localProxyHealthMonitorEnabled = false))

        // Single spike above 220ms with smoothedClientLatencyMs provided and consecutiveHighRttCount == 1 -> moderate 1380 clamp, no harsh 1280 clamp
        val singleSpike = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = cfg,
                baseline = baseline,
                gatewayRunning = false,
                clientTunnelConnected = true,
                clientHostLatencyMs = 260L,
                smoothedClientLatencyMs = 230L,
                consecutiveHighRttCount = 1,
                nowMs = 200_000L,
                forceImmediate = true
            )
        )
        assertTrue(singleSpike.mtuSteppedDown)
        assertEquals(1380, singleSpike.nextConfig.clientMtu) // moderate jitter clamp, not harsh 1280

        // Idle when both gateway & tunnel stopped -> pauses probe & switches to 60s idle cadence
        val idleEval = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = cfg,
                baseline = baseline,
                gatewayRunning = false,
                clientTunnelConnected = false,
                nowMs = 250_000L,
                forceImmediate = true
            )
        )
        assertFalse(idleEval.nextConfig.localProxyHealthMonitorEnabled)
        assertEquals(AutoTuningEngine.IDLE_LOOP_INTERVAL_MS, idleEval.nextCheckDelayMs)
    }

    @Test
    fun poolEvictionChurnScalesSocketPoolAndTightensStaleTtl() {
        val cfg = GatewayConfig(
            autoTuningEnabled = true,
            autoTuningGoal = AutoTuningGoal.MAX_SPEED_LATENCY,
            autoTuneDohProvider = false,
            autoTuneClientVpn = false,
            autoTuneSafetyDiscovery = false,
            httpUpstreamPoolMaxTotal = 24,
            httpUpstreamPoolIdleTtlSec = 25
        )
        // High evictions + very low hit rate on healthy heap -> expands cap to 40 and tightens TTL to 15s
        val result = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = cfg,
                gatewayRunning = true,
                activeClientCount = 1,
                currentTotalBps = 2_000_000L,
                memoryTier = MemoryHealthTier.OPTIMAL,
                httpPoolActiveCount = 21,
                httpPoolHitRatePercent = 12,
                httpPoolEvictions = 14L,
                nowMs = 500_000L,
                forceImmediate = true
            )
        )
        assertTrue(result.changed)
        assertEquals(40, result.nextConfig.httpUpstreamPoolMaxTotal)
        assertEquals(15, result.nextConfig.httpUpstreamPoolIdleTtlSec)
        assertEquals(AutoTuneDomain.PROXY_QOS, result.decisions.first().domain)
    }

    @Test
    fun screenOffIdleRelaxesCadenceSkipsDohBenchmarksAndClientRolePausesHostProbe() {
        val clientCfg = GatewayConfig(
            appRole = com.example.model.AppRole.CLIENT,
            autoTuningEnabled = true,
            autoTuneProxyQos = false,
            autoTuneClientVpn = false,
            autoTuneDohProvider = true,
            localProxyHealthMonitorEnabled = true
        )
        val screenOffIdleInputs = AutoTuningInputs(
            config = clientCfg,
            gatewayRunning = false,
            clientTunnelConnected = true,
            activeClientCount = 0,
            currentTotalBps = 0L,
            isScreenInteractive = false,
            nowMs = 600_000L,
            forceImmediate = false
        )

        // Screen off + zero traffic -> pauses Host loopback health probe and skips background DoH benchmark
        val eval = AutoTuningEngine.evaluate(screenOffIdleInputs)
        assertFalse(eval.nextConfig.localProxyHealthMonitorEnabled)
        assertEquals(AutoTuningEngine.IDLE_SCREEN_OFF_INTERVAL_MS, eval.nextCheckDelayMs)
        assertFalse(AutoTuningEngine.shouldRunDohBenchmark(screenOffIdleInputs, lastDohBenchMs = 0L))

        // Stopped gateway + stopped client tunnel -> skips periodic DoH benchmark unless forced
        val stoppedInputs = screenOffIdleInputs.copy(
            clientTunnelConnected = false,
            isScreenInteractive = true
        )
        assertFalse(AutoTuningEngine.shouldRunDohBenchmark(stoppedInputs, lastDohBenchMs = 0L))
        assertTrue(
            AutoTuningEngine.shouldRunDohBenchmark(
                stoppedInputs.copy(forceImmediate = true),
                lastDohBenchMs = 0L
            )
        )
    }
}
