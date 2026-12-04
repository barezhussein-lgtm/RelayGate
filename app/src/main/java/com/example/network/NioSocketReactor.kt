package com.example.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-worker NIO [Selector] event-loop reactor for zero-thread-per-socket TCP splicing.
 *
 * Replaces paired blocking `relayBidirectional` reader/writer threads on HTTP CONNECT, SOCKS5,
 * WebSocket upgrades, and Client Mode's local HTTP loopback forwarder with a small pool of
 * non-blocking `epoll`-backed selector workers and off-heap [DirectBufferPool] slabs:
 * - Direct-write fast path writes immediately without touching queues when the peer socket is writable.
 * - High/low queue watermarks disarm/re-arm `OP_READ` automatically to prevent buffer bloat or OOM.
 * - Zero idle wakeups: `selector.select()` blocks indefinitely when no sessions are registered.
 */
class NioSocketReactor(
    workerCount: Int = DEFAULT_WORKERS
) {
    companion object {
        const val DEFAULT_WORKERS = 2
        private const val HIGH_WATERMARK_BYTES = 256 * 1024
        private const val LOW_WATERMARK_BYTES = 64 * 1024
        private const val BULK_PROMOTION_THRESHOLD_BYTES = 64 * 1024L
        private const val MAX_READS_PER_TURN = 4
        private const val DEFAULT_IDLE_TIMEOUT_MS = 120_000L
        private const val IDLE_SWEEP_INTERVAL_MS = 5_000L

        val shared: NioSocketReactor by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            NioSocketReactor()
        }
    }

    private class EndpointState(
        val channel: SocketChannel
    ) {
        val writeQueue = ArrayDeque<PooledDirectBuffer>()
        var queuedWriteBytes: Int = 0
        var eofRead: Boolean = false
        var outShutdown: Boolean = false
        var readPausedByPeer: Boolean = false
        var bytesReadTotal: Long = 0L
        var key: SelectionKey? = null
    }

    private class SpliceSession(
        val client: EndpointState,
        val remote: EndpointState,
        val qosHandle: FairQosScheduler.ClientQosHandle,
        val byteRecorder: GatewayTelemetryStore.ClientByteRecorder?,
        val onTrafficBytes: ((up: Long, down: Long) -> Unit)?,
        val closeClientOnRemoteEof: Boolean,
        val idleTimeoutMs: Long,
        val completion: CompletableDeferred<Unit>,
        val onClosed: () -> Unit
    ) {
        var lastActivityMs: Long = System.currentTimeMillis()
        val closedFlag = AtomicBoolean(false)
    }

    private class IdleWatchEntry(
        val channel: SocketChannel,
        val onStale: () -> Unit,
        var key: SelectionKey? = null
    )

    private inner class ReactorWorker(private val index: Int) {
        private val pendingTasks = ConcurrentLinkedQueue<() -> Unit>()
        private val sessions = HashSet<SpliceSession>()
        private val idleWatches = HashMap<SocketChannel, IdleWatchEntry>()
        private val idleProbeBuf = ByteBuffer.allocate(1)
        private val started = AtomicBoolean(false)
        @Volatile
        private var running = true
        @Volatile
        private var selectorRef: Selector? = null
        private val startLock = Any()

        fun ensureStarted(): Selector {
            selectorRef?.let { if (running && it.isOpen) return it }
            synchronized(startLock) {
                selectorRef?.let { if (running && it.isOpen) return it }
                running = true
                val selector = Selector.open()
                selectorRef = selector
                if (started.compareAndSet(false, true)) {
                    Thread({ runEventLoop(selector) }, "RelayGate-NioReactor-$index").apply {
                        isDaemon = true
                        start()
                    }
                }
                return selector
            }
        }

        fun post(task: () -> Unit) {
            val selector = ensureStarted()
            pendingTasks.offer(task)
            selector.wakeup()
        }

        fun sessionCount(): Int = sessions.size

        fun shutdown() {
            running = false
            selectorRef?.wakeup()
        }

        private fun runEventLoop(selector: Selector) {
            var lastIdleSweepMs = System.currentTimeMillis()
            try {
                while (running) {
                    drainPendingTasks(selector)
                    if (!running) break

                    // Block indefinitely when idle (zero periodic wakeups / zero CPU draw);
                    // wake every 5s only while active sessions exist for idle timeout sweeps.
                    val timeoutMs = if (sessions.isEmpty()) 0L else IDLE_SWEEP_INTERVAL_MS
                    selector.select(timeoutMs)

                    drainPendingTasks(selector)
                    if (!running) break

                    val nowMs = System.currentTimeMillis()
                    val selected = selector.selectedKeys()
                    if (selected.isNotEmpty()) {
                        val iter = selected.iterator()
                        while (iter.hasNext()) {
                            val key = iter.next()
                            iter.remove()
                            if (!key.isValid) continue
                            when (val attachment = key.attachment()) {
                                is SpliceSession -> {
                                    if (!attachment.closedFlag.get()) {
                                        dispatchKey(key, attachment, nowMs)
                                    }
                                }
                                is IdleWatchEntry -> {
                                    handleIdleWatchReadable(key, attachment)
                                }
                            }
                        }
                    }

                    if (sessions.isNotEmpty() && nowMs - lastIdleSweepMs >= IDLE_SWEEP_INTERVAL_MS) {
                        lastIdleSweepMs = nowMs
                        sweepIdleSessions(nowMs)
                    }
                }
            } catch (_: Exception) {
                // Selector shut down
            } finally {
                val activeSnapshot = sessions.toList()
                for (session in activeSnapshot) {
                    closeSession(session)
                }
                sessions.clear()
                for (watch in idleWatches.values) {
                    runCatching { watch.key?.cancel() }
                    runCatching { watch.channel.close() }
                }
                idleWatches.clear()
                while (true) {
                    val pending = pendingTasks.poll() ?: break
                    runCatching { pending() }
                }
                runCatching { selector.close() }
                selectorRef = null
                started.set(false)
            }
        }

        fun registerIdleWatch(selector: Selector, entry: IdleWatchEntry) {
            if (!running || !entry.channel.isOpen) {
                runCatching { entry.channel.close() }
                entry.onStale()
                return
            }
            try {
                entry.channel.configureBlocking(false)
                val key = entry.channel.register(selector, SelectionKey.OP_READ, entry)
                entry.key = key
                idleWatches[entry.channel] = entry
            } catch (_: Exception) {
                idleWatches.remove(entry.channel)
                runCatching { entry.channel.close() }
                entry.onStale()
            }
        }

        fun unwatchIdleChannel(selector: Selector, channel: SocketChannel): Boolean {
            val existing = idleWatches.remove(channel) ?: return false
            runCatching { existing.key?.cancel() }
            existing.key = null
            runCatching { selector.selectNow() }
            val restored = runCatching {
                if (!channel.isOpen) return@runCatching false
                channel.configureBlocking(true)
                true
            }.getOrDefault(false)
            if (!restored) {
                runCatching { channel.close() }
            }
            return restored
        }

        fun dropIdleWatch(selector: Selector, channel: SocketChannel) {
            val existing = idleWatches.remove(channel) ?: return
            runCatching { existing.key?.cancel() }
            existing.key = null
            runCatching { selector.selectNow() }
        }

        private fun handleIdleWatchReadable(key: SelectionKey, entry: IdleWatchEntry) {
            idleWatches.remove(entry.channel)
            runCatching { key.cancel() }
            entry.key = null
            // Any event on an idle HTTP Keep-Alive socket means either FIN/RST (-1) or unexpected
            // unsolicited server data (>0) -> evict immediately so callers never hit stale connections.
            idleProbeBuf.clear()
            runCatching { entry.channel.read(idleProbeBuf) }
            runCatching { entry.channel.close() }
            runCatching { entry.onStale() }
        }

        private fun drainPendingTasks(selector: Selector) {
            while (true) {
                val task = pendingTasks.poll() ?: break
                runCatching { task() }
            }
        }

        fun registerSession(
            selector: Selector,
            session: SpliceSession,
            initialClientBytes: ByteArray?,
            initialRemoteBytes: ByteArray?
        ) {
            if (!running || session.completion.isCancelled || session.closedFlag.get()) {
                closeChannelsQuietly(session.client.channel, session.remote.channel)
                if (!session.completion.isCompleted) session.completion.complete(Unit)
                session.onClosed()
                return
            }
            try {
                session.client.channel.configureBlocking(false)
                session.remote.channel.configureBlocking(false)

                val clientKey = session.client.channel.register(selector, SelectionKey.OP_READ, session)
                val remoteKey = session.remote.channel.register(selector, SelectionKey.OP_READ, session)
                session.client.key = clientKey
                session.remote.key = remoteKey

                enqueueInitialBytes(
                    bytes = initialClientBytes,
                    target = session.remote,
                    recorder = session.byteRecorder,
                    isUploadFromClient = true,
                    onTrafficBytes = session.onTrafficBytes
                )
                enqueueInitialBytes(
                    bytes = initialRemoteBytes,
                    target = session.client,
                    recorder = session.byteRecorder,
                    isUploadFromClient = false,
                    onTrafficBytes = session.onTrafficBytes
                )

                sessions.add(session)
                totalSessionsStarted.incrementAndGet()

                // Flush pre-buffered bytes immediately if send socket is already writable
                if (session.remote.writeQueue.isNotEmpty()) {
                    setInterestOp(remoteKey, SelectionKey.OP_WRITE, enable = true)
                    drainWriteQueue(session.remote, session.client, session, System.currentTimeMillis())
                }
                if (session.client.writeQueue.isNotEmpty() && !session.closedFlag.get()) {
                    setInterestOp(clientKey, SelectionKey.OP_WRITE, enable = true)
                    drainWriteQueue(session.client, session.remote, session, System.currentTimeMillis())
                }
            } catch (_: Exception) {
                closeSession(session)
            }
        }

        private fun enqueueInitialBytes(
            bytes: ByteArray?,
            target: EndpointState,
            recorder: GatewayTelemetryStore.ClientByteRecorder?,
            isUploadFromClient: Boolean,
            onTrafficBytes: ((up: Long, down: Long) -> Unit)?
        ) {
            if (bytes == null || bytes.isEmpty()) return
            var offset = 0
            while (offset < bytes.size) {
                val remaining = bytes.size - offset
                val lease = when {
                    remaining <= DirectBufferSizeClass.CONTROL_4KB.byteSize -> DirectBufferPool.borrowControl()
                    remaining <= DirectBufferSizeClass.RELAY_16KB.byteSize -> DirectBufferPool.borrowRelay()
                    else -> DirectBufferPool.borrowBulk()
                }
                val chunk = minOf(remaining, lease.capacity)
                lease.buffer.put(bytes, offset, chunk)
                lease.buffer.flip()
                target.writeQueue.addLast(lease)
                target.queuedWriteBytes += chunk
                offset += chunk
            }
            if (isUploadFromClient) {
                recorder?.record(upBytes = bytes.size.toLong(), downBytes = 0L)
                onTrafficBytes?.invoke(bytes.size.toLong(), 0L)
            } else {
                recorder?.record(upBytes = 0L, downBytes = bytes.size.toLong())
                onTrafficBytes?.invoke(0L, bytes.size.toLong())
            }
        }

        private fun dispatchKey(key: SelectionKey, session: SpliceSession, nowMs: Long) {
            val isClientKey = (key === session.client.key)
            val source = if (isClientKey) session.client else session.remote
            val peer = if (isClientKey) session.remote else session.client
            try {
                val ops = key.readyOps()
                if ((ops and SelectionKey.OP_WRITE) != 0 && !session.closedFlag.get()) {
                    drainWriteQueue(source, peer, session, nowMs)
                }
                if ((ops and SelectionKey.OP_READ) != 0 && !session.closedFlag.get() && key.isValid) {
                    handleReadable(source, peer, isUploadFromClient = isClientKey, session = session, nowMs = nowMs)
                }
            } catch (_: Exception) {
                closeSession(session)
            }
        }

        private fun handleReadable(
            source: EndpointState,
            peer: EndpointState,
            isUploadFromClient: Boolean,
            session: SpliceSession,
            nowMs: Long
        ) {
            if (peer.queuedWriteBytes >= HIGH_WATERMARK_BYTES) {
                source.readPausedByPeer = true
                setInterestOp(source.key, SelectionKey.OP_READ, enable = false)
                return
            }

            val allowBulk = SocketRelayEngine.isBulk64KbEnabled()
            for (turn in 0 until MAX_READS_PER_TURN) {
                if (session.closedFlag.get() || peer.queuedWriteBytes >= HIGH_WATERMARK_BYTES) {
                    if (peer.queuedWriteBytes >= HIGH_WATERMARK_BYTES) {
                        source.readPausedByPeer = true
                        setInterestOp(source.key, SelectionKey.OP_READ, enable = false)
                    }
                    break
                }

                val lease = if (allowBulk && source.bytesReadTotal >= BULK_PROMOTION_THRESHOLD_BYTES) {
                    DirectBufferPool.borrowBulk()
                } else {
                    DirectBufferPool.borrowRelay()
                }
                val buf = lease.buffer
                var handedToQueue = false
                try {
                    val qosDecision = FairQosScheduler.evaluateBeforeRead(
                        handle = session.qosHandle,
                        streamTotalBytes = source.bytesReadTotal,
                        lastChunkBytes = if (turn == 0) 0 else buf.capacity(),
                        requestedChunkBytes = buf.capacity()
                    )
                    val allowedCap = qosDecision.allowedChunkBytes.coerceIn(1024, buf.capacity())
                    buf.limit(allowedCap)

                    val readBytes = source.channel.read(buf)
                    if (readBytes < 0) {
                        source.eofRead = true
                        setInterestOp(source.key, SelectionKey.OP_READ, enable = false)
                        if (peer.writeQueue.isEmpty() && !peer.outShutdown) {
                            finishOutputHalfClose(peer, session)
                        }
                        break
                    }
                    if (readBytes == 0) {
                        break
                    }

                    source.bytesReadTotal += readBytes.toLong()
                    session.lastActivityMs = nowMs
                    FairQosScheduler.onBytesTransferred(session.qosHandle, readBytes)
                    if (isUploadFromClient) {
                        session.byteRecorder?.record(upBytes = readBytes.toLong(), downBytes = 0L)
                        session.onTrafficBytes?.invoke(readBytes.toLong(), 0L)
                    } else {
                        session.byteRecorder?.record(upBytes = 0L, downBytes = readBytes.toLong())
                        session.onTrafficBytes?.invoke(0L, readBytes.toLong())
                    }

                    buf.flip()
                    // Fast path: write straight into kernel socket buffer if no queued backlog
                    if (peer.writeQueue.isEmpty() && !peer.outShutdown) {
                        val written = peer.channel.write(buf)
                        if (!buf.hasRemaining()) {
                            // Completed synchronously in 1 syscall -> lease returned in finally!
                            if (readBytes < allowedCap) break
                            continue
                        }
                        if (written > 0) {
                            session.lastActivityMs = nowMs
                        }
                    }

                    // Partial write or non-empty queue: enqueue remaining slice and arm OP_WRITE
                    if (!peer.outShutdown) {
                        peer.writeQueue.addLast(lease)
                        peer.queuedWriteBytes += buf.remaining()
                        handedToQueue = true
                        setInterestOp(peer.key, SelectionKey.OP_WRITE, enable = true)
                        if (peer.queuedWriteBytes >= HIGH_WATERMARK_BYTES) {
                            source.readPausedByPeer = true
                            setInterestOp(source.key, SelectionKey.OP_READ, enable = false)
                            break
                        }
                    }
                    if (readBytes < allowedCap) break
                } finally {
                    if (!handedToQueue) {
                        lease.close()
                    }
                }
            }
        }

        private fun drainWriteQueue(
            target: EndpointState,
            source: EndpointState,
            session: SpliceSession,
            nowMs: Long
        ) {
            while (target.writeQueue.isNotEmpty()) {
                val head = target.writeQueue.peekFirst() ?: break
                val buf = head.buffer
                val written = target.channel.write(buf)
                if (written > 0) {
                    session.lastActivityMs = nowMs
                    target.queuedWriteBytes = (target.queuedWriteBytes - written).coerceAtLeast(0)
                }
                if (buf.hasRemaining()) {
                    // Kernel send buffer full; stay armed on OP_WRITE
                    break
                }
                target.writeQueue.removeFirst()
                head.close()
            }

            if (target.writeQueue.isEmpty()) {
                target.queuedWriteBytes = 0
                setInterestOp(target.key, SelectionKey.OP_WRITE, enable = false)
                if (source.readPausedByPeer && !source.eofRead && !target.outShutdown) {
                    source.readPausedByPeer = false
                    setInterestOp(source.key, SelectionKey.OP_READ, enable = true)
                }
                if (source.eofRead && !target.outShutdown) {
                    finishOutputHalfClose(target, session)
                }
            } else if (target.queuedWriteBytes <= LOW_WATERMARK_BYTES &&
                source.readPausedByPeer &&
                !source.eofRead &&
                !target.outShutdown
            ) {
                source.readPausedByPeer = false
                setInterestOp(source.key, SelectionKey.OP_READ, enable = true)
            }
        }

        private fun finishOutputHalfClose(target: EndpointState, session: SpliceSession) {
            if (target.outShutdown) return
            target.outShutdown = true
            runCatching {
                if (target.channel.isOpen) {
                    target.channel.socket().shutdownOutput()
                }
            }
            if (session.closeClientOnRemoteEof && target === session.client) {
                closeSession(session)
                return
            }
            if (session.client.outShutdown && session.remote.outShutdown) {
                closeSession(session)
            }
        }

        private fun sweepIdleSessions(nowMs: Long) {
            val expired = sessions.filter { nowMs - it.lastActivityMs >= it.idleTimeoutMs }
            for (session in expired) {
                closeSession(session)
            }
        }

        fun closeSession(session: SpliceSession) {
            if (!session.closedFlag.compareAndSet(false, true)) return
            sessions.remove(session)
            runCatching { session.client.key?.cancel() }
            runCatching { session.remote.key?.cancel() }
            session.client.key = null
            session.remote.key = null

            while (session.client.writeQueue.isNotEmpty()) {
                session.client.writeQueue.removeFirst().close()
            }
            while (session.remote.writeQueue.isNotEmpty()) {
                session.remote.writeQueue.removeFirst().close()
            }
            session.client.queuedWriteBytes = 0
            session.remote.queuedWriteBytes = 0

            closeChannelsQuietly(session.client.channel, session.remote.channel)
            if (!session.completion.isCompleted) {
                session.completion.complete(Unit)
            }
            runCatching { session.onClosed() }
        }

        private fun setInterestOp(key: SelectionKey?, op: Int, enable: Boolean) {
            if (key == null || !key.isValid) return
            val current = key.interestOps()
            val updated = if (enable) (current or op) else (current and op.inv())
            if (updated != current) {
                key.interestOps(updated)
            }
        }
    }

    private val workers = Array(workerCount.coerceIn(1, 4)) { ReactorWorker(it) }
    private val nextWorkerIdx = AtomicInteger(0)
    private val totalSessionsStarted = AtomicLong(0L)

    fun activeSessionCount(): Int = workers.sumOf { it.sessionCount() }

    fun totalSessionsStarted(): Long = totalSessionsStarted.get()

    /**
     * Registers [clientChannel] and [remoteChannel] on an NIO selector worker and suspends until the
     * bidirectional relay completes (both sides closed/half-closed, error, or coroutine cancellation).
     */
    suspend fun spliceSuspended(
        clientChannel: SocketChannel,
        remoteChannel: SocketChannel,
        clientIp: String,
        recordTelemetry: Boolean = true,
        closeClientOnRemoteEof: Boolean = false,
        initialClientBytes: ByteArray? = null,
        initialRemoteBytes: ByteArray? = null,
        idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
        onTrafficBytes: ((up: Long, down: Long) -> Unit)? = null
    ) {
        val completion = CompletableDeferred<Unit>()
        val worker = workers[(nextWorkerIdx.getAndIncrement() and Int.MAX_VALUE) % workers.size]
        val qosHandle = FairQosScheduler.resolveClientHandle(clientIp)
        val byteRecorder = if (recordTelemetry) {
            GatewayTelemetryStore.resolveByteRecorder(clientIp)
        } else {
            null
        }

        val session = SpliceSession(
            client = EndpointState(clientChannel),
            remote = EndpointState(remoteChannel),
            qosHandle = qosHandle,
            byteRecorder = byteRecorder,
            onTrafficBytes = onTrafficBytes,
            closeClientOnRemoteEof = closeClientOnRemoteEof,
            idleTimeoutMs = idleTimeoutMs,
            completion = completion,
            onClosed = { MemoryHealthMonitor.onSocketClosed() }
        )

        MemoryHealthMonitor.onSocketOpened()
        try {
            val selector = worker.ensureStarted()
            worker.post {
                worker.registerSession(
                    selector = selector,
                    session = session,
                    initialClientBytes = initialClientBytes,
                    initialRemoteBytes = initialRemoteBytes
                )
            }
            completion.await()
        } catch (ce: CancellationException) {
            worker.post { worker.closeSession(session) }
            throw ce
        } catch (e: IOException) {
            worker.post { worker.closeSession(session) }
            throw e
        }
    }

    private val watchedIdleChannels = ConcurrentHashMap.newKeySet<SocketChannel>()

    fun watchIdleChannel(channel: SocketChannel, onStale: () -> Unit): Boolean {
        if (!channel.isOpen) return false
        val worker = workers[(System.identityHashCode(channel) and Int.MAX_VALUE) % workers.size]
        watchedIdleChannels.add(channel)
        return try {
            val selector = worker.ensureStarted()
            val entry = IdleWatchEntry(channel, onStale = {
                watchedIdleChannels.remove(channel)
                onStale()
            })
            worker.post { worker.registerIdleWatch(selector, entry) }
            true
        } catch (_: Exception) {
            watchedIdleChannels.remove(channel)
            false
        }
    }

    fun unwatchIdleChannelBlocking(channel: SocketChannel, timeoutMs: Long = 250L): Boolean {
        if (!watchedIdleChannels.remove(channel)) {
            return channel.isOpen
        }
        val worker = workers[(System.identityHashCode(channel) and Int.MAX_VALUE) % workers.size]
        val latch = CountDownLatch(1)
        var healthy = false
        try {
            val selector = worker.ensureStarted()
            worker.post {
                healthy = worker.unwatchIdleChannel(selector, channel)
                latch.countDown()
            }
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                return false
            }
            return healthy
        } catch (_: Exception) {
            return false
        }
    }

    fun dropIdleWatchQuietly(channel: SocketChannel) {
        if (!watchedIdleChannels.remove(channel)) return
        val worker = workers[(System.identityHashCode(channel) and Int.MAX_VALUE) % workers.size]
        runCatching {
            val selector = worker.ensureStarted()
            worker.post { worker.dropIdleWatch(selector, channel) }
        }
    }

    fun shutdown() {
        workers.forEach { it.shutdown() }
    }

    private fun closeChannelsQuietly(client: SocketChannel, remote: SocketChannel) {
        runCatching { client.close() }
        runCatching { remote.close() }
    }
}
