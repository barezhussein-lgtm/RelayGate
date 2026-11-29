package com.example.network

import com.example.model.ClientPriority
import com.example.model.ClientQosLane
import com.example.model.QosTelemetrySnapshot
import com.example.model.ThroughputProfile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Multi-Device Elastic Burst + Reserved Floor QoS Scheduler.
 *
 * Guarantees both halves of RelayGate's speed contract:
 * 1. **Maximum Speed On Demand:** When only 1 client is actively transferring bytes, returns
 *    immediately in O(1) with zero delay and full 64 KB bulk slabs — 100% line speed.
 * 2. **Zero Starvation Across Multiple Devices:** When 2+ clients transfer concurrently:
 *    - Interactive traffic (small reads <= 4 KB, TLS handshakes, first 32 KB of every new stream)
 *      ALWAYS takes the zero-delay **Fast-Lane**.
 *    - Each active device receives a priority-weighted **Reserved Minimum Floor** (`High = 3x`,
 *      `Normal = 1.5x`, `Low = 0.75x`). Only heavy bulk downloaders exceeding their share while
 *      another active neighbor is below its reserved floor yield brief 2–10 ms micro-slices so
 *      shared Wi-Fi/VPN queues drain cleanly and internet never freezes on other devices.
 */
object FairQosScheduler {

    const val WINDOW_MS = 250L
    const val ACTIVE_RECENCY_MS = 1_500L
    const val FAST_LANE_STREAM_BYTES = 32 * 1024L
    const val FAST_LANE_PACKET_BYTES = 4 * 1024
    const val PACED_CHUNK_BYTES = 16 * 1024

    // Minimum guaranteed floor per 250 ms window (~1.0 MB/s baseline when link permits, scaled by share)
    private const val MIN_FLOOR_SHARE_RATIO = 0.22
    private const val HEAVY_DOMINANCE_THRESHOLD = 1.35

    data class QosReadDecision(
        val allowedChunkBytes: Int,
        val delayMs: Long,
        val isFastLane: Boolean,
        val lane: ClientQosLane
    )

    private val FULL_SPEED_16KB = QosReadDecision(
        allowedChunkBytes = RelayBufferPool.BUFFER_SIZE_BYTES,
        delayMs = 0L,
        isFastLane = false,
        lane = ClientQosLane.FULL_SPEED
    )
    private val FULL_SPEED_64KB = QosReadDecision(
        allowedChunkBytes = RelayBufferPool.BULK_BUFFER_BYTES,
        delayMs = 0L,
        isFastLane = false,
        lane = ClientQosLane.FULL_SPEED
    )
    private val FAST_LANE_16KB = QosReadDecision(
        allowedChunkBytes = RelayBufferPool.BUFFER_SIZE_BYTES,
        delayMs = 0L,
        isFastLane = true,
        lane = ClientQosLane.FAST_LANE
    )
    private val FAST_LANE_64KB = QosReadDecision(
        allowedChunkBytes = RelayBufferPool.BULK_BUFFER_BYTES,
        delayMs = 0L,
        isFastLane = true,
        lane = ClientQosLane.FAST_LANE
    )

    private fun fullSpeedDecision(chunkBytes: Int): QosReadDecision = when (chunkBytes) {
        RelayBufferPool.BUFFER_SIZE_BYTES -> FULL_SPEED_16KB
        RelayBufferPool.BULK_BUFFER_BYTES -> FULL_SPEED_64KB
        else -> QosReadDecision(chunkBytes, 0L, false, ClientQosLane.FULL_SPEED)
    }

    private fun fastLaneDecision(chunkBytes: Int): QosReadDecision = when (chunkBytes) {
        RelayBufferPool.BUFFER_SIZE_BYTES -> FAST_LANE_16KB
        RelayBufferPool.BULK_BUFFER_BYTES -> FAST_LANE_64KB
        else -> QosReadDecision(chunkBytes, 0L, true, ClientQosLane.FAST_LANE)
    }

    /**
     * Pre-resolved per-stream QoS handle that avoids repeated `trim()` and `ConcurrentHashMap`
     * lookups on every socket read chunk.
     */
    class ClientQosHandle internal constructor(
        internal val normalizedIp: String,
        internal val state: ClientQosState
    )

    internal class ClientQosState(
        val ip: String,
        val currentWindowBytes: AtomicLong = AtomicLong(0L),
        @Volatile var prevWindowBytes: Long = 0L,
        val windowStartMs: AtomicLong = AtomicLong(System.currentTimeMillis()),
        @Volatile var lastActiveMs: Long = 0L,
        val lastLane: AtomicReference<ClientQosLane> = AtomicReference(ClientQosLane.IDLE)
    ) {
        fun rollWindowIfNeeded(now: Long): Long {
            val start = windowStartMs.get()
            val elapsed = now - start
            if (elapsed >= WINDOW_MS && windowStartMs.compareAndSet(start, now)) {
                val finished = currentWindowBytes.getAndSet(0L)
                // If idle for > 2 windows, decay previous window to 0 so stale bursts don't linger
                prevWindowBytes = if (elapsed >= WINDOW_MS * 3L) 0L else finished
            }
            // Smoothed 250 ms byte rate combining current progress and previous window
            val current = currentWindowBytes.get()
            return maxOf(current, (prevWindowBytes * 3L + current) / 4L)
        }
    }

    @Volatile
    private var qosEnabled: Boolean = false

    @Volatile
    private var throughputProfile: ThroughputProfile = ThroughputProfile.MAX_THROUGHPUT

    @Volatile
    private var priorityOverrides: Map<String, ClientPriority> = emptyMap()

    private class PeerEvaluationScratch {
        var rates = LongArray(64)
        var weights = DoubleArray(64)

        fun ensureCapacity(minCap: Int) {
            if (minCap <= rates.size) return
            val newCap = maxOf(minCap, rates.size * 2)
            rates = rates.copyOf(newCap)
            weights = weights.copyOf(newCap)
        }
    }

    private val clientStates = ConcurrentHashMap<String, ClientQosState>()
    private val evalScratch = ThreadLocal.withInitial { PeerEvaluationScratch() }
    private val fastLaneCounter = AtomicLong(0L)
    private val pacedCounter = AtomicLong(0L)

    // Clock provider overridable in unit tests for deterministic window simulation
    @Volatile
    internal var clockMillisProvider: () -> Long = { System.currentTimeMillis() }

    fun configure(
        enabled: Boolean,
        profile: ThroughputProfile,
        priorities: Map<String, ClientPriority>
    ) {
        qosEnabled = enabled
        throughputProfile = profile
        priorityOverrides = priorities
    }

    fun isQosEnabled(): Boolean = qosEnabled

    fun currentProfile(): ThroughputProfile = throughputProfile

    fun priorityFor(clientIp: String): ClientPriority =
        priorityOverrides[clientIp.trim()] ?: ClientPriority.NORMAL

    private fun priorityForNormalized(normalizedIp: String): ClientPriority =
        priorityOverrides[normalizedIp] ?: ClientPriority.NORMAL

    /**
     * Resolves a reusable per-stream QoS handle once when a TCP relay starts.
     */
    fun resolveClientHandle(clientIp: String): ClientQosHandle {
        val key = clientIp.trim().ifEmpty { "unknown" }
        val state = getOrCreateStateNormalized(key)
        return ClientQosHandle(normalizedIp = key, state = state)
    }

    /**
     * Evaluates read pacing and chunk sizing before pulling the next buffer from a socket.
     * Runs completely lock-free on the hot path.
     */
    fun evaluateBeforeRead(
        clientIp: String,
        streamTotalBytes: Long,
        lastChunkBytes: Int,
        requestedChunkBytes: Int
    ): QosReadDecision {
        val safeRequest = requestedChunkBytes.coerceAtLeast(1024)
        if (!qosEnabled) {
            return fullSpeedDecision(safeRequest)
        }
        val key = clientIp.trim().ifEmpty { "unknown" }
        return evaluateBeforeReadInternal(
            normalizedIp = key,
            state = getOrCreateStateNormalized(key),
            streamTotalBytes = streamTotalBytes,
            lastChunkBytes = lastChunkBytes,
            safeRequest = safeRequest
        )
    }

    /**
     * Zero-lookup hot-path overload using a pre-resolved [ClientQosHandle].
     */
    fun evaluateBeforeRead(
        handle: ClientQosHandle,
        streamTotalBytes: Long,
        lastChunkBytes: Int,
        requestedChunkBytes: Int
    ): QosReadDecision {
        val safeRequest = requestedChunkBytes.coerceAtLeast(1024)
        if (!qosEnabled) {
            return fullSpeedDecision(safeRequest)
        }
        return evaluateBeforeReadInternal(
            normalizedIp = handle.normalizedIp,
            state = handle.state,
            streamTotalBytes = streamTotalBytes,
            lastChunkBytes = lastChunkBytes,
            safeRequest = safeRequest
        )
    }

    private fun evaluateBeforeReadInternal(
        normalizedIp: String,
        state: ClientQosState,
        streamTotalBytes: Long,
        lastChunkBytes: Int,
        safeRequest: Int
    ): QosReadDecision {
        val now = clockMillisProvider()

        // 1. Interactive Fast-Lane: new streams (< 32 KB) and small interactive frames (<= 4 KB)
        //    ALWAYS bypass pacing so web browsing, gaming, chat, and TLS handshakes stay snappy.
        val isInteractiveFastLane = streamTotalBytes < FAST_LANE_STREAM_BYTES ||
            (lastChunkBytes in 1..FAST_LANE_PACKET_BYTES)
        if (isInteractiveFastLane) {
            fastLaneCounter.incrementAndGet()
            state.lastLane.set(ClientQosLane.FAST_LANE)
            return fastLaneDecision(safeRequest)
        }

        // 2. O(1) single-client fast path before scanning map when <= 1 tracked client exists
        if (clientStates.size <= 1) {
            state.lastLane.set(ClientQosLane.FULL_SPEED)
            return fullSpeedDecision(safeRequest)
        }

        // Single-pass scan of active peers transferring within the last 1.5s
        var activeCount = 0
        var totalWindowBytes = 0L
        var totalWeight = 0.0
        var selfRate = 0L
        var sawSelfInLoop = false
        val selfPriority = priorityForNormalized(normalizedIp)

        val scratch = evalScratch.get()!!
        var otherCount = 0

        for (peer in clientStates.values) {
            if ((now - peer.lastActiveMs) > ACTIVE_RECENCY_MS) continue
            val rate = peer.rollWindowIfNeeded(now)
            val peerWeight = priorityForNormalized(peer.ip).weight
            activeCount++
            totalWindowBytes += rate
            totalWeight += peerWeight
            if (peer === state || peer.ip == state.ip) {
                selfRate = rate
                sawSelfInLoop = true
            } else {
                scratch.ensureCapacity(otherCount + 1)
                scratch.rates[otherCount] = rate
                scratch.weights[otherCount] = peerWeight
                otherCount++
            }
        }
        if (!sawSelfInLoop) {
            selfRate = state.rollWindowIfNeeded(now)
        }

        // 3. Single-Client Zero-Overhead Fast Path -> 100% unrestricted max speed!
        if (activeCount <= 1 || totalWindowBytes <= 32 * 1024L || totalWeight <= 0.0) {
            state.lastLane.set(ClientQosLane.FULL_SPEED)
            return fullSpeedDecision(safeRequest)
        }

        // 4. Multi-Client Elastic Burst + Reserved Minimum Floor evaluation (using collected scratch)
        val selfWeightShare = (selfPriority.weight / totalWeight).coerceIn(0.05, 0.95)
        val selfTargetBytes = (totalWindowBytes * selfWeightShare).toLong().coerceAtLeast(16 * 1024L)
        val selfReservedFloor = (totalWindowBytes * MIN_FLOOR_SHARE_RATIO * selfWeightShare)
            .toLong()
            .coerceAtLeast(16 * 1024L)

        var otherNeedsFloorProtection = false
        var higherPriorityPeerActive = false
        for (i in 0 until otherCount) {
            val peerWeight = scratch.weights[i]
            val peerRate = scratch.rates[i]
            val peerShare = (peerWeight / totalWeight).coerceIn(0.05, 0.95)
            val peerFloor = (totalWindowBytes * MIN_FLOOR_SHARE_RATIO * peerShare)
                .toLong()
                .coerceAtLeast(16 * 1024L)

            if (peerRate < peerFloor) {
                otherNeedsFloorProtection = true
                if (peerWeight > selfPriority.weight) {
                    higherPriorityPeerActive = true
                }
            } else if (peerWeight > selfPriority.weight && peerRate < (totalWindowBytes * peerShare).toLong()) {
                higherPriorityPeerActive = true
            }
        }

        // If THIS client is below its own reserved floor or target share -> protect at 0 ms delay!
        if (selfRate <= selfReservedFloor) {
            state.lastLane.set(ClientQosLane.RESERVED_FLOOR)
            return QosReadDecision(
                allowedChunkBytes = safeRequest,
                delayMs = 0L,
                isFastLane = false,
                lane = ClientQosLane.RESERVED_FLOOR
            )
        }

        if (selfRate <= selfTargetBytes && !higherPriorityPeerActive) {
            state.lastLane.set(ClientQosLane.FULL_SPEED)
            return fullSpeedDecision(safeRequest)
        }

        // Heavy bulk client exceeding weighted share while another neighbor needs floor protection
        val dominanceRatio = selfRate.toDouble() / selfTargetBytes.toDouble().coerceAtLeast(1.0)
        if ((otherNeedsFloorProtection && dominanceRatio >= HEAVY_DOMINANCE_THRESHOLD) ||
            (higherPriorityPeerActive && dominanceRatio >= 1.1)
        ) {
            val baseDelayMs = when (selfPriority) {
                ClientPriority.HIGH -> 2L
                ClientPriority.NORMAL -> 4L
                ClientPriority.LOW -> 8L
            }
            val scaledDelayMs = (baseDelayMs * dominanceRatio.coerceIn(1.0, 2.5)).toLong()
                .coerceIn(2L, 12L)
            pacedCounter.incrementAndGet()
            state.lastLane.set(ClientQosLane.PACED)
            return QosReadDecision(
                allowedChunkBytes = minOf(safeRequest, PACED_CHUNK_BYTES),
                delayMs = scaledDelayMs,
                isFastLane = false,
                lane = ClientQosLane.PACED
            )
        }

        // Otherwise, neighbors are satisfied -> elastic burst at full speed!
        state.lastLane.set(ClientQosLane.FULL_SPEED)
        return fullSpeedDecision(safeRequest)
    }

    /**
     * Records transferred bytes for a client into its lock-free 250 ms rolling window.
     */
    fun onBytesTransferred(clientIp: String, bytes: Int) {
        if (!qosEnabled || bytes <= 0) return
        val state = getOrCreateState(clientIp)
        recordBytesToState(state, bytes)
    }

    /**
     * Zero-lookup hot-path overload using a pre-resolved [ClientQosHandle].
     */
    fun onBytesTransferred(handle: ClientQosHandle, bytes: Int) {
        if (!qosEnabled || bytes <= 0) return
        recordBytesToState(handle.state, bytes)
    }

    private fun recordBytesToState(state: ClientQosState, bytes: Int) {
        val now = clockMillisProvider()
        state.rollWindowIfNeeded(now)
        state.currentWindowBytes.addAndGet(bytes.toLong())
        state.lastActiveMs = now
    }

    fun clientLane(clientIp: String): ClientQosLane {
        val state = clientStates[clientIp.trim()] ?: return ClientQosLane.IDLE
        val now = clockMillisProvider()
        if ((now - state.lastActiveMs) > ACTIVE_RECENCY_MS * 2L) {
            return ClientQosLane.IDLE
        }
        return state.lastLane.get()
    }

    fun snapshot(): QosTelemetrySnapshot {
        val now = clockMillisProvider()
        var active = 0
        var protectedFloor = 0
        for (state in clientStates.values) {
            if ((now - state.lastActiveMs) <= ACTIVE_RECENCY_MS * 2L) {
                active++
                val lane = state.lastLane.get()
                if (lane == ClientQosLane.RESERVED_FLOOR || lane == ClientQosLane.FAST_LANE) {
                    protectedFloor++
                }
            }
        }
        return QosTelemetrySnapshot(
            qosEnabled = qosEnabled,
            throughputProfile = throughputProfile,
            activeTransferClients = active,
            floorProtectedClients = protectedFloor,
            fastLanePackets = fastLaneCounter.get(),
            pacedEvents = pacedCounter.get(),
            totalConnectionCapacity = ProxyConcurrencyPools.TOTAL_PROXY_CAPACITY
        )
    }

    fun pruneIdleClients(force: Boolean = false) {
        val now = clockMillisProvider()
        if (!force && clientStates.size <= 32) return
        val iterator = clientStates.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if ((now - entry.value.lastActiveMs) > 60_000L) {
                iterator.remove()
            }
        }
    }

    fun resetForTest() {
        clientStates.clear()
        fastLaneCounter.set(0L)
        pacedCounter.set(0L)
        qosEnabled = false
        throughputProfile = ThroughputProfile.MAX_THROUGHPUT
        priorityOverrides = emptyMap()
        clockMillisProvider = { System.currentTimeMillis() }
    }

    internal fun currentWindowRateForTest(clientIp: String): Long {
        val state = clientStates[clientIp.trim()] ?: return 0L
        return state.rollWindowIfNeeded(clockMillisProvider())
    }

    private fun getOrCreateState(clientIp: String): ClientQosState {
        val key = clientIp.trim().ifEmpty { "unknown" }
        return getOrCreateStateNormalized(key)
    }

    private fun getOrCreateStateNormalized(key: String): ClientQosState {
        return clientStates.computeIfAbsent(key) {
            ClientQosState(ip = it, windowStartMs = AtomicLong(clockMillisProvider()))
        }
    }
}
