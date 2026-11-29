package com.example.network

import com.example.model.ClientPriority
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Isolated high-concurrency thread pools for RelayGate's proxy architecture.
 *
 * Eliminates Kotlin `Dispatchers.IO`'s 64-thread ceiling where ~25 active blocking tunnels
 * from a single downloading device would stall accept loops, handshakes, and DNS lookups
 * for every other connected device.
 */
object ProxyConcurrencyPools {

    const val HTTP_MAX_CONNECTIONS = 256
    const val SOCKS_MAX_CONNECTIONS = 192
    const val TOTAL_PROXY_CAPACITY = HTTP_MAX_CONNECTIONS + SOCKS_MAX_CONNECTIONS

    private val acceptorThreadId = AtomicInteger(1)
    private val controlThreadId = AtomicInteger(1)
    private val relayThreadId = AtomicInteger(1)

    /**
     * Dedicated elastic executor strictly for long-lived blocking `ServerSocket.accept()`
     * and `DatagramSocket.receive()` listener loops. Uses [SynchronousQueue] so adding
     * listener sockets never queues or starves request handlers.
     */
    private val acceptorExecutor = ThreadPoolExecutor(
        0,
        32,
        30L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        ThreadFactory { runnable ->
            Thread(runnable, "RelayGate-Accept-${acceptorThreadId.getAndIncrement()}").apply {
                isDaemon = true
                priority = (Thread.NORM_PRIORITY + 1).coerceAtMost(Thread.MAX_PRIORITY)
            }
        }
    )

    private val overflowThreadId = AtomicInteger(1)

    /**
     * Acceptor-safe overflow handler: prevents slow client handshakes from executing synchronously
     * on `RelayGate-Accept-*` threads (which would stall incoming `ServerSocket.accept()` across
     * all LAN devices) while still guaranteeing coroutine `finally` blocks run without slot leaks.
     */
    private val acceptorSafeRejectionHandler = java.util.concurrent.RejectedExecutionHandler { runnable, executor ->
        if (executor.isShutdown) return@RejectedExecutionHandler
        if (Thread.currentThread().name.startsWith("RelayGate-Accept-")) {
            Thread(runnable, "RelayGate-Overflow-${overflowThreadId.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY
            }.start()
        } else {
            runnable.run()
        }
    }

    /**
     * Dedicated elastic high-priority Control Plane executor for DoH DNS queries and initial
     * HTTP/SOCKS5/Transparent handshakes. Uses [SynchronousQueue] (never a bounded queue that
     * defers thread spawning until full) so every accepted connection and DNS query executes
     * immediately without queue starvation.
     */
    private val controlExecutor = ThreadPoolExecutor(
        4,
        384,
        20L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        ThreadFactory { runnable ->
            Thread(runnable, "RelayGate-Ctrl-${controlThreadId.getAndIncrement()}").apply {
                isDaemon = true
                priority = (Thread.NORM_PRIORITY + 1).coerceAtMost(Thread.MAX_PRIORITY)
            }
        },
        acceptorSafeRejectionHandler
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    /**
     * Elastic Data Plane executor for bidirectional blocking TCP stream relays.
     * Scales rapidly up to 512 workers on demand and reclaims idle threads after 20 seconds.
     */
    private val relayExecutor = ThreadPoolExecutor(
        8,
        512,
        20L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        ThreadFactory { runnable ->
            Thread(runnable, "RelayGate-Relay-${relayThreadId.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY
            }
        },
        acceptorSafeRejectionHandler
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    val acceptorDispatcher: CoroutineDispatcher = acceptorExecutor.asCoroutineDispatcher()
    val controlPlaneDispatcher: CoroutineDispatcher = controlExecutor.asCoroutineDispatcher()
    val relayDataDispatcher: CoroutineDispatcher = relayExecutor.asCoroutineDispatcher()
}

/**
 * Per-client fair connection quota gate with reserved headroom for neighboring devices.
 *
 * Policy ("Unlimited burst with reserved minimum per device"):
 * - A lone device can burst up to `maxSingleClientBurst` (75% of total protocol slots), leaving
 *   25% strictly reserved so newly arriving devices NEVER receive `503 Service Unavailable`.
 * - Every device is always guaranteed its protected minimum floor of `guaranteedFloorPerClient`
 *   slots as long as global capacity is available.
 * - When global usage crosses 70% and multiple devices are connected, heavy devices are capped
 *   below their weighted share so other devices stay fast and responsive.
 */
class ClientConnectionQuotaManager(
    val maxTotalSlots: Int,
    private val reservedNeighborPercent: Int = 25,
    private val guaranteedFloorPerClient: Int = 16
) {
    private val totalActive = AtomicInteger(0)
    private val perClientActive = ConcurrentHashMap<String, AtomicInteger>()

    private val maxSingleClientBurst: Int =
        ((maxTotalSlots * (100 - reservedNeighborPercent)) / 100).coerceAtLeast(guaranteedFloorPerClient)

    fun tryAcquire(
        clientIp: String,
        priority: ClientPriority = ClientPriority.NORMAL,
        qosEnabled: Boolean = true
    ): Boolean {
        val key = clientIp.trim().ifEmpty { "unknown" }
        val clientCounter = perClientActive.computeIfAbsent(key) { AtomicInteger(0) }

        while (true) {
            val globalNow = totalActive.get()
            if (globalNow >= maxTotalSlots) return false

            val clientNow = clientCounter.get()
            if (qosEnabled) {
                val activeClients = countActiveClients().coerceAtLeast(1)
                val effectiveCap = computeClientCap(
                    activeClients = activeClients,
                    globalNow = globalNow,
                    priority = priority
                )
                // Always allow up to guaranteedFloorPerClient if global capacity remains;
                // beyond that, enforce fair burst ceiling so other devices cannot be locked out.
                if (clientNow >= guaranteedFloorPerClient && clientNow >= effectiveCap) {
                    return false
                }
            }

            if (totalActive.compareAndSet(globalNow, globalNow + 1)) {
                clientCounter.incrementAndGet()
                return true
            }
        }
    }

    fun release(clientIp: String) {
        val key = clientIp.trim().ifEmpty { "unknown" }
        totalActive.updateAndGet { (it - 1).coerceAtLeast(0) }
        val counter = perClientActive[key] ?: return
        val remaining = counter.updateAndGet { (it - 1).coerceAtLeast(0) }
        if (remaining == 0 && perClientActive.size > 64) {
            perClientActive.remove(key, counter)
        }
    }

    fun activeTotal(): Int = totalActive.get().coerceAtLeast(0)

    fun activeForClient(clientIp: String): Int =
        perClientActive[clientIp.trim()]?.get()?.coerceAtLeast(0) ?: 0

    fun reset() {
        totalActive.set(0)
        perClientActive.clear()
    }

    private fun countActiveClients(): Int {
        var count = 0
        for (counter in perClientActive.values) {
            if (counter.get() > 0) count++
        }
        return count
    }

    private fun computeClientCap(
        activeClients: Int,
        globalNow: Int,
        priority: ClientPriority
    ): Int {
        // When global utilization is comfortable (< 70%), any client can burst up to 75% of capacity
        // (still leaving 25% strictly reserved for sudden bursts from other devices).
        val softGlobalLimit = (maxTotalSlots * 70) / 100
        if (activeClients <= 1 || globalNow < softGlobalLimit) {
            return when (priority) {
                ClientPriority.HIGH -> ((maxTotalSlots * 85) / 100).coerceAtLeast(maxSingleClientBurst)
                ClientPriority.NORMAL -> maxSingleClientBurst
                ClientPriority.LOW -> ((maxTotalSlots * 55) / 100).coerceAtLeast(guaranteedFloorPerClient)
            }
        }

        // Under multi-client high concurrency, allocate weighted fair share while honoring floor
        val equalShare = (maxTotalSlots / activeClients).coerceAtLeast(guaranteedFloorPerClient)
        val priorityMultiplier = when (priority) {
            ClientPriority.HIGH -> 1.5
            ClientPriority.NORMAL -> 1.0
            ClientPriority.LOW -> 0.65
        }
        return (equalShare * priorityMultiplier).toInt()
            .coerceIn(guaranteedFloorPerClient, maxSingleClientBurst)
    }
}
