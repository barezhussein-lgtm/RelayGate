package com.example.network

import com.example.model.AutoTuneDecisionEntry
import com.example.model.AutoTuneDomain
import com.example.model.AutoTuningBaselineSnapshot
import com.example.model.AutoTuningGoal
import com.example.model.DohProvider
import com.example.model.GatewayConfig
import com.example.model.MemoryHealthTier
import com.example.model.ProxyHealthStatus
import com.example.model.ThroughputProfile
import java.util.concurrent.atomic.AtomicLong

data class AutoTuningInputs(
    val config: GatewayConfig,
    val baseline: AutoTuningBaselineSnapshot? = null,
    val gatewayRunning: Boolean = false,
    val activeClientCount: Int = 0,
    val currentTotalBps: Long = 0L,
    val proxyHealthStatus: ProxyHealthStatus = ProxyHealthStatus.STANDBY,
    val proxyLatencyMs: Long? = null,
    val consecutiveProxyFailures: Int = 0,
    val memoryTier: MemoryHealthTier = MemoryHealthTier.OPTIMAL,
    val vpnActive: Boolean = false,
    val hasUpstreamVpnProxy: Boolean = false,
    val clientTunnelConnected: Boolean = false,
    val clientHostLatencyMs: Long? = null,
    val smoothedClientLatencyMs: Long? = null,
    val consecutiveHighRttCount: Int = 0,
    val clientReconnectAttempts: Int = 0,
    val dohLatenciesMs: Map<DohProvider, Long> = emptyMap(),
    val customDohHealthy: Boolean = true,
    val httpPoolActiveCount: Int = 0,
    val httpPoolHitRatePercent: Int = 0,
    val httpPoolEvictions: Long = 0L,
    val isScreenInteractive: Boolean = true,
    val nowMs: Long = System.currentTimeMillis(),
    val lastMutationMs: Long = 0L,
    val lastDohSwitchMs: Long = 0L,
    val lastMtuStepDownMs: Long = 0L,
    val forceImmediate: Boolean = false
)

data class AutoTuneEvaluationResult(
    val nextConfig: GatewayConfig,
    val changed: Boolean,
    val dohSwitched: Boolean,
    val mtuSteppedDown: Boolean,
    val clientVpnSettingsChanged: Boolean,
    val decisions: List<AutoTuneDecisionEntry>,
    val activeDiffSummary: List<String>,
    val statusSummary: String,
    val nextCheckDelayMs: Long = AutoTuningEngine.LOOP_INTERVAL_MS
)

/**
 * Pure, closed-loop best-effort Auto Tuning engine for RelayGate.
 *
 * Respects all four internal authority scopes (`autoTuneProxyQos`, `autoTuneClientVpn`,
 * `autoTuneDohProvider`, `autoTuneSafetyDiscovery`), applies EWMA + consecutive-sample
 * hysteresis against transient network spikes, dynamically sizes the bounded HTTP/1.1
 * upstream socket pool, pins the 2nd-fastest healthy DoH resolver as automatic backup,
 * and adapts its polling cadence to active vs. idle gateway load.
 */
object AutoTuningEngine {

    const val FAST_LOOP_INTERVAL_MS = 15_000L
    const val LOOP_INTERVAL_MS = 25_000L
    const val IDLE_LOOP_INTERVAL_MS = 60_000L
    const val IDLE_SCREEN_OFF_INTERVAL_MS = 120_000L
    const val MIN_MUTATION_COOLDOWN_MS = 20_000L
    const val MIN_DOH_SWITCH_COOLDOWN_MS = 120_000L
    const val MIN_MTU_STEP_UP_COOLDOWN_MS = 45_000L
    const val DOH_ADVANTAGE_THRESHOLD_MS = 15L
    const val DOH_BENCHMARK_INTERVAL_MS = 180_000L

    fun shouldRunDohBenchmark(
        inputs: AutoTuningInputs,
        lastDohBenchMs: Long,
        nowMs: Long = inputs.nowMs
    ): Boolean {
        if (!inputs.config.autoTuningEnabled || !inputs.config.autoTuneDohProvider) return false
        if (inputs.forceImmediate) return true
        if (!inputs.gatewayRunning && !inputs.clientTunnelConnected) return false
        if (!inputs.isScreenInteractive && inputs.activeClientCount == 0 && inputs.currentTotalBps == 0L) {
            return false
        }
        return lastDohBenchMs == 0L || (nowMs - lastDohBenchMs) >= DOH_BENCHMARK_INTERVAL_MS
    }

    private val decisionIdGen = AtomicLong(0L)

    fun evaluate(inputs: AutoTuningInputs): AutoTuneEvaluationResult {
        val cfg = inputs.config
        if (!cfg.autoTuningEnabled) {
            return AutoTuneEvaluationResult(
                nextConfig = cfg,
                changed = false,
                dohSwitched = false,
                mtuSteppedDown = false,
                clientVpnSettingsChanged = false,
                decisions = emptyList(),
                activeDiffSummary = emptyList(),
                statusSummary = "Off (Manual settings active)",
                nextCheckDelayMs = IDLE_LOOP_INTERVAL_MS
            )
        }

        val emergencyMemoryDowngrade = cfg.autoTuneProxyQos &&
            inputs.memoryTier == MemoryHealthTier.PRESSURE &&
            (cfg.throughputProfile == ThroughputProfile.MAX_THROUGHPUT ||
                cfg.backpressureBudgetMb > 2 ||
                cfg.httpUpstreamPoolMaxTotal > 8)

        val withinRoutineCooldown = !inputs.forceImmediate &&
            !emergencyMemoryDowngrade &&
            inputs.lastMutationMs > 0L &&
            (inputs.nowMs - inputs.lastMutationMs) < MIN_MUTATION_COOLDOWN_MS

        val recommendedDelay = computeRecommendedDelayMs(inputs)

        if (withinRoutineCooldown) {
            val diffs = computeActiveDiffs(inputs.baseline, cfg)
            return AutoTuneEvaluationResult(
                nextConfig = cfg,
                changed = false,
                dohSwitched = false,
                mtuSteppedDown = false,
                clientVpnSettingsChanged = false,
                decisions = emptyList(),
                activeDiffSummary = diffs,
                statusSummary = buildStatusSummary(cfg, diffs, inputs),
                nextCheckDelayMs = recommendedDelay
            )
        }

        var next = cfg
        val decisions = mutableListOf<AutoTuneDecisionEntry>()
        var dohSwitched = false
        var mtuSteppedDown = false

        // 1. Host Proxy QoS, Buffer Profiles & Bounded HTTP Upstream Socket Pool Sizing
        if (cfg.autoTuneProxyQos) {
            val degradedHealth = inputs.proxyHealthStatus == ProxyHealthStatus.DEGRADED ||
                inputs.consecutiveProxyFailures >= 2

            val targetProfile = when {
                inputs.memoryTier == MemoryHealthTier.PRESSURE -> ThroughputProfile.BALANCED_RAM
                cfg.autoTuningGoal == AutoTuningGoal.STABILITY_FIRST -> ThroughputProfile.BALANCED_RAM
                inputs.memoryTier == MemoryHealthTier.MODERATE &&
                    cfg.autoTuningGoal != AutoTuningGoal.MAX_SPEED_LATENCY -> ThroughputProfile.BALANCED_RAM
                else -> ThroughputProfile.MAX_THROUGHPUT
            }

            val targetBudgetMb = when {
                inputs.memoryTier == MemoryHealthTier.PRESSURE -> 2
                inputs.consecutiveProxyFailures >= 2 -> 3
                degradedHealth && cfg.autoTuningGoal != AutoTuningGoal.MAX_SPEED_LATENCY -> 4
                inputs.memoryTier == MemoryHealthTier.MODERATE -> when (cfg.autoTuningGoal) {
                    AutoTuningGoal.MAX_SPEED_LATENCY -> 6
                    AutoTuningGoal.BALANCED -> 4
                    AutoTuningGoal.STABILITY_FIRST -> 4
                }
                else -> when (cfg.autoTuningGoal) {
                    AutoTuningGoal.MAX_SPEED_LATENCY ->
                        if (inputs.activeClientCount >= 2 || inputs.currentTotalBps >= 5_000_000L) 10 else 8
                    AutoTuningGoal.BALANCED -> 6
                    AutoTuningGoal.STABILITY_FIRST -> 4
                }
            }

            val poolCapacityChurn = inputs.httpPoolEvictions >= 8L ||
                (inputs.httpPoolActiveCount > 0 &&
                    inputs.httpPoolActiveCount >= (next.httpUpstreamPoolMaxTotal - 4).coerceAtLeast(12))
            val lowPoolReuseUnderChurn = inputs.memoryTier == MemoryHealthTier.OPTIMAL &&
                inputs.httpPoolEvictions >= 10L &&
                inputs.httpPoolHitRatePercent in 1..20

            val highConcurrency = inputs.activeClientCount >= 3 ||
                inputs.currentTotalBps >= 5_000_000L ||
                inputs.httpPoolActiveCount >= 20 ||
                (inputs.memoryTier == MemoryHealthTier.OPTIMAL && poolCapacityChurn)

            val targetPoolMaxTotal = when {
                inputs.memoryTier == MemoryHealthTier.PRESSURE -> 8
                inputs.consecutiveProxyFailures >= 2 -> 12
                inputs.memoryTier == MemoryHealthTier.MODERATE -> when (cfg.autoTuningGoal) {
                    AutoTuningGoal.MAX_SPEED_LATENCY -> 20
                    AutoTuningGoal.BALANCED -> 16
                    AutoTuningGoal.STABILITY_FIRST -> 12
                }
                else -> when (cfg.autoTuningGoal) {
                    AutoTuningGoal.MAX_SPEED_LATENCY -> if (highConcurrency) 40 else 32
                    AutoTuningGoal.BALANCED -> if (highConcurrency) 28 else 24
                    AutoTuningGoal.STABILITY_FIRST -> 16
                }
            }

            val targetPoolIdleTtlSec = when {
                inputs.memoryTier == MemoryHealthTier.PRESSURE -> 10
                inputs.memoryTier == MemoryHealthTier.MODERATE -> 15
                lowPoolReuseUnderChurn && cfg.autoTuningGoal == AutoTuningGoal.MAX_SPEED_LATENCY -> 15
                lowPoolReuseUnderChurn && cfg.autoTuningGoal == AutoTuningGoal.BALANCED -> 12
                cfg.autoTuningGoal == AutoTuningGoal.MAX_SPEED_LATENCY -> 25
                cfg.autoTuningGoal == AutoTuningGoal.BALANCED -> 20
                else -> 15
            }

            val targetQosEnabled = inputs.activeClientCount >= 2

            if (next.throughputProfile != targetProfile ||
                next.backpressureBudgetMb != targetBudgetMb ||
                next.qosEnabled != targetQosEnabled ||
                next.httpUpstreamPoolMaxTotal != targetPoolMaxTotal ||
                next.httpUpstreamPoolIdleTtlSec != targetPoolIdleTtlSec
            ) {
                val changes = buildList {
                    if (next.throughputProfile != targetProfile) add(targetProfile.label)
                    if (next.backpressureBudgetMb != targetBudgetMb) add("Relay ${targetBudgetMb}MB")
                    if (next.httpUpstreamPoolMaxTotal != targetPoolMaxTotal ||
                        next.httpUpstreamPoolIdleTtlSec != targetPoolIdleTtlSec
                    ) {
                        add("Sockets ${targetPoolMaxTotal}/${targetPoolIdleTtlSec}s")
                    }
                    if (next.qosEnabled != targetQosEnabled) {
                        add(if (targetQosEnabled) "Fair QoS ON" else "Passthrough QoS OFF")
                    }
                }.joinToString(" • ")

                val reason = when {
                    inputs.memoryTier == MemoryHealthTier.PRESSURE ->
                        "JVM heap pressure detected — shed buffers & tightened HTTP socket pool"
                    inputs.consecutiveProxyFailures >= 2 ->
                        "Loopback proxy failures detected — tightened queue ceiling & pool cap"
                    lowPoolReuseUnderChurn ->
                        "High socket eviction churn (${inputs.httpPoolHitRatePercent}% reuse) — expanded pool & trimmed stale TTL"
                    poolCapacityChurn && inputs.memoryTier == MemoryHealthTier.OPTIMAL ->
                        "Socket pool near capacity (${inputs.httpPoolEvictions} evictions) — expanded upstream Keep-Alive pool"
                    inputs.activeClientCount >= 2 && targetQosEnabled ->
                        "${inputs.activeClientCount} concurrent clients — enabled Fair QoS & scaled socket pool"
                    cfg.autoTuningGoal == AutoTuningGoal.MAX_SPEED_LATENCY ->
                        "Peak throughput target on healthy heap with expanded HTTP Keep-Alive pool"
                    else ->
                        "${cfg.autoTuningGoal.label} optimization pass"
                }

                next = next.copy(
                    throughputProfile = targetProfile,
                    backpressureBudgetMb = targetBudgetMb,
                    qosEnabled = targetQosEnabled,
                    httpUpstreamPoolMaxTotal = targetPoolMaxTotal,
                    httpUpstreamPoolIdleTtlSec = targetPoolIdleTtlSec
                )
                decisions.add(
                    newDecision(
                        nowMs = inputs.nowMs,
                        domain = AutoTuneDomain.PROXY_QOS,
                        changeSummary = changes,
                        reason = reason
                    )
                )
            }
        }

        // 2. DoH Provider Latency Benchmarking, Best-Effort Primary & 2nd-Fastest Backup Selection
        if (cfg.autoTuneDohProvider && inputs.dohLatenciesMs.isNotEmpty()) {
            val canSwitchByCooldown = inputs.forceImmediate ||
                inputs.lastDohSwitchMs == 0L ||
                (inputs.nowMs - inputs.lastDohSwitchMs) >= MIN_DOH_SWITCH_COOLDOWN_MS ||
                (next.dohProvider != DohProvider.CUSTOM && !inputs.dohLatenciesMs.containsKey(next.dohProvider)) ||
                (next.dohProvider == DohProvider.CUSTOM && !inputs.customDohHealthy)

            if (canSwitchByCooldown) {
                val rankedBuiltIn = inputs.dohLatenciesMs.entries
                    .filter { it.key != DohProvider.CUSTOM && it.value > 0L }
                    .sortedBy { it.value }
                val fastest = rankedBuiltIn.firstOrNull()

                if (fastest != null) {
                    val shouldSwitchPrimary = when {
                        next.dohProvider == DohProvider.CUSTOM -> !inputs.customDohHealthy
                        next.dohProvider == fastest.key -> false
                        else -> {
                            val currentMs = inputs.dohLatenciesMs[next.dohProvider]
                            currentMs == null || (currentMs - fastest.value) >= DOH_ADVANTAGE_THRESHOLD_MS
                        }
                    }

                    val targetPrimary = if (shouldSwitchPrimary) fastest.key else next.dohProvider
                    val secondFastest = rankedBuiltIn.firstOrNull { it.key != targetPrimary }
                    val targetBackupEnabled = if (secondFastest != null) true else next.dohBackupFailoverEnabled
                    val targetBackupProvider = secondFastest?.key ?: next.dohBackupProvider
                    val backupUpdated = targetBackupEnabled != next.dohBackupFailoverEnabled ||
                        targetBackupProvider != next.dohBackupProvider

                    if (shouldSwitchPrimary || backupUpdated) {
                        val prevName = next.effectiveDohDisplayName()
                        val prevMs = inputs.dohLatenciesMs[next.dohProvider]
                        val changeLabel = buildList {
                            if (shouldSwitchPrimary) {
                                add("DoH -> ${fastest.key.displayName} (${fastest.value}ms)")
                            }
                            if (backupUpdated && secondFastest != null) {
                                add("Backup -> ${secondFastest.key.displayName} (${secondFastest.value}ms)")
                            }
                        }.joinToString(" • ")

                        val reason = when {
                            shouldSwitchPrimary && next.dohProvider == DohProvider.CUSTOM ->
                                "Custom DoH unreachable — failed over to ${fastest.key.displayName} (${fastest.value}ms)"
                            shouldSwitchPrimary && prevMs != null ->
                                "${fastest.key.displayName} (${fastest.value}ms) beat $prevName (${prevMs}ms)"
                            shouldSwitchPrimary ->
                                "$prevName unavailable — switched to ${fastest.key.displayName} (${fastest.value}ms)"
                            secondFastest != null ->
                                "Pinned ${secondFastest.key.displayName} (${secondFastest.value}ms) as automatic DoH failover backup"
                            else ->
                                "Updated DoH backup configuration"
                        }

                        next = next.copy(
                            dohProvider = targetPrimary,
                            activeCustomDohProviderId = if (shouldSwitchPrimary) null else next.activeCustomDohProviderId,
                            dohBackupFailoverEnabled = targetBackupEnabled,
                            dohBackupProvider = targetBackupProvider
                        )
                        if (shouldSwitchPrimary) {
                            dohSwitched = true
                        }
                        decisions.add(
                            newDecision(
                                nowMs = inputs.nowMs,
                                domain = AutoTuneDomain.DOH_DNS,
                                changeSummary = changeLabel,
                                reason = reason
                            )
                        )
                    }
                }
            }
        }

        // 3. Client VPN MTU, QUIC Failover & Auto-Reconnect (with EWMA spike dampening)
        if (cfg.autoTuneClientVpn) {
            val effectiveRttMs = inputs.smoothedClientLatencyMs ?: inputs.clientHostLatencyMs ?: inputs.proxyLatencyMs
            val sustainedHighRtt = if (inputs.smoothedClientLatencyMs != null) {
                effectiveRttMs != null && effectiveRttMs > 220L && inputs.consecutiveHighRttCount >= 2
            } else {
                effectiveRttMs != null && effectiveRttMs > 220L
            }
            val unstableLink = inputs.clientReconnectAttempts >= 2 ||
                inputs.consecutiveProxyFailures >= 2 ||
                sustainedHighRtt
            val moderateJitter = inputs.clientReconnectAttempts == 1 ||
                (effectiveRttMs != null && effectiveRttMs > 90L)

            val desiredMtu = when {
                unstableLink -> 1280
                moderateJitter || cfg.autoTuningGoal == AutoTuningGoal.STABILITY_FIRST -> 1380
                cfg.autoTuningGoal == AutoTuningGoal.BALANCED -> 1400
                else -> 1420
            }

            val nextMtu = if (desiredMtu > next.clientMtu &&
                !inputs.forceImmediate &&
                inputs.lastMtuStepDownMs > 0L &&
                (inputs.nowMs - inputs.lastMtuStepDownMs) < MIN_MTU_STEP_UP_COOLDOWN_MS
            ) {
                // Hold lower defensive MTU until link stays stable through hysteresis window
                next.clientMtu
            } else {
                desiredMtu
            }

            val targetBypassLan = true
            val targetAutoReconnect = true
            val targetQuicFailover = true
            val targetMeteredSaver = if (cfg.autoTuningGoal == AutoTuningGoal.MAX_SPEED_LATENCY) {
                false
            } else {
                next.clientMeteredDataSaver
            }

            if (next.clientMtu != nextMtu ||
                next.clientBypassLan != targetBypassLan ||
                next.clientAutoReconnect != targetAutoReconnect ||
                next.clientQuicFastFailover != targetQuicFailover ||
                next.clientMeteredDataSaver != targetMeteredSaver
            ) {
                if (nextMtu < next.clientMtu) {
                    mtuSteppedDown = true
                }
                val changes = buildList {
                    if (next.clientMtu != nextMtu) add("MTU ${next.clientMtu}->$nextMtu")
                    if (!next.clientQuicFastFailover) add("QUIC Failover ON")
                    if (!next.clientAutoReconnect) add("Auto-Reconnect ON")
                    if (!next.clientBypassLan) add("LAN Bypass ON")
                    if (next.clientMeteredDataSaver != targetMeteredSaver && !targetMeteredSaver) {
                        add("Unmetered Speed")
                    }
                }.joinToString(" • ")

                val reason = when {
                    unstableLink -> "Sustained high RTT/reconnects detected — clamped MTU to reduce fragmentation"
                    moderateJitter -> "Moderate latency (${effectiveRttMs ?: 0}ms) — tuned MTU for steady flow"
                    else -> "${cfg.autoTuningGoal.label} client tunnel profile"
                }

                next = next.copy(
                    clientMtu = nextMtu,
                    clientBypassLan = targetBypassLan,
                    clientAutoReconnect = targetAutoReconnect,
                    clientQuicFastFailover = targetQuicFailover,
                    clientMeteredDataSaver = targetMeteredSaver
                )
                decisions.add(
                    newDecision(
                        nowMs = inputs.nowMs,
                        domain = AutoTuneDomain.CLIENT_VPN,
                        changeSummary = changes,
                        reason = reason
                    )
                )
            }
        }

        // 4. Fail-Open Safety & Idle-Aware Health Discovery
        if (cfg.autoTuneSafetyDiscovery) {
            val targetBindVpn = true
            val targetKillSwitch = if (
                next.requireVpnKillSwitch &&
                !inputs.vpnActive &&
                !inputs.hasUpstreamVpnProxy &&
                cfg.autoTuningGoal != AutoTuningGoal.STABILITY_FIRST
            ) {
                false
            } else {
                next.requireVpnKillSwitch
            }
            val targetHealthMonitor = when {
                inputs.gatewayRunning && next.httpEnabled -> true
                next.appRole == com.example.model.AppRole.CLIENT && !inputs.gatewayRunning ->
                    inputs.baseline?.localProxyHealthMonitorEnabled ?: false
                !inputs.gatewayRunning && !inputs.clientTunnelConnected ->
                    inputs.baseline?.localProxyHealthMonitorEnabled ?: false
                else -> next.localProxyHealthMonitorEnabled
            }

            if (next.bindOutboundToVpn != targetBindVpn ||
                next.requireVpnKillSwitch != targetKillSwitch ||
                next.localProxyHealthMonitorEnabled != targetHealthMonitor
            ) {
                val changes = buildList {
                    if (!next.bindOutboundToVpn) add("VPN Socket Pinning ON")
                    if (next.requireVpnKillSwitch != targetKillSwitch) add("Best-Effort Fail-Open")
                    if (next.localProxyHealthMonitorEnabled != targetHealthMonitor) {
                        add(if (targetHealthMonitor) "Proxy Health Monitor ON" else "Health Probe Standby")
                    }
                }.joinToString(" • ")

                val reason = when {
                    !inputs.vpnActive && cfg.requireVpnKillSwitch && !targetKillSwitch ->
                        "No host VPN detected — switched to best-effort fail-open so hotspot stays live"
                    targetHealthMonitor && !cfg.localProxyHealthMonitorEnabled ->
                        "Enabled loopback RTT probe to guide real-time Auto Tuning"
                    !targetHealthMonitor && cfg.localProxyHealthMonitorEnabled ->
                        "Gateway and Client Tunnel are stopped — paused loopback probe to save battery"
                    else ->
                        "Ensured VPN outbound pinning & stability defaults"
                }

                next = next.copy(
                    bindOutboundToVpn = targetBindVpn,
                    requireVpnKillSwitch = targetKillSwitch,
                    localProxyHealthMonitorEnabled = targetHealthMonitor
                )
                decisions.add(
                    newDecision(
                        nowMs = inputs.nowMs,
                        domain = AutoTuneDomain.SAFETY_DISCOVERY,
                        changeSummary = changes,
                        reason = reason
                    )
                )
            }
        }

        val clientVpnChanged = cfg.clientDataSettings != next.clientDataSettings
        val changed = next != cfg
        val diffs = computeActiveDiffs(inputs.baseline, next)

        return AutoTuneEvaluationResult(
            nextConfig = next,
            changed = changed,
            dohSwitched = dohSwitched,
            mtuSteppedDown = mtuSteppedDown,
            clientVpnSettingsChanged = clientVpnChanged,
            decisions = decisions,
            activeDiffSummary = diffs,
            statusSummary = buildStatusSummary(next, diffs, inputs),
            nextCheckDelayMs = recommendedDelay
        )
    }

    fun computeRecommendedDelayMs(inputs: AutoTuningInputs): Long {
        if (!inputs.config.autoTuningEnabled) return IDLE_LOOP_INTERVAL_MS
        val rtt = inputs.smoothedClientLatencyMs ?: inputs.clientHostLatencyMs ?: inputs.proxyLatencyMs
        val needsFastReaction = inputs.memoryTier == MemoryHealthTier.PRESSURE ||
            inputs.proxyHealthStatus == ProxyHealthStatus.DEGRADED ||
            inputs.consecutiveProxyFailures >= 1 ||
            inputs.clientReconnectAttempts >= 1 ||
            (rtt != null && rtt > 180L)
        return when {
            needsFastReaction -> FAST_LOOP_INTERVAL_MS
            !inputs.isScreenInteractive && !inputs.gatewayRunning && !inputs.clientTunnelConnected ->
                IDLE_SCREEN_OFF_INTERVAL_MS
            !inputs.isScreenInteractive && inputs.activeClientCount == 0 && inputs.currentTotalBps == 0L ->
                IDLE_SCREEN_OFF_INTERVAL_MS
            inputs.gatewayRunning || inputs.clientTunnelConnected -> LOOP_INTERVAL_MS
            else -> IDLE_LOOP_INTERVAL_MS
        }
    }

    fun computeActiveDiffs(
        baseline: AutoTuningBaselineSnapshot?,
        current: GatewayConfig
    ): List<String> {
        if (baseline == null) return emptyList()
        return buildList {
            if (baseline.throughputProfile != current.throughputProfile) {
                add("Profile: ${current.throughputProfile.label}")
            }
            if (baseline.backpressureBudgetMb != current.backpressureBudgetMb) {
                add("Relay Pool: ${current.backpressureBudgetMb} MB")
            }
            if (baseline.httpUpstreamPoolMaxTotal != current.httpUpstreamPoolMaxTotal ||
                baseline.httpUpstreamPoolIdleTtlSec != current.httpUpstreamPoolIdleTtlSec
            ) {
                add("Socket Pool: ${current.httpUpstreamPoolMaxTotal} (${current.httpUpstreamPoolIdleTtlSec}s)")
            }
            if (baseline.qosEnabled != current.qosEnabled) {
                add("Fair QoS: ${if (current.qosEnabled) "ON" else "OFF"}")
            }
            if (baseline.dohProvider != current.dohProvider) {
                add("DoH: ${current.effectiveDohDisplayName()}")
            }
            if (baseline.dohBackupFailoverEnabled != current.dohBackupFailoverEnabled ||
                baseline.dohBackupProvider != current.dohBackupProvider
            ) {
                add("DoH Backup: ${current.dohBackupProvider.displayName}")
            }
            if (baseline.clientMtu != current.clientMtu) {
                add("Client MTU: ${current.clientMtu}")
            }
            if (baseline.clientQuicFastFailover != current.clientQuicFastFailover) {
                add("QUIC Failover: ${if (current.clientQuicFastFailover) "ON" else "OFF"}")
            }
            if (baseline.clientAutoReconnect != current.clientAutoReconnect) {
                add("Auto-Reconnect: ${if (current.clientAutoReconnect) "ON" else "OFF"}")
            }
            if (baseline.clientBypassLan != current.clientBypassLan) {
                add("LAN Bypass: ${if (current.clientBypassLan) "ON" else "OFF"}")
            }
            if (baseline.clientMeteredDataSaver != current.clientMeteredDataSaver) {
                add("Data Saver: ${if (current.clientMeteredDataSaver) "ON" else "OFF"}")
            }
            if (baseline.bindOutboundToVpn != current.bindOutboundToVpn) {
                add("VPN Pinning: ${if (current.bindOutboundToVpn) "ON" else "OFF"}")
            }
            if (baseline.requireVpnKillSwitch != current.requireVpnKillSwitch) {
                add("Kill Switch: ${if (current.requireVpnKillSwitch) "ON" else "OFF"}")
            }
            if (baseline.localProxyHealthMonitorEnabled != current.localProxyHealthMonitorEnabled) {
                add("Health Probe: ${if (current.localProxyHealthMonitorEnabled) "ON" else "OFF"}")
            }
        }
    }

    private fun buildStatusSummary(
        config: GatewayConfig,
        diffs: List<String>,
        inputs: AutoTuningInputs
    ): String {
        val permCount = config.activeAutoTunePermissionsCount
        if (permCount == 0) {
            return "Standby — all 4 Auto Tuning permissions are turned OFF"
        }
        val effectiveClientMs = inputs.smoothedClientLatencyMs ?: inputs.clientHostLatencyMs
        val latencyPart = inputs.proxyLatencyMs?.let { "${it}ms proxy" }
            ?: effectiveClientMs?.let { "${it}ms host" }
            ?: "ready"
        val profilePart = if (config.throughputProfile == ThroughputProfile.MAX_THROUGHPUT) {
            "256KB/${config.backpressureBudgetMb}MB • ${config.httpUpstreamPoolMaxTotal}sock"
        } else {
            "128KB/${config.backpressureBudgetMb}MB • ${config.httpUpstreamPoolMaxTotal}sock"
        }
        val overrideWord = if (diffs.isEmpty()) "optimal" else "${diffs.size} tuned"
        return "${config.autoTuningGoal.shortLabel} • $profilePart • DoH ${config.effectiveDohDisplayName()} • $latencyPart ($overrideWord)"
    }

    private fun newDecision(
        nowMs: Long,
        domain: AutoTuneDomain,
        changeSummary: String,
        reason: String
    ): AutoTuneDecisionEntry = AutoTuneDecisionEntry(
        id = decisionIdGen.incrementAndGet(),
        timestampMillis = nowMs,
        domain = domain,
        changeSummary = changeSummary,
        reason = reason
    )
}
