package com.example.network

import com.example.model.GatewayConfig
import com.example.model.ThroughputProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * High-throughput, low-latency socket tuning, RFC 8305 Happy Eyeballs multi-IP dialing,
 * adaptive bidirectional streaming engine (with automatic 16 KB -> 64 KB bulk slab promotion,
 * Fair QoS scheduling, client-isolated backpressure, and isolated relay thread pool), and
 * ad/tracker domain filtering.
 */
object SocketRelayEngine {

    private const val BULK_PROMOTION_THRESHOLD_BYTES = 64 * 1024L
    private const val INTERACTIVE_FLUSH_THRESHOLD_BYTES = 8 * 1024
    private const val HAPPY_EYEBALLS_STAGGER_MS = 250L

    data class HappyEyeballsDialResult(
        val socket: Socket,
        val connectedIp: String,
        val bypassedNonVpn: Boolean
    )

    @Volatile
    private var activeProfile: ThroughputProfile = ThroughputProfile.MAX_THROUGHPUT

    @Volatile
    private var cachedCustomDomainsSource: Set<String>? = null

    @Volatile
    private var cachedCustomDomainsTrie: DomainValueTrie<Unit>? = null

    // Built-in lightweight ad/telemetry/tracker suffix list when Ad & Tracker Shield is toggled ON
    private val defaultBlockedSuffixes = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "ads.google.com",
        "pagead2.googlesyndication.com",
        "adnxs.com",
        "adsrvr.org",
        "criteo.com",
        "outbrain.com",
        "taboola.com",
        "scorecardresearch.com",
        "quantserve.com",
        "moatads.com",
        "amazon-adsystem.com",
        "advertising.com",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "casalemedia.com",
        "flurry.com",
        "branch.io",
        "adjust.com",
        "appsflyer.com",
        "hotjar.com",
        "mixpanel.com",
        "segment.io",
        "amplitude.com",
        "telemetry.mozilla.org",
        "data.microsoft.com",
        "ads.tiktok.com",
        "analytics.tiktok.com",
        "pixel.facebook.com",
        "an.facebook.com"
    )

    private val defaultBlockedTrie: DomainValueTrie<Unit> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        DomainValueTrie.fromSuffixSet(defaultBlockedSuffixes)
    }

    fun configureProfile(profile: ThroughputProfile) {
        activeProfile = profile
    }

    fun isBulk64KbEnabled(): Boolean = activeProfile.enableBulk64KbSlabs

    fun currentSocketBufferBytes(): Int = activeProfile.socketBufferBytes

    /**
     * Configures a TCP socket for low latency and maximum sustained Bandwidth-Delay Product (BDP)
     * throughput across 5G / Wi-Fi 6 hotspot + VPN links.
     */
    fun tuneSocket(socket: Socket, idleTimeoutMs: Int = 60_000) {
        val bufBytes = activeProfile.socketBufferBytes
        runCatching { socket.tcpNoDelay = true }
        runCatching { socket.keepAlive = true }
        runCatching { socket.sendBufferSize = bufBytes }
        runCatching { socket.receiveBufferSize = bufBytes }
        runCatching { socket.trafficClass = 0x10 } // IPTOS_LOWDELAY
        runCatching { socket.soTimeout = idleTimeoutMs }
    }

    /**
     * Checks whether a target domain/host should be blocked by the Privacy Shield or user custom blocklist.
     */
    fun isDomainBlocked(host: String, config: GatewayConfig): Boolean {
        if (host.isBlank()) return false

        val customTrie = getCustomBlocklistTrie(config.customBlockedDomains)
        if (customTrie != null && customTrie.match(host) != null) {
            return true
        }

        if (!config.adTrackerShieldEnabled) return false
        return defaultBlockedTrie.match(host) != null
    }

    private fun getCustomBlocklistTrie(rawRules: Set<String>): DomainValueTrie<Unit>? {
        if (rawRules.isEmpty()) return null
        if (cachedCustomDomainsSource === rawRules) {
            return cachedCustomDomainsTrie
        }
        val trie = DomainValueTrie.fromSuffixSet(rawRules)
        cachedCustomDomainsTrie = trie
        cachedCustomDomainsSource = rawRules
        return trie
    }

    /**
     * RFC 8305-style staggered concurrent multi-IP TCP dialer ("Happy Eyeballs").
     *
     * If only 1 candidate is present, dials directly with zero coroutine overhead.
     * If 2+ candidates are present, launches attempt #0 immediately and staggers subsequent attempts
     * by [staggerDelayMs] (default 250 ms), returning the first socket that completes TCP handshake
     * and cleanly closing all losing/pending sockets so a blackholed CDN IP never stalls the client.
     */
    suspend fun connectHappyEyeballs(
        candidates: List<InetAddress>,
        host: String,
        port: Int,
        socketFactory: () -> Pair<Socket, Boolean>,
        idleTimeoutMs: Int = 30_000,
        singleCandidateTimeoutMs: Int = 10_000,
        multiCandidateTimeoutMs: Int = 5_000,
        staggerDelayMs: Long = HAPPY_EYEBALLS_STAGGER_MS,
        onSocketCreated: (Socket) -> Unit = {},
        onSocketClosed: (Socket) -> Unit = {}
    ): HappyEyeballsDialResult {
        require(candidates.isNotEmpty()) { "No target candidates for $host:$port" }

        if (candidates.size == 1) {
            val addr = candidates[0]
            val (sock, bypassed) = socketFactory()
            onSocketCreated(sock)
            try {
                tuneSocket(sock, idleTimeoutMs = idleTimeoutMs)
                sock.connect(InetSocketAddress(addr, port), singleCandidateTimeoutMs)
                return HappyEyeballsDialResult(
                    socket = sock,
                    connectedIp = addr.hostAddress ?: host,
                    bypassedNonVpn = bypassed
                )
            } catch (e: Exception) {
                runCatching { sock.close() }
                onSocketClosed(sock)
                throw e
            }
        }

        val limited = candidates.take(4)
        val winner = CompletableDeferred<HappyEyeballsDialResult>()
        val remaining = AtomicInteger(limited.size)
        val wonFlag = AtomicBoolean(false)
        val lastError = AtomicReference<Exception?>(null)
        val pendingSockets = ConcurrentHashMap.newKeySet<Socket>()

        return coroutineScope {
            val attemptJobs = limited.mapIndexed { index, addr ->
                launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                    if (index > 0) {
                        delay(index * staggerDelayMs)
                    }
                    if (winner.isCompleted) {
                        if (remaining.decrementAndGet() == 0 && !winner.isCompleted) {
                            winner.completeExceptionally(
                                lastError.get() ?: java.io.IOException("Unable to connect to $host:$port")
                            )
                        }
                        return@launch
                    }

                    val (sock, bypassed) = socketFactory()
                    pendingSockets.add(sock)
                    onSocketCreated(sock)
                    try {
                        tuneSocket(sock, idleTimeoutMs = idleTimeoutMs)
                        sock.connect(InetSocketAddress(addr, port), multiCandidateTimeoutMs)
                        if (wonFlag.compareAndSet(false, true)) {
                            pendingSockets.remove(sock)
                            winner.complete(
                                HappyEyeballsDialResult(
                                    socket = sock,
                                    connectedIp = addr.hostAddress ?: host,
                                    bypassedNonVpn = bypassed
                                )
                            )
                        } else {
                            // Another candidate won the race first; close this redundant socket cleanly
                            pendingSockets.remove(sock)
                            runCatching { sock.close() }
                            onSocketClosed(sock)
                        }
                    } catch (e: Exception) {
                        pendingSockets.remove(sock)
                        runCatching { sock.close() }
                        onSocketClosed(sock)
                        if (e is CancellationException) throw e
                        lastError.compareAndSet(null, e)
                    } finally {
                        if (remaining.decrementAndGet() == 0 && !winner.isCompleted) {
                            winner.completeExceptionally(
                                lastError.get() ?: java.io.IOException("Unable to connect to $host:$port")
                            )
                        }
                    }
                }
            }

            try {
                winner.await()
            } finally {
                attemptJobs.forEach { it.cancel() }
                // Unblock any losing connect() calls immediately rather than waiting for OS SYN timeout
                pendingSockets.forEach { pending ->
                    if (pendingSockets.remove(pending)) {
                        runCatching { pending.close() }
                        onSocketClosed(pending)
                    }
                }
            }
        }
    }

    /**
     * High-throughput bidirectional TCP stream relay running on the isolated
     * [ProxyConcurrencyPools.relayDataDispatcher] (avoiding `Dispatchers.IO`'s 64-thread ceiling),
     * with adaptive 16 KB -> 64 KB pooled slabs, [FairQosScheduler] Elastic Burst + Reserved Floor
     * scheduling, client-isolated [RelayBackpressureController], and proper half-close teardown.
     */
    suspend fun relayBidirectional(
        clientSocket: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        remoteSocket: Socket,
        remoteIn: InputStream,
        remoteOut: OutputStream,
        clientIp: String,
        recordTelemetry: Boolean = true,
        closeClientOnRemoteEof: Boolean = false,
        initialClientBytes: ByteArray? = null
    ) = coroutineScope {
        val clientChannel = clientSocket.channel
        val remoteChannel = remoteSocket.channel
        if (clientChannel != null && remoteChannel != null) {
            NioSocketReactor.shared.spliceSuspended(
                clientChannel = clientChannel,
                remoteChannel = remoteChannel,
                clientIp = clientIp,
                recordTelemetry = recordTelemetry,
                closeClientOnRemoteEof = closeClientOnRemoteEof,
                initialClientBytes = initialClientBytes
            )
            return@coroutineScope
        }

        // Balanced idle timeout prevents zombie sockets from accumulating RAM indefinitely
        runCatching { clientSocket.soTimeout = 120_000 }
        runCatching { remoteSocket.soTimeout = 120_000 }

        MemoryHealthMonitor.onSocketOpened()
        val byteRecorder = if (recordTelemetry) {
            GatewayTelemetryStore.resolveByteRecorder(clientIp)
        } else {
            null
        }
        try {
            val upJob = launch(ProxyConcurrencyPools.relayDataDispatcher) {
                if (initialClientBytes != null && initialClientBytes.isNotEmpty()) {
                    runCatching {
                        remoteOut.write(initialClientBytes)
                        if (initialClientBytes.size < INTERACTIVE_FLUSH_THRESHOLD_BYTES) {
                            remoteOut.flush()
                        }
                        byteRecorder?.record(upBytes = initialClientBytes.size.toLong(), downBytes = 0L)
                    }.onFailure {
                        runCatching { if (!remoteSocket.isClosed) remoteSocket.shutdownOutput() }
                        return@launch
                    }
                }
                pumpStream(clientIn, remoteOut, clientIp = clientIp) { bytes ->
                    byteRecorder?.record(upBytes = bytes, downBytes = 0L)
                }
                runCatching { remoteOut.flush() }
                runCatching { if (!remoteSocket.isClosed) remoteSocket.shutdownOutput() }
            }
            val downJob = launch(ProxyConcurrencyPools.relayDataDispatcher) {
                pumpStream(remoteIn, clientOut, clientIp = clientIp) { bytes ->
                    byteRecorder?.record(upBytes = 0L, downBytes = bytes)
                }
                runCatching { clientOut.flush() }
                runCatching { if (!clientSocket.isClosed) clientSocket.shutdownOutput() }
                if (closeClientOnRemoteEof) {
                    // For plain HTTP `Connection: close` responses (e.g., Ookla :8080 GET/POST),
                    // once the origin has sent the full response and closed, unblock any idle
                    // client read waiting on a persistent HTTP/1.1 keep-alive pool.
                    runCatching { if (!clientSocket.isClosed) clientSocket.shutdownInput() }
                }
            }
            downJob.join()
            upJob.join()
        } finally {
            MemoryHealthMonitor.onSocketClosed()
        }
    }

    /**
     * Pumps a byte stream starting on a pooled 16 KB slab and automatically promoting to a pooled
     * 64 KB bulk slab in [ThroughputProfile.MAX_THROUGHPUT] mode once sustained bulk transfer is
     * detected (> 64 KB), while enforcing [FairQosScheduler] and client-isolated
     * [RelayBackpressureController] backpressure.
     */
    internal suspend fun pumpStream(
        input: InputStream,
        output: OutputStream,
        clientIp: String = "default",
        onBytes: (Long) -> Unit
    ) {
        var activeLease = RelayBufferPool.borrowRelayBuffer()
        var promotedToBulk = false
        var streamBytesTotal = 0L
        var lastReadBytes = 0
        val qosHandle = FairQosScheduler.resolveClientHandle(clientIp)
        val bpHandle = RelayBackpressureController.resolveClientHandle(clientIp)

        try {
            while (true) {
                // Promote sustained bulk streams from 16 KB -> 64 KB pooled slabs for 4x fewer syscalls
                if (!promotedToBulk &&
                    activeProfile.enableBulk64KbSlabs &&
                    streamBytesTotal >= BULK_PROMOTION_THRESHOLD_BYTES
                ) {
                    val bulkLease = RelayBufferPool.borrowBulkBuffer()
                    activeLease.close()
                    activeLease = bulkLease
                    promotedToBulk = true
                }

                val buffer = activeLease.array
                val qosDecision = FairQosScheduler.evaluateBeforeRead(
                    handle = qosHandle,
                    streamTotalBytes = streamBytesTotal,
                    lastChunkBytes = lastReadBytes,
                    requestedChunkBytes = buffer.size
                )
                if (qosDecision.delayMs > 0L) {
                    delay(qosDecision.delayMs)
                }

                val desiredChunk = qosDecision.allowedChunkBytes.coerceAtMost(buffer.size)
                val permit = RelayBackpressureController.acquireReadBudget(
                    requestedBytes = desiredChunk,
                    handle = bpHandle,
                    isFastLane = qosDecision.isFastLane
                )
                val read = try {
                    val n = input.read(buffer, 0, permit.allowedChunkBytes)
                    if (n > 0) {
                        output.write(buffer, 0, n)
                        // Flush immediately on interactive/short reads for lowest latency;
                        // let saturated bulk bursts stream without extra flush syscall overhead.
                        if (n < INTERACTIVE_FLUSH_THRESHOLD_BYTES || n < permit.allowedChunkBytes) {
                            output.flush()
                        }
                    }
                    n
                } finally {
                    RelayBackpressureController.releaseWriteBudget(permit.reservedBytes, handle = bpHandle)
                }
                if (read <= 0) break

                streamBytesTotal += read.toLong()
                lastReadBytes = read
                FairQosScheduler.onBytesTransferred(qosHandle, read)
                onBytes(read.toLong())
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Peer closed or reset stream
        } finally {
            activeLease.close()
        }
    }

    /**
     * Copies an exact number of bytes ([totalBytes]) using the same pooled 16 KB -> 64 KB
     * slab promotion, Fair QoS, and backpressure path as [pumpStream], throwing on premature EOF.
     */
    internal suspend fun pumpExactBytes(
        input: InputStream,
        output: OutputStream,
        totalBytes: Long,
        clientIp: String = "default",
        onBytes: (Long) -> Unit
    ) {
        if (totalBytes <= 0L) return
        var activeLease = RelayBufferPool.borrowRelayBuffer()
        var promotedToBulk = false
        var remaining = totalBytes
        var streamBytesTotal = 0L
        var lastReadBytes = 0
        val qosHandle = FairQosScheduler.resolveClientHandle(clientIp)
        val bpHandle = RelayBackpressureController.resolveClientHandle(clientIp)

        try {
            while (remaining > 0L) {
                if (!promotedToBulk &&
                    activeProfile.enableBulk64KbSlabs &&
                    streamBytesTotal >= BULK_PROMOTION_THRESHOLD_BYTES
                ) {
                    val bulkLease = RelayBufferPool.borrowBulkBuffer()
                    activeLease.close()
                    activeLease = bulkLease
                    promotedToBulk = true
                }

                val buffer = activeLease.array
                val qosDecision = FairQosScheduler.evaluateBeforeRead(
                    handle = qosHandle,
                    streamTotalBytes = streamBytesTotal,
                    lastChunkBytes = lastReadBytes,
                    requestedChunkBytes = minOf(buffer.size.toLong(), remaining).toInt()
                )
                if (qosDecision.delayMs > 0L) {
                    delay(qosDecision.delayMs)
                }

                val desiredChunk = minOf(
                    qosDecision.allowedChunkBytes.toLong(),
                    minOf(buffer.size.toLong(), remaining)
                ).toInt().coerceAtLeast(1)

                val permit = RelayBackpressureController.acquireReadBudget(
                    requestedBytes = desiredChunk,
                    handle = bpHandle,
                    isFastLane = qosDecision.isFastLane
                )
                val read = try {
                    val toRead = minOf(permit.allowedChunkBytes.toLong(), remaining).toInt().coerceAtLeast(1)
                    val n = input.read(buffer, 0, toRead)
                    if (n > 0) {
                        output.write(buffer, 0, n)
                        if (n < INTERACTIVE_FLUSH_THRESHOLD_BYTES || n.toLong() == remaining || n < toRead) {
                            output.flush()
                        }
                    }
                    n
                } finally {
                    RelayBackpressureController.releaseWriteBudget(permit.reservedBytes, handle = bpHandle)
                }
                if (read < 0) {
                    throw java.io.EOFException("Unexpected EOF with $remaining bytes remaining")
                }
                if (read == 0) continue

                remaining -= read.toLong()
                streamBytesTotal += read.toLong()
                lastReadBytes = read
                FairQosScheduler.onBytesTransferred(qosHandle, read)
                onBytes(read.toLong())
            }
        } finally {
            activeLease.close()
        }
    }
}
