package com.example.network

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import com.example.data.audit.AuditLogRepository
import com.example.model.MemoryHealthState
import com.example.model.MemoryHealthTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * Live JVM heap, relay buffer pool, active socket, and audit queue monitor.
 * Hooks into Android's ComponentCallbacks2 memory pressure callbacks to shed caches proactively
 * before Android stalls or kills the foreground gateway process.
 */
object MemoryHealthMonitor : ComponentCallbacks2 {

    const val MAX_TOTAL_SOCKETS = ProxyConcurrencyPools.TOTAL_PROXY_CAPACITY

    private val _state = MutableStateFlow(MemoryHealthState())
    val state: StateFlow<MemoryHealthState> = _state.asStateFlow()

    private val activeSocketsCount = AtomicInteger(0)

    @Volatile
    private var lastTrimMillis: Long? = null

    @Volatile
    private var dnsTrimCallback: ((aggressive: Boolean) -> Int)? = null

    @Volatile
    private var proxyPoolTrimCallback: ((aggressive: Boolean) -> Int)? = null

    @Volatile
    private var auditRepoRef: AuditLogRepository? = null

    @Volatile
    private var auditRepoProvider: (() -> AuditLogRepository)? = null

    fun attachHooks(
        auditRepository: AuditLogRepository? = null,
        auditRepositoryProvider: (() -> AuditLogRepository)? = null,
        onTrimDns: (aggressive: Boolean) -> Int,
        onTrimProxyPools: ((aggressive: Boolean) -> Int)? = null
    ) {
        auditRepoRef = auditRepository
        auditRepoProvider = auditRepositoryProvider
        dnsTrimCallback = onTrimDns
        proxyPoolTrimCallback = onTrimProxyPools
    }

    fun detachHooks() {
        auditRepoRef = null
        auditRepoProvider = null
        dnsTrimCallback = null
        proxyPoolTrimCallback = null
    }

    private fun resolveActiveAuditRepo(): AuditLogRepository? {
        auditRepoRef?.let { return it }
        if (!GatewayTelemetryStore.auditLoggingEnabled) return null
        return auditRepoProvider?.invoke()?.also { auditRepoRef = it }
    }

    fun resetActiveSockets() {
        activeSocketsCount.set(0)
    }

    fun onSocketOpened() {
        activeSocketsCount.incrementAndGet()
    }

    fun onSocketClosed() {
        activeSocketsCount.updateAndGet { (it - 1).coerceAtLeast(0) }
    }

    fun sampleNow(): MemoryHealthState {
        val snapshot = buildSnapshot()
        _state.value = snapshot

        // Auto-shed soft caches when JVM heap crosses pressure threshold
        if (snapshot.heapUsagePercent >= 84) {
            trimMemoryNow(aggressive = true)
        }
        return snapshot
    }

    /**
     * Releases idle relay buffers, trims expired/excess DNS entries, evicts stale idle clients,
     * and requests audit queue flush. Returns a concise summary string for UI feedback.
     */
    fun trimMemoryNow(aggressive: Boolean = false): String {
        val targetPool = if (aggressive) 8 else 24
        val freedBuffers = RelayBufferPool.trimTo(targetPool) + DirectBufferPool.trimTo(targetPool)
        val freedDns = runCatching { dnsTrimCallback?.invoke(aggressive) ?: 0 }.getOrDefault(0)
        val freedClients = GatewayTelemetryStore.trimMemory(aggressive = aggressive)
        val freedPooledSockets = runCatching { proxyPoolTrimCallback?.invoke(aggressive) ?: 0 }.getOrDefault(0)
        GatewayTelemetryStore.flushPendingAuditVolume()
        resolveActiveAuditRepo()?.requestFlushAsync()
        lastTrimMillis = System.currentTimeMillis()
        _state.value = buildSnapshot()
        return if (freedPooledSockets > 0) {
            "Trimmed $freedBuffers pooled slabs, $freedDns DNS entries, $freedClients idle clients, $freedPooledSockets pooled sockets"
        } else {
            "Trimmed $freedBuffers pooled slabs, $freedDns DNS entries, $freedClients idle clients"
        }
    }

    private fun buildSnapshot(): MemoryHealthState {
        val rt = Runtime.getRuntime()
        val maxBytes = rt.maxMemory().coerceAtLeast(1L)
        val usedBytes = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        val usedMb = (usedBytes / (1024L * 1024L)).toInt()
        val maxMb = (maxBytes / (1024L * 1024L)).toInt().coerceAtLeast(1)
        val pct = ((usedBytes * 100L) / maxBytes).toInt().coerceIn(0, 100)

        val tier = when {
            pct >= 80 -> MemoryHealthTier.PRESSURE
            pct >= 62 -> MemoryHealthTier.MODERATE
            else -> MemoryHealthTier.OPTIMAL
        }

        val poolStats = RelayBufferPool.stats()
        val bpStats = RelayBackpressureController.stats()
        val telemetrySnap = GatewayTelemetryStore.telemetry.value

        return MemoryHealthState(
            usedHeapMb = usedMb,
            maxHeapMb = maxMb,
            heapUsagePercent = pct,
            tier = tier,
            pooledBuffersAvailable = poolStats.available,
            pooledBuffersInUse = poolStats.inUse,
            bufferPoolCap = poolStats.cap,
            bufferHitRatePercent = poolStats.hitRatePercent,
            smallBuffersAvailable = poolStats.packetAvailable,
            headerBuffersAvailable = poolStats.headerAvailable,
            bulkBuffersAvailable = poolStats.bulkAvailable,
            backpressureLevel = bpStats.level,
            inFlightBufferKb = (bpStats.inFlightBytes / 1024L).toInt(),
            backpressureBudgetKb = (bpStats.maxBudgetBytes / 1024L).toInt(),
            backpressureUtilizationPercent = bpStats.utilizationPercent,
            backpressureThrottleEvents = bpStats.throttleEvents,
            backpressurePausedMs = bpStats.totalPausedMs,
            activeSockets = activeSocketsCount.get().coerceAtLeast(telemetrySnap.activeConnections),
            maxSockets = MAX_TOTAL_SOCKETS,
            auditQueuePending = resolveActiveAuditRepo()?.pendingQueueSize() ?: 0,
            auditQueueCap = AuditLogRepository.CHANNEL_CAPACITY,
            dnsCacheEntries = telemetrySnap.dnsCacheEntries,
            trackedClients = GatewayTelemetryStore.trackedClientCount(),
            lastTrimTimestampMillis = lastTrimMillis
        )
    }

    /**
     * Classifies Android [ComponentCallbacks2] trim levels without falling into the classic
     * numeric ordering pitfall where `TRIM_MEMORY_UI_HIDDEN (20) >= TRIM_MEMORY_RUNNING_CRITICAL (15)`.
     * Returns `true` for aggressive trim, `false` for light trim, or `null` when no trim is needed.
     */
    internal fun classifyTrimUrgency(level: Int): Boolean? = when (level) {
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> true

        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
        ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
        ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
        ComponentCallbacks2.TRIM_MEMORY_MODERATE -> false

        else -> null
    }

    override fun onTrimMemory(level: Int) {
        val aggressive = classifyTrimUrgency(level) ?: return
        trimMemoryNow(aggressive = aggressive)
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        trimMemoryNow(aggressive = true)
    }
}
