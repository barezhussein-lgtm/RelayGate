package com.example.network

import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class DirectBufferSizeClass(val byteSize: Int, val maxPooledCount: Int) {
    CONTROL_4KB(byteSize = 4 * 1024, maxPooledCount = 64),
    RELAY_16KB(byteSize = 16 * 1024, maxPooledCount = 96),
    BULK_64KB(byteSize = 64 * 1024, maxPooledCount = 48)
}

/**
 * AutoCloseable lease wrapping a pooled direct [ByteBuffer] for NIO [java.nio.channels.SocketChannel]
 * I/O. Prevents double-release via an atomic guard so pool counters remain exact even under concurrent teardown.
 */
class PooledDirectBuffer internal constructor(
    val buffer: ByteBuffer,
    val sizeClass: DirectBufferSizeClass,
    private val releaseAction: (ByteBuffer) -> Unit
) : AutoCloseable {
    private val released = AtomicBoolean(false)

    val capacity: Int get() = buffer.capacity()

    fun isReleased(): Boolean = released.get()

    override fun close() {
        if (released.compareAndSet(false, true)) {
            releaseAction(buffer)
        }
    }
}

/**
 * Bounded, lock-free off-heap [ByteBuffer.allocateDirect] pool for NIO selector data planes.
 * Keeping channel buffers off-heap eliminates Android `IOUtil` temporary direct-buffer copies
 * on every read/write syscall and keeps ART GC overhead near zero at high throughput.
 */
object DirectBufferPool {

    private class DirectTier(val sizeClass: DirectBufferSizeClass) {
        private val queue = ConcurrentLinkedQueue<ByteBuffer>()
        private val idleCount = AtomicInteger(0)
        private val inUseCount = AtomicInteger(0)
        private val totalAcquires = AtomicLong(0L)
        private val poolHits = AtomicLong(0L)

        fun acquire(): ByteBuffer {
            totalAcquires.incrementAndGet()
            inUseCount.incrementAndGet()
            val pooled = queue.poll()
            if (pooled != null) {
                idleCount.updateAndGet { (it - 1).coerceAtLeast(0) }
                poolHits.incrementAndGet()
                pooled.clear()
                return pooled
            }
            return ByteBuffer.allocateDirect(sizeClass.byteSize)
        }

        fun release(buf: ByteBuffer) {
            inUseCount.updateAndGet { (it - 1).coerceAtLeast(0) }
            buf.clear()
            while (true) {
                val cur = idleCount.get()
                if (cur >= sizeClass.maxPooledCount) return
                if (idleCount.compareAndSet(cur, cur + 1)) {
                    queue.offer(buf)
                    return
                }
            }
        }

        fun trimTo(targetMax: Int): Int {
            val safeTarget = targetMax.coerceAtLeast(0)
            var evicted = 0
            while (idleCount.get() > safeTarget) {
                if (queue.poll() == null) break
                idleCount.updateAndGet { (it - 1).coerceAtLeast(0) }
                evicted++
            }
            return evicted
        }

        fun snapshot(): TierSnapshot = TierSnapshot(
            available = idleCount.get().coerceAtLeast(0),
            inUse = inUseCount.get().coerceAtLeast(0),
            acquires = totalAcquires.get(),
            hits = poolHits.get(),
            byteSize = sizeClass.byteSize
        )
    }

    private data class TierSnapshot(
        val available: Int,
        val inUse: Int,
        val acquires: Long,
        val hits: Long,
        val byteSize: Int
    )

    data class DirectPoolStats(
        val totalAvailable: Int,
        val totalInUse: Int,
        val hitRatePercent: Int,
        val inUseBytes: Long,
        val idleBytes: Long
    )

    private val controlTier = DirectTier(DirectBufferSizeClass.CONTROL_4KB)
    private val relayTier = DirectTier(DirectBufferSizeClass.RELAY_16KB)
    private val bulkTier = DirectTier(DirectBufferSizeClass.BULK_64KB)

    fun borrowControl(): PooledDirectBuffer = PooledDirectBuffer(
        buffer = controlTier.acquire(),
        sizeClass = DirectBufferSizeClass.CONTROL_4KB,
        releaseAction = { controlTier.release(it) }
    )

    fun borrowRelay(): PooledDirectBuffer = PooledDirectBuffer(
        buffer = relayTier.acquire(),
        sizeClass = DirectBufferSizeClass.RELAY_16KB,
        releaseAction = { relayTier.release(it) }
    )

    fun borrowBulk(): PooledDirectBuffer = PooledDirectBuffer(
        buffer = bulkTier.acquire(),
        sizeClass = DirectBufferSizeClass.BULK_64KB,
        releaseAction = { bulkTier.release(it) }
    )

    fun trimTo(targetMax: Int = 0): Int {
        val clamped = targetMax.coerceAtLeast(0)
        return controlTier.trimTo(clamped / 2) +
            relayTier.trimTo(clamped) +
            bulkTier.trimTo(clamped / 2)
    }

    fun stats(): DirectPoolStats {
        val c = controlTier.snapshot()
        val r = relayTier.snapshot()
        val b = bulkTier.snapshot()
        val acquires = c.acquires + r.acquires + b.acquires
        val hits = c.hits + r.hits + b.hits
        val pct = if (acquires > 0L) ((hits * 100L) / acquires).toInt().coerceIn(0, 100) else 0
        val inUseBytes = c.inUse.toLong() * c.byteSize +
            r.inUse.toLong() * r.byteSize +
            b.inUse.toLong() * b.byteSize
        val idleBytes = c.available.toLong() * c.byteSize +
            r.available.toLong() * r.byteSize +
            b.available.toLong() * b.byteSize
        return DirectPoolStats(
            totalAvailable = c.available + r.available + b.available,
            totalInUse = c.inUse + r.inUse + b.inUse,
            hitRatePercent = pct,
            inUseBytes = inUseBytes,
            idleBytes = idleBytes
        )
    }
}
