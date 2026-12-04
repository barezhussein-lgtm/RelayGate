package com.example.network

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Reusable lock-free bounded Object Pool for high-frequency network allocations.
 * Enforces a hard upper bound on retained idle objects via CAS counters to keep
 * steady-state heap usage flat and minimize ART GC pauses during heavy transfers.
 */
class ObjectPool<T : Any>(
    val maxPoolSize: Int,
    private val factory: () -> T,
    private val reset: (T) -> Unit = {}
) {
    private val queue = ConcurrentLinkedQueue<T>()
    private val idleCount = AtomicInteger(0)
    private val inUseCount = AtomicInteger(0)
    private val totalAcquires = AtomicLong(0L)
    private val poolHits = AtomicLong(0L)

    data class Metrics(
        val available: Int,
        val inUse: Int,
        val cap: Int,
        val totalAcquires: Long,
        val poolHits: Long,
        val hitRatePercent: Int
    )

    fun acquire(): T {
        totalAcquires.incrementAndGet()
        inUseCount.incrementAndGet()
        val pooled = queue.poll()
        if (pooled != null) {
            idleCount.updateAndGet { (it - 1).coerceAtLeast(0) }
            poolHits.incrementAndGet()
            return pooled
        }
        return factory()
    }

    fun release(instance: T) {
        inUseCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        reset(instance)
        while (true) {
            val current = idleCount.get()
            if (current >= maxPoolSize) {
                return // Drop excess object gracefully for GC
            }
            if (idleCount.compareAndSet(current, current + 1)) {
                queue.offer(instance)
                return
            }
        }
    }

    inline fun <R> borrow(block: (T) -> R): R {
        val obj = acquire()
        return try {
            block(obj)
        } finally {
            release(obj)
        }
    }

    fun trimTo(targetMax: Int = 0): Int {
        val clampedTarget = targetMax.coerceAtLeast(0)
        var evicted = 0
        while (idleCount.get() > clampedTarget) {
            if (queue.poll() == null) break
            idleCount.updateAndGet { (it - 1).coerceAtLeast(0) }
            evicted++
        }
        return evicted
    }

    fun metrics(): Metrics {
        val acquires = totalAcquires.get()
        val hits = poolHits.get()
        val hitPct = if (acquires > 0L) ((hits * 100L) / acquires).toInt().coerceIn(0, 100) else 0
        return Metrics(
            available = idleCount.get().coerceAtLeast(0),
            inUse = inUseCount.get().coerceAtLeast(0),
            cap = maxPoolSize,
            totalAcquires = acquires,
            poolHits = hits,
            hitRatePercent = hitPct
        )
    }
}

enum class BufferSizeClass(val byteSize: Int, val maxPooledCount: Int) {
    PACKET_4KB(byteSize = 4 * 1024, maxPooledCount = 256),
    HEADER_8KB(byteSize = 8 * 1024, maxPooledCount = 64),
    RELAY_16KB(byteSize = 16 * 1024, maxPooledCount = 128),
    BULK_64KB(byteSize = 64 * 1024, maxPooledCount = 96)
}

/**
 * AutoCloseable lease handle wrapping a pooled [ByteArray].
 * Guards against double-release via an atomic flag so pool counters never drift.
 */
class PooledByteBuffer internal constructor(
    val array: ByteArray,
    val sizeClass: BufferSizeClass,
    private val releaseAction: (ByteArray) -> Unit
) : AutoCloseable {
    private val released = AtomicBoolean(false)

    val capacity: Int get() = array.size

    override fun close() {
        if (released.compareAndSet(false, true)) {
            releaseAction(array)
        }
    }
}

/**
 * Shared tiered ByteArray Object Pool backing RelayGate's TCP stream relays,
 * HTTP/HTTPS header parser, SOCKS5 control frames, DoH DNS packets, and high-speed bulk flows.
 */
object RelayBufferPool {

    const val BULK_BUFFER_BYTES = 64 * 1024  // 64 KB bulk throughput slab (Max Throughput profile)
    const val BUFFER_SIZE_BYTES = 16 * 1024  // 16 KB primary interactive/stream slab
    const val HEADER_BUFFER_BYTES = 8 * 1024 // 8 KB HTTP/header scratch slab
    const val PACKET_BUFFER_BYTES = 4 * 1024 // 4 KB DNS / control packet slab
    const val MAX_POOLED_BUFFERS = 128       // Ceiling for 16 KB primary relay tier

    private val bulkPool = ObjectPool(
        maxPoolSize = BufferSizeClass.BULK_64KB.maxPooledCount,
        factory = { ByteArray(BufferSizeClass.BULK_64KB.byteSize) }
    )
    private val relayPool = ObjectPool(
        maxPoolSize = BufferSizeClass.RELAY_16KB.maxPooledCount,
        factory = { ByteArray(BufferSizeClass.RELAY_16KB.byteSize) }
    )
    private val headerPool = ObjectPool(
        maxPoolSize = BufferSizeClass.HEADER_8KB.maxPooledCount,
        factory = { ByteArray(BufferSizeClass.HEADER_8KB.byteSize) }
    )
    private val packetPool = ObjectPool(
        maxPoolSize = BufferSizeClass.PACKET_4KB.maxPooledCount,
        factory = { ByteArray(BufferSizeClass.PACKET_4KB.byteSize) }
    )

    data class PoolStats(
        val available: Int,
        val inUse: Int,
        val cap: Int,
        val hitRatePercent: Int,
        val headerAvailable: Int = 0,
        val packetAvailable: Int = 0,
        val bulkAvailable: Int = 0,
        val totalInUseBytes: Long = 0L
    )

    fun borrowBulkBuffer(): PooledByteBuffer = PooledByteBuffer(
        array = bulkPool.acquire(),
        sizeClass = BufferSizeClass.BULK_64KB,
        releaseAction = { bulkPool.release(it) }
    )

    fun borrowRelayBuffer(): PooledByteBuffer = PooledByteBuffer(
        array = relayPool.acquire(),
        sizeClass = BufferSizeClass.RELAY_16KB,
        releaseAction = { relayPool.release(it) }
    )

    fun borrowHeaderBuffer(): PooledByteBuffer = PooledByteBuffer(
        array = headerPool.acquire(),
        sizeClass = BufferSizeClass.HEADER_8KB,
        releaseAction = { headerPool.release(it) }
    )

    fun borrowPacketBuffer(): PooledByteBuffer = PooledByteBuffer(
        array = packetPool.acquire(),
        sizeClass = BufferSizeClass.PACKET_4KB,
        releaseAction = { packetPool.release(it) }
    )

    // Backward-compatible direct ByteArray rent/release for 16 KB primary relay slabs
    fun rent(): ByteArray = relayPool.acquire()

    fun release(buffer: ByteArray) {
        when (buffer.size) {
            BULK_BUFFER_BYTES -> bulkPool.release(buffer)
            BUFFER_SIZE_BYTES -> relayPool.release(buffer)
            HEADER_BUFFER_BYTES -> headerPool.release(buffer)
            PACKET_BUFFER_BYTES -> packetPool.release(buffer)
        }
    }

    /**
     * Releases idle cached buffers across all object pool tiers (called automatically on OS
     * onTrimMemory or manually via Optimize RAM).
     */
    fun trimTo(targetMax: Int = 0): Int {
        val clamped = targetMax.coerceAtLeast(0)
        val subTierTarget = (clamped / 2).coerceAtLeast(0)
        val bulkTarget = (clamped / 2).coerceAtLeast(0)
        return bulkPool.trimTo(bulkTarget) +
            relayPool.trimTo(clamped) +
            headerPool.trimTo(subTierTarget) +
            packetPool.trimTo(subTierTarget)
    }

    fun stats(): PoolStats {
        val b = bulkPool.metrics()
        val r = relayPool.metrics()
        val h = headerPool.metrics()
        val p = packetPool.metrics()
        val totalAcquires = b.totalAcquires + r.totalAcquires + h.totalAcquires + p.totalAcquires
        val totalHits = b.poolHits + r.poolHits + h.poolHits + p.poolHits
        val combinedHitPct = if (totalAcquires > 0L) {
            ((totalHits * 100L) / totalAcquires).toInt().coerceIn(0, 100)
        } else {
            0
        }
        val activeBytes = (b.inUse.toLong() * BULK_BUFFER_BYTES) +
            (r.inUse.toLong() * BUFFER_SIZE_BYTES) +
            (h.inUse.toLong() * HEADER_BUFFER_BYTES) +
            (p.inUse.toLong() * PACKET_BUFFER_BYTES)
        return PoolStats(
            available = r.available,
            inUse = r.inUse + b.inUse,
            cap = r.cap + b.cap,
            hitRatePercent = combinedHitPct,
            headerAvailable = h.available,
            packetAvailable = p.available,
            bulkAvailable = b.available,
            totalInUseBytes = activeBytes
        )
    }
}
