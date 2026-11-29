package com.example.network

import com.example.model.BackpressureLevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Client-Isolated Bounded Backpressure Controller for RelayGate's proxy byte-stream relays.
 *
 * Tracks both global and per-client in-flight buffered bytes against a configurable memory ceiling
 * (default 6 MB in Maximum Throughput profile, up to 16 MB) plus live JVM heap pressure:
 * - Below 65% (NORMAL): O(1) lock-free fast path reading full 16 KB / 64 KB slabs with zero delay.
 * - Interactive Fast-Lane bypass: Small interactive reads (`isFastLane = true`) bypass soft
 *   throttling unless JVM heap is critically high (>= 85%) so browsing/DNS/calls never stall.
 * - Offender-First Isolation (SOFT_THROTTLE, 65%–90%): When multiple clients are active, low-usage
 *   clients below their fair share of the buffer budget continue unthrottled while heavy bulk
 *   offenders are paced first.
 * - >= 90% or Heap >= 85% (HARD_PAUSE): Suspends heavy incoming reads in short coroutine windows
 *   until downstream sockets drain back below the ceiling.
 */
object RelayBackpressureController {

    const val DEFAULT_BUDGET_MB = 6
    const val MIN_BUDGET_BYTES = 128 * 1024L // 128 KB minimum (also useful in stress unit tests)
    const val MAX_BUDGET_BYTES = 16 * 1024 * 1024L
    const val THROTTLED_CHUNK_BYTES = 4 * 1024

    private const val SOFT_THRESHOLD_PERCENT = 65
    private const val HARD_THRESHOLD_PERCENT = 90
    private const val HEAP_SOFT_PERCENT = 76
    private const val HEAP_HARD_PERCENT = 86

    data class ReadPermit(
        val allowedChunkBytes: Int,
        val reservedBytes: Int,
        val level: BackpressureLevel,
        val waitedMs: Long
    )

    private val NORMAL_PERMIT_16KB = ReadPermit(
        allowedChunkBytes = RelayBufferPool.BUFFER_SIZE_BYTES,
        reservedBytes = RelayBufferPool.BUFFER_SIZE_BYTES,
        level = BackpressureLevel.NORMAL,
        waitedMs = 0L
    )
    private val NORMAL_PERMIT_64KB = ReadPermit(
        allowedChunkBytes = RelayBufferPool.BULK_BUFFER_BYTES,
        reservedBytes = RelayBufferPool.BULK_BUFFER_BYTES,
        level = BackpressureLevel.NORMAL,
        waitedMs = 0L
    )

    private fun normalPermit(bytes: Int, waitedMs: Long): ReadPermit {
        if (waitedMs == 0L) {
            if (bytes == RelayBufferPool.BUFFER_SIZE_BYTES) return NORMAL_PERMIT_16KB
            if (bytes == RelayBufferPool.BULK_BUFFER_BYTES) return NORMAL_PERMIT_64KB
        }
        return ReadPermit(
            allowedChunkBytes = bytes,
            reservedBytes = bytes,
            level = BackpressureLevel.NORMAL,
            waitedMs = waitedMs
        )
    }

    /**
     * Pre-resolved per-stream backpressure handle avoiding per-chunk string trimming and map lookups.
     */
    class ClientBackpressureHandle internal constructor(
        internal val key: String,
        internal val counter: AtomicLong
    )

    data class BackpressureStats(
        val level: BackpressureLevel,
        val inFlightBytes: Long,
        val maxBudgetBytes: Long,
        val utilizationPercent: Int,
        val throttleEvents: Long,
        val totalPausedMs: Long
    )

    private val maxBudgetBytes = AtomicLong(DEFAULT_BUDGET_MB * 1024L * 1024L)
    private val inFlightBytes = AtomicLong(0L)
    private val perClientInFlight = ConcurrentHashMap<String, AtomicLong>()
    private val throttleEvents = AtomicLong(0L)
    private val totalPausedMs = AtomicLong(0L)
    private val currentLevel = AtomicReference(BackpressureLevel.NORMAL)

    private const val HEAP_SAMPLE_TTL_MS = 100L

    private val defaultHeapProvider: () -> Int = {
        val rt = Runtime.getRuntime()
        val max = rt.maxMemory().coerceAtLeast(1L)
        val used = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        ((used * 100L) / max).toInt().coerceIn(0, 100)
    }

    @Volatile
    private var cachedHeapPercent: Int = 0

    @Volatile
    private var lastHeapSampleMs: Long = 0L

    // Optional heap percent supplier (overridable in unit tests; defaults to cached live JVM Runtime)
    @Volatile
    internal var heapPercentProvider: () -> Int = defaultHeapProvider

    private fun currentHeapPercent(): Int {
        val provider = heapPercentProvider
        if (provider !== defaultHeapProvider) {
            return provider()
        }
        val now = System.currentTimeMillis()
        if (now - lastHeapSampleMs < HEAP_SAMPLE_TTL_MS) {
            return cachedHeapPercent
        }
        val sampled = provider()
        cachedHeapPercent = sampled
        lastHeapSampleMs = now
        return sampled
    }

    fun configureBudgetMb(budgetMb: Int) {
        val clampedMb = budgetMb.coerceIn(1, 16)
        maxBudgetBytes.set(clampedMb.toLong() * 1024L * 1024L)
    }

    fun configureBudgetBytes(budgetBytes: Long) {
        maxBudgetBytes.set(budgetBytes.coerceIn(MIN_BUDGET_BYTES, MAX_BUDGET_BYTES))
    }

    fun currentBudgetBytes(): Long = maxBudgetBytes.get()

    fun inFlightForClient(clientIp: String): Long =
        perClientInFlight[clientIp.trim()]?.get()?.coerceAtLeast(0L) ?: 0L

    /**
     * Resolves a reusable per-stream handle once when a TCP stream starts.
     */
    fun resolveClientHandle(clientIp: String): ClientBackpressureHandle {
        val key = clientIp.trim().ifEmpty { "default" }
        val counter = perClientInFlight.computeIfAbsent(key) { AtomicLong(0L) }
        return ClientBackpressureHandle(key = key, counter = counter)
    }

    /**
     * Acquires a bounded read permit before pulling incoming bytes from a socket [InputStream].
     * Always pair with [releaseWriteBudget] inside a `finally` block once bytes are flushed out.
     */
    suspend fun acquireReadBudget(
        requestedBytes: Int,
        clientIp: String = "default",
        isFastLane: Boolean = false
    ): ReadPermit = acquireReadBudget(
        requestedBytes = requestedBytes,
        handle = resolveClientHandle(clientIp),
        isFastLane = isFastLane
    )

    /**
     * Zero-lookup hot-path overload using a pre-resolved [ClientBackpressureHandle].
     */
    suspend fun acquireReadBudget(
        requestedBytes: Int,
        handle: ClientBackpressureHandle,
        isFastLane: Boolean = false
    ): ReadPermit {
        val clampedRequest = requestedBytes.coerceAtLeast(1024)
        val clientCounter = handle.counter
        var waitedMs = 0L
        var attempts = 0

        while (true) {
            val budget = maxBudgetBytes.get()
            val hardCeiling = (budget * HARD_THRESHOLD_PERCENT) / 100L
            val softCeiling = (budget * SOFT_THRESHOLD_PERCENT) / 100L
            val current = inFlightBytes.get()
            val heapPct = currentHeapPercent()
            val clientCurrent = clientCounter.get()

            // Fast-lane interactive reads bypass soft pressure (and buffer-only hard pauses while
            // under 100% budget + safe heap) so a heavy download never stalls another client's latency.
            if (isFastLane && heapPct < HEAP_HARD_PERCENT && current + clampedRequest <= budget) {
                if (inFlightBytes.compareAndSet(current, current + clampedRequest)) {
                    clientCounter.addAndGet(clampedRequest.toLong())
                    return normalPermit(clampedRequest, waitedMs)
                }
                yield()
                continue
            }

            val overHardBuffer = current + clampedRequest > hardCeiling && current > 0L
            val overHardHeap = heapPct >= HEAP_HARD_PERCENT

            if (overHardBuffer || overHardHeap) {
                // Client isolation: if this client holds almost nothing in-flight (< 8% of budget)
                // while heap is safe and global has tiny room, let it pass with a 4 KB slice so it never deadlocks.
                val clientIsLight = !overHardHeap &&
                    clientCurrent <= (budget / 12L).coerceAtLeast(16 * 1024L) &&
                    current + THROTTLED_CHUNK_BYTES <= budget
                if (clientIsLight) {
                    val lightChunk = minOf(clampedRequest, THROTTLED_CHUNK_BYTES)
                    if (inFlightBytes.compareAndSet(current, current + lightChunk)) {
                        clientCounter.addAndGet(lightChunk.toLong())
                        return normalPermit(lightChunk, waitedMs)
                    }
                    yield()
                    continue
                }

                currentLevel.set(BackpressureLevel.HARD_PAUSE)
                if (attempts == 0) {
                    throttleEvents.incrementAndGet()
                }
                val pauseMs = if (overHardHeap) 24L else 12L
                delay(pauseMs)
                waitedMs += pauseMs
                totalPausedMs.addAndGet(pauseMs)
                attempts++

                // Safety escape valve after ~150ms so slow peer writes never deadlock a tunnel;
                // grants only a reduced 4 KB chunk while maintaining throttled state.
                if (attempts >= 12) {
                    val safeChunk = minOf(clampedRequest, THROTTLED_CHUNK_BYTES)
                    inFlightBytes.addAndGet(safeChunk.toLong())
                    clientCounter.addAndGet(safeChunk.toLong())
                    return ReadPermit(
                        allowedChunkBytes = safeChunk,
                        reservedBytes = safeChunk,
                        level = BackpressureLevel.HARD_PAUSE,
                        waitedMs = waitedMs
                    )
                }
                continue
            }

            val overSoftBuffer = current + clampedRequest > softCeiling
            val overSoftHeap = heapPct >= HEAP_SOFT_PERCENT

            if (overSoftBuffer || overSoftHeap) {
                // Offender-first isolation: if another client is holding the buffer and this client
                // is using less than its fair slice of the soft ceiling, let it flow unthrottled!
                val activeInFlightClients = countActiveInFlightClients()
                val effectiveClients = if (clientCurrent == 0L) {
                    activeInFlightClients + 1
                } else {
                    activeInFlightClients
                }
                val fairClientSoftSlice = if (effectiveClients >= 2) {
                    (softCeiling / effectiveClients.toLong()).coerceAtLeast(16 * 1024L)
                } else {
                    0L // Single client: normal soft throttle applies
                }
                val exemptNeighbor = !overSoftHeap &&
                    effectiveClients >= 2 &&
                    clientCurrent < fairClientSoftSlice

                if (exemptNeighbor) {
                    val slice = minOf(clampedRequest, 16 * 1024)
                    if (inFlightBytes.compareAndSet(current, current + slice)) {
                        clientCounter.addAndGet(slice.toLong())
                        return normalPermit(slice, waitedMs)
                    }
                    yield()
                    continue
                }

                currentLevel.set(BackpressureLevel.SOFT_THROTTLE)
                throttleEvents.incrementAndGet()
                val paceMs = if (overSoftHeap) 10L else 6L
                delay(paceMs)
                waitedMs += paceMs
                totalPausedMs.addAndGet(paceMs)
                val reducedChunk = minOf(clampedRequest, THROTTLED_CHUNK_BYTES)
                inFlightBytes.addAndGet(reducedChunk.toLong())
                clientCounter.addAndGet(reducedChunk.toLong())
                return ReadPermit(
                    allowedChunkBytes = reducedChunk,
                    reservedBytes = reducedChunk,
                    level = BackpressureLevel.SOFT_THROTTLE,
                    waitedMs = waitedMs
                )
            }

            // Fast O(1) CAS path: reserve full requested slab with zero delay
            if (inFlightBytes.compareAndSet(current, current + clampedRequest)) {
                clientCounter.addAndGet(clampedRequest.toLong())
                if (currentLevel.get() != BackpressureLevel.NORMAL) {
                    currentLevel.set(BackpressureLevel.NORMAL)
                }
                return normalPermit(clampedRequest, waitedMs)
            }
            yield()
        }
    }

    /**
     * Releases previously reserved in-flight bytes after downstream write completes.
     */
    fun releaseWriteBudget(reservedBytes: Int, clientIp: String = "default") {
        if (reservedBytes <= 0) return
        val key = clientIp.trim().ifEmpty { "default" }
        releaseWriteBudgetInternal(reservedBytes, key, perClientInFlight[key])
    }

    /**
     * Zero-lookup hot-path release using a pre-resolved [ClientBackpressureHandle].
     */
    fun releaseWriteBudget(reservedBytes: Int, handle: ClientBackpressureHandle) {
        if (reservedBytes <= 0) return
        releaseWriteBudgetInternal(reservedBytes, handle.key, handle.counter)
    }

    private fun releaseWriteBudgetInternal(reservedBytes: Int, key: String, counter: AtomicLong?) {
        val remaining = inFlightBytes.updateAndGet { (it - reservedBytes.toLong()).coerceAtLeast(0L) }
        if (counter != null) {
            val clientRem = counter.updateAndGet { (it - reservedBytes.toLong()).coerceAtLeast(0L) }
            if (clientRem == 0L && perClientInFlight.size > 64) {
                perClientInFlight.remove(key, counter)
            }
        }
        if (currentLevel.get() != BackpressureLevel.NORMAL) {
            val budget = maxBudgetBytes.get()
            val lowWater = (budget * 50L) / 100L
            if (remaining <= lowWater && currentHeapPercent() < HEAP_SOFT_PERCENT) {
                currentLevel.set(BackpressureLevel.NORMAL)
            }
        }
    }

    fun stats(): BackpressureStats {
        val budget = maxBudgetBytes.get().coerceAtLeast(1L)
        val inFlight = inFlightBytes.get().coerceAtLeast(0L)
        val utilPct = ((inFlight * 100L) / budget).toInt().coerceIn(0, 100)
        val heapPct = currentHeapPercent()
        val effectiveLevel = when {
            utilPct >= HARD_THRESHOLD_PERCENT || heapPct >= HEAP_HARD_PERCENT ->
                BackpressureLevel.HARD_PAUSE
            utilPct >= SOFT_THRESHOLD_PERCENT || heapPct >= HEAP_SOFT_PERCENT ->
                BackpressureLevel.SOFT_THROTTLE
            else -> currentLevel.get()
        }
        return BackpressureStats(
            level = effectiveLevel,
            inFlightBytes = inFlight,
            maxBudgetBytes = budget,
            utilizationPercent = utilPct,
            throttleEvents = throttleEvents.get(),
            totalPausedMs = totalPausedMs.get()
        )
    }

    fun resetForTest() {
        inFlightBytes.set(0L)
        perClientInFlight.clear()
        throttleEvents.set(0L)
        totalPausedMs.set(0L)
        currentLevel.set(BackpressureLevel.NORMAL)
        maxBudgetBytes.set(DEFAULT_BUDGET_MB * 1024L * 1024L)
        cachedHeapPercent = 0
        lastHeapSampleMs = 0L
        heapPercentProvider = defaultHeapProvider
    }

    private fun countActiveInFlightClients(): Int {
        var count = 0
        for (counter in perClientInFlight.values) {
            if (counter.get() > 0L) count++
        }
        return count
    }
}
