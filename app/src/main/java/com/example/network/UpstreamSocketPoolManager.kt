package com.example.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class UpstreamPoolKey(
    val host: String,
    val port: Int,
    val routeTag: String
)

data class KeepAlivePolicy(
    val idleTimeoutMs: Long? = null,
    val maxRequests: Int? = null
)

data class UpstreamPoolStats(
    val activePooled: Int = 0,
    val activeOrigins: Int = 0,
    val maxTotal: Int = 24,
    val maxPerOrigin: Int = 4,
    val idleTtlMs: Long = 20_000L,
    val hits: Long = 0L,
    val misses: Long = 0L,
    val released: Long = 0L,
    val evictedExpired: Long = 0L,
    val evictedCapacity: Long = 0L,
    val evictedStale: Long = 0L,
    val evictedRouteChange: Long = 0L,
    val peakPooled: Int = 0
) {
    val hitRatePercent: Int
        get() {
            val total = hits + misses
            return if (total > 0L) ((hits * 100L) / total).toInt().coerceIn(0, 100) else 0
        }

    val totalEvictions: Long
        get() = evictedExpired + evictedCapacity + evictedStale + evictedRouteChange
}

/**
 * Bounded, thread-safe upstream HTTP/1.1 Keep-Alive socket pool manager.
 *
 * Features:
 * - True cross-origin LRU eviction (`LinkedHashMap(accessOrder = true)`) paired with per-origin
 *   LIFO reuse so hot origin sockets stay warm while cold origins age out cleanly.
 * - Pre-borrow and pre-release socket health validation (open/connected state + zero unread dirty
 *   bytes via `available() == 0`).
 * - RFC Keep-Alive parameter parsing (`timeout=`, `max=`) to honor upstream server idle limits.
 * - Runtime dynamic resizing (`configure`) for memory pressure / Auto Tuning adjustments.
 * - Optional low-overhead background idle reaper that sleeps with zero work when the pool is empty.
 */
class UpstreamSocketPoolManager(
    maxTotalConnections: Int = DEFAULT_MAX_TOTAL,
    maxPerOrigin: Int = DEFAULT_MAX_PER_ORIGIN,
    idleTtlMs: Long = DEFAULT_IDLE_TTL_MS,
    private val socketIdleSoTimeoutMs: Int = 30_000,
    private val reaperIntervalMs: Long = DEFAULT_REAPER_INTERVAL_MS,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val MIN_TOTAL = 4
        const val MAX_TOTAL = 128
        const val DEFAULT_MAX_TOTAL = 24
        const val DEFAULT_MAX_PER_ORIGIN = 4
        const val DEFAULT_IDLE_TTL_MS = 20_000L
        const val DEFAULT_REAPER_INTERVAL_MS = 8_000L

        fun defaultPerOriginFor(maxTotal: Int): Int = when {
            maxTotal <= 8 -> 2
            maxTotal <= 16 -> 3
            maxTotal <= 32 -> 4
            else -> 6
        }

        /**
         * Parses HTTP/1.1 `Keep-Alive: timeout=15, max=100` response header parameters.
         */
        fun parseKeepAliveHeader(headers: List<Pair<String, String>>): KeepAlivePolicy {
            var timeoutMs: Long? = null
            var maxReqs: Int? = null
            for ((k, v) in headers) {
                if (!k.equals("Keep-Alive", ignoreCase = true)) continue
                for (part in v.split(',')) {
                    val eq = part.indexOf('=')
                    if (eq <= 0) continue
                    val paramName = part.substring(0, eq).trim().lowercase()
                    val paramVal = part.substring(eq + 1).trim().trim('"')
                    when (paramName) {
                        "timeout" -> {
                            val sec = paramVal.toLongOrNull()
                            if (sec != null) {
                                timeoutMs = if (sec <= 0L) 0L else (sec * 1000L).coerceAtLeast(1_000L)
                            }
                        }
                        "max" -> {
                            val reqs = paramVal.toIntOrNull()
                            if (reqs != null) {
                                maxReqs = reqs.coerceAtLeast(0)
                            }
                        }
                    }
                }
            }
            return KeepAlivePolicy(idleTimeoutMs = timeoutMs, maxRequests = maxReqs)
        }
    }

    data class PooledEntry(
        val key: UpstreamPoolKey,
        val socket: Socket,
        val connectedIp: String,
        val bypassedNonVpn: Boolean,
        val expiresAtMillis: Long,
        val remainingRequests: Int? = null
    )

    private val lock = Any()
    private val origins = LinkedHashMap<UpstreamPoolKey, ArrayDeque<PooledEntry>>(16, 0.75f, true)
    private var count = 0

    @Volatile
    private var poolEmpty: Boolean = true

    @Volatile
    private var maxTotalCap: Int = maxTotalConnections.coerceIn(MIN_TOTAL, MAX_TOTAL)

    @Volatile
    private var maxPerOriginCap: Int = maxPerOrigin.coerceIn(1, maxTotalCap)

    @Volatile
    private var currentIdleTtlMs: Long = idleTtlMs.coerceIn(2_000L, 120_000L)

    private val hits = AtomicLong(0L)
    private val misses = AtomicLong(0L)
    private val releasedCount = AtomicLong(0L)
    private val evictedExpired = AtomicLong(0L)
    private val evictedCapacity = AtomicLong(0L)
    private val evictedStale = AtomicLong(0L)
    private val evictedRouteChange = AtomicLong(0L)
    private val peakPooled = AtomicInteger(0)

    private var reaperJob: Job? = null
    private val reaperWakeChannel = Channel<Unit>(capacity = Channel.CONFLATED)

    fun totalCount(): Int = if (poolEmpty) 0 else synchronized(lock) { count }

    fun configure(
        maxTotalConnections: Int,
        maxPerOrigin: Int = defaultPerOriginFor(maxTotalConnections),
        idleTtlMs: Long = currentIdleTtlMs
    ): Int {
        val safeMaxTotal = maxTotalConnections.coerceIn(MIN_TOTAL, MAX_TOTAL)
        val safePerOrigin = maxPerOrigin.coerceIn(1, safeMaxTotal)
        val safeTtl = idleTtlMs.coerceIn(2_000L, 120_000L)
        if (poolEmpty &&
            safeMaxTotal == maxTotalCap &&
            safePerOrigin == maxPerOriginCap &&
            safeTtl == currentIdleTtlMs
        ) {
            return 0
        }
        val now = nowProvider()
        val toClose = mutableListOf<Socket>()

        synchronized(lock) {
            maxTotalCap = safeMaxTotal
            maxPerOriginCap = safePerOrigin
            currentIdleTtlMs = safeTtl

            pruneExpiredAndStaleLocked(now, toClose)

            // Enforce tightened per-origin caps first
            val iter = origins.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                val deque = entry.value
                while (deque.size > maxPerOriginCap) {
                    toClose.add(deque.removeFirst().socket)
                    count = (count - 1).coerceAtLeast(0)
                    evictedCapacity.incrementAndGet()
                }
                if (deque.isEmpty()) iter.remove()
            }

            // Enforce tightened global cap via LRU origin eviction
            evictLruCapacityLocked(targetMax = maxTotalCap, toClose = toClose)
            poolEmpty = (count == 0)
        }

        closeAllQuietly(toClose)
        return toClose.size
    }

    fun borrow(key: UpstreamPoolKey): PooledEntry? {
        if (poolEmpty) {
            misses.incrementAndGet()
            return null
        }
        val toClose = mutableListOf<Socket>()
        while (true) {
            val now = nowProvider()
            var candidate: PooledEntry? = null
            synchronized(lock) {
                val deque = origins[key] // accessOrder=true promotes key to MRU
                while (deque != null && deque.isNotEmpty()) {
                    val popped = deque.removeLast() // LIFO for freshest socket reuse
                    count = (count - 1).coerceAtLeast(0)
                    when {
                        popped.expiresAtMillis <= now -> {
                            evictedExpired.incrementAndGet()
                            toClose.add(popped.socket)
                        }
                        popped.remainingRequests != null && popped.remainingRequests <= 0 -> {
                            evictedStale.incrementAndGet()
                            toClose.add(popped.socket)
                        }
                        else -> {
                            candidate = popped
                            break
                        }
                    }
                }
                if (deque != null && deque.isEmpty()) {
                    origins.remove(key)
                }
                poolEmpty = (count == 0)
            }

            if (toClose.isNotEmpty()) {
                closeAllQuietly(toClose)
                toClose.clear()
            }

            val acquired = candidate ?: run {
                misses.incrementAndGet()
                return null
            }

            val ch = acquired.socket.channel
            val nioOk = if (ch != null) {
                NioSocketReactor.shared.unwatchIdleChannelBlocking(ch)
            } else {
                true
            }
            if (!nioOk || !isSocketHealthyForPool(acquired.socket)) {
                evictedStale.incrementAndGet()
                closeAllQuietly(listOf(acquired.socket))
                continue
            }

            runCatching { acquired.socket.soTimeout = socketIdleSoTimeoutMs }
            hits.incrementAndGet()
            return acquired
        }
    }

    fun release(
        key: UpstreamPoolKey,
        socket: Socket,
        connectedIp: String,
        bypassedNonVpn: Boolean,
        keepAlivePolicy: KeepAlivePolicy = KeepAlivePolicy(),
        remainingRequests: Int? = null
    ): Boolean {
        val effectiveRemaining = when {
            remainingRequests != null && keepAlivePolicy.maxRequests != null ->
                minOf(remainingRequests, keepAlivePolicy.maxRequests)
            remainingRequests != null -> remainingRequests
            keepAlivePolicy.maxRequests != null -> keepAlivePolicy.maxRequests
            else -> null
        }
        if (effectiveRemaining != null && effectiveRemaining <= 0) {
            evictedStale.incrementAndGet()
            return false
        }
        if (keepAlivePolicy.idleTimeoutMs != null && keepAlivePolicy.idleTimeoutMs <= 0L) {
            evictedExpired.incrementAndGet()
            return false
        }
        if (!isSocketHealthyForPool(socket)) {
            evictedStale.incrementAndGet()
            return false
        }

        val now = nowProvider()
        val effectiveTtlMs = if (keepAlivePolicy.idleTimeoutMs != null) {
            minOf(currentIdleTtlMs, keepAlivePolicy.idleTimeoutMs).coerceAtLeast(1_000L)
        } else {
            currentIdleTtlMs
        }

        val toClose = mutableListOf<Socket>()
        synchronized(lock) {
            pruneExpiredAndStaleLocked(now, toClose)
            val deque = origins.getOrPut(key) { ArrayDeque() }
            while (deque.size >= maxPerOriginCap) {
                val evicted = deque.removeFirst()
                count = (count - 1).coerceAtLeast(0)
                evictedCapacity.incrementAndGet()
                toClose.add(evicted.socket)
            }
            evictLruCapacityLocked(targetMax = (maxTotalCap - 1).coerceAtLeast(0), toClose = toClose)
            deque.addLast(
                PooledEntry(
                    key = key,
                    socket = socket,
                    connectedIp = connectedIp,
                    bypassedNonVpn = bypassedNonVpn,
                    expiresAtMillis = now + effectiveTtlMs,
                    remainingRequests = effectiveRemaining
                )
            )
            count++
            poolEmpty = false
            peakPooled.updateAndGet { prev -> maxOf(prev, count) }
            releasedCount.incrementAndGet()
        }

        closeAllQuietly(toClose)
        socket.channel?.let { ch ->
            NioSocketReactor.shared.watchIdleChannel(ch) {
                evictSocketOnRemoteClose(key, socket)
            }
        }
        reaperWakeChannel.trySend(Unit)
        return true
    }

    private fun evictSocketOnRemoteClose(key: UpstreamPoolKey, socket: Socket) {
        var removed = false
        synchronized(lock) {
            val deque = origins[key] ?: return
            val iter = deque.iterator()
            while (iter.hasNext()) {
                if (iter.next().socket === socket) {
                    iter.remove()
                    count = (count - 1).coerceAtLeast(0)
                    evictedStale.incrementAndGet()
                    removed = true
                    break
                }
            }
            if (deque.isEmpty()) {
                origins.remove(key)
            }
            poolEmpty = (count == 0)
        }
        if (removed) {
            runCatching { socket.close() }
        }
    }

    fun invalidateRouteTagPrefix(prefix: String): Int {
        if (poolEmpty) return 0
        val toClose = mutableListOf<Socket>()
        synchronized(lock) {
            val iter = origins.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.key.routeTag.startsWith(prefix)) {
                    val q = entry.value
                    while (q.isNotEmpty()) {
                        toClose.add(q.removeFirst().socket)
                        count = (count - 1).coerceAtLeast(0)
                        evictedRouteChange.incrementAndGet()
                    }
                    iter.remove()
                }
            }
            poolEmpty = (count == 0)
        }
        closeAllQuietly(toClose)
        return toClose.size
    }

    fun invalidateAllOnNetworkChange(): Int {
        if (poolEmpty) return 0
        val toClose = mutableListOf<Socket>()
        synchronized(lock) {
            origins.values.forEach { q ->
                while (q.isNotEmpty()) {
                    toClose.add(q.removeFirst().socket)
                    evictedRouteChange.incrementAndGet()
                }
            }
            origins.clear()
            count = 0
            poolEmpty = true
        }
        closeAllQuietly(toClose)
        return toClose.size
    }

    fun trim(aggressive: Boolean): Int {
        if (poolEmpty) return 0
        val now = nowProvider()
        val toClose = mutableListOf<Socket>()
        synchronized(lock) {
            if (aggressive) {
                origins.values.forEach { q ->
                    while (q.isNotEmpty()) {
                        toClose.add(q.removeFirst().socket)
                        evictedCapacity.incrementAndGet()
                    }
                }
                origins.clear()
                count = 0
            } else {
                pruneExpiredAndStaleLocked(now, toClose)
            }
            poolEmpty = (count == 0)
        }
        closeAllQuietly(toClose)
        return toClose.size
    }

    fun clear(): Int = trim(aggressive = true)

    fun startReaper(scope: CoroutineScope) {
        if (reaperJob?.isActive == true) return
        reaperJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (totalCount() == 0) {
                    reaperWakeChannel.receive()
                    continue
                }
                delay(reaperIntervalMs)
                if (totalCount() > 0) {
                    trim(aggressive = false)
                }
            }
        }
    }

    fun stopReaper() {
        reaperJob?.cancel()
        reaperJob = null
    }

    fun stats(): UpstreamPoolStats = synchronized(lock) {
        UpstreamPoolStats(
            activePooled = count,
            activeOrigins = origins.size,
            maxTotal = maxTotalCap,
            maxPerOrigin = maxPerOriginCap,
            idleTtlMs = currentIdleTtlMs,
            hits = hits.get(),
            misses = misses.get(),
            released = releasedCount.get(),
            evictedExpired = evictedExpired.get(),
            evictedCapacity = evictedCapacity.get(),
            evictedStale = evictedStale.get(),
            evictedRouteChange = evictedRouteChange.get(),
            peakPooled = peakPooled.get()
        )
    }

    private fun evictLruCapacityLocked(targetMax: Int, toClose: MutableList<Socket>) {
        while (count > targetMax && origins.isNotEmpty()) {
            val lruIter = origins.entries.iterator()
            if (!lruIter.hasNext()) break
            val oldestEntry = lruIter.next()
            val q = oldestEntry.value
            if (q.isNotEmpty()) {
                toClose.add(q.removeFirst().socket)
                count = (count - 1).coerceAtLeast(0)
                evictedCapacity.incrementAndGet()
                if (q.isEmpty()) {
                    lruIter.remove()
                }
            } else {
                lruIter.remove()
            }
        }
    }

    private fun pruneExpiredAndStaleLocked(now: Long, toClose: MutableList<Socket>) {
        val mapIter = origins.entries.iterator()
        while (mapIter.hasNext()) {
            val entry = mapIter.next()
            val q = entry.value
            var size = q.size
            repeat(size) {
                val item = q.removeFirst()
                when {
                    item.expiresAtMillis <= now -> {
                        count = (count - 1).coerceAtLeast(0)
                        evictedExpired.incrementAndGet()
                        toClose.add(item.socket)
                    }
                    item.remainingRequests != null && item.remainingRequests <= 0 -> {
                        count = (count - 1).coerceAtLeast(0)
                        evictedStale.incrementAndGet()
                        toClose.add(item.socket)
                    }
                    !isSocketHealthyForPool(item.socket) -> {
                        count = (count - 1).coerceAtLeast(0)
                        evictedStale.incrementAndGet()
                        toClose.add(item.socket)
                    }
                    else -> q.addLast(item)
                }
            }
            if (q.isEmpty()) {
                mapIter.remove()
            }
        }
    }

    private fun isSocketHealthyForPool(socket: Socket): Boolean {
        if (socket.isClosed || !socket.isConnected || socket.isInputShutdown || socket.isOutputShutdown) {
            return false
        }
        val ch = socket.channel
        if (ch != null && !ch.isBlocking) {
            // Parked non-blocking SocketChannel is actively monitored by NioSocketReactor for FIN/dirty bytes
            return ch.isOpen
        }
        return runCatching { socket.getInputStream().available() == 0 }.getOrDefault(false)
    }

    private fun closeAllQuietly(sockets: List<Socket>) {
        for (sock in sockets) {
            sock.channel?.let { NioSocketReactor.shared.dropIdleWatchQuietly(it) }
            runCatching { sock.close() }
        }
    }
}
