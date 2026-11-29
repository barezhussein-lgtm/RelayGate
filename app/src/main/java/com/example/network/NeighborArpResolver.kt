package com.example.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Non-blocking neighbor IP-to-MAC resolver.
 * Never blocks proxy/DNS hot paths or spawns subprocesses synchronously: refreshes run
 * asynchronously on a single IO coroutine with exponential backoff if Android SELinux restricts
 * /proc/net/arp and `ip neigh`.
 */
object NeighborArpResolver {

    private const val BASE_REFRESH_INTERVAL_MS = 10_000L
    private const val MAX_BACKOFF_INTERVAL_MS = 120_000L
    private const val MAX_CACHE_ENTRIES = 256
    private val whitespaceRegex = Regex("\\s+")

    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastRefreshMs = AtomicLong(0L)
    private val refreshInProgress = AtomicBoolean(false)
    private val consecutiveFailures = AtomicInteger(0)

    private val ipToMacCache = ConcurrentHashMap<String, String>()
    private val manualIpToMac = ConcurrentHashMap<String, String>()

    @Volatile
    var arpTableReadable: Boolean = false
        private set

    /**
     * Pure O(1) non-blocking cache lookup safe to call from every proxy/DNS handler.
     */
    fun resolveMac(ipAddress: String): String? {
        val cleanIp = ipAddress.trim()
        manualIpToMac[cleanIp]?.let { return it }
        ipToMacCache[cleanIp]?.let { return it }
        scheduleBackgroundRefresh(force = false)
        return null
    }

    /**
     * Associates a known hardware MAC address with a local client IP (useful on Android 10+
     * where OS SELinux restricts /proc/net/arp reads).
     */
    fun bindManualMac(ipAddress: String, macAddress: String) {
        val normalized = AccessControlEngine.normalizeMac(macAddress) ?: return
        manualIpToMac[ipAddress.trim()] = normalized
    }

    fun forceRefresh() {
        consecutiveFailures.set(0)
        scheduleBackgroundRefresh(force = true)
    }

    /**
     * Returns a merged snapshot of all known IP -> MAC mappings from both ARP/neigh cache
     * and manually bound entries.
     */
    fun snapshotAllKnownNeighbors(): Map<String, String> {
        val merged = HashMap<String, String>(ipToMacCache.size + manualIpToMac.size)
        merged.putAll(ipToMacCache)
        merged.putAll(manualIpToMac)
        return merged
    }

    /**
     * Synchronously refreshes the neighbor table from an IO worker (used by LocalNetworkScanner).
     */
    fun refreshBlockingFromWorker(): Map<String, String> {
        if (refreshInProgress.compareAndSet(false, true)) {
            try {
                lastRefreshMs.set(System.currentTimeMillis())
                refreshInternal()
            } finally {
                refreshInProgress.set(false)
            }
        }
        return snapshotAllKnownNeighbors()
    }

    fun trimCache() {
        if (ipToMacCache.size > MAX_CACHE_ENTRIES / 2) {
            ipToMacCache.clear()
        }
    }

    private fun scheduleBackgroundRefresh(force: Boolean) {
        val now = System.currentTimeMillis()
        val prev = lastRefreshMs.get()
        val failures = consecutiveFailures.get().coerceIn(0, 4)
        val interval = (BASE_REFRESH_INTERVAL_MS shl failures).coerceAtMost(MAX_BACKOFF_INTERVAL_MS)

        if (!force && (now - prev) < interval) return
        if (!refreshInProgress.compareAndSet(false, true)) return

        lastRefreshMs.set(now)
        bgScope.launch {
            try {
                refreshInternal()
            } finally {
                refreshInProgress.set(false)
            }
        }
    }

    private fun refreshInternal() {
        var foundReadableSource = false

        // 1. Try /proc/net/arp (zero-subprocess fast read on permissive builds)
        runCatching {
            val arpFile = File("/proc/net/arp")
            if (arpFile.exists() && arpFile.canRead()) {
                arpFile.bufferedReader().useLines { lines ->
                    lines.drop(1).forEach { line ->
                        val cols = line.trim().split(whitespaceRegex)
                        if (cols.size >= 4) {
                            val ip = cols[0]
                            val mac = AccessControlEngine.normalizeMac(cols[3])
                            if (mac != null && mac != "00:00:00:00:00:00") {
                                putCached(ip, mac)
                                foundReadableSource = true
                            }
                        }
                    }
                }
            }
        }

        // 2. Fallback: try `ip neigh show` only if /proc/net/arp wasn't readable
        if (!foundReadableSource) {
            runCatching {
                val proc = ProcessBuilder("ip", "neigh", "show")
                    .redirectErrorStream(true)
                    .start()
                try {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            val tokens = line.trim().split(whitespaceRegex)
                            val lladdrIdx = tokens.indexOf("lladdr")
                            if (tokens.isNotEmpty() && lladdrIdx > 0 && lladdrIdx + 1 < tokens.size) {
                                val ip = tokens[0]
                                val mac = AccessControlEngine.normalizeMac(tokens[lladdrIdx + 1])
                                if (mac != null && mac != "00:00:00:00:00:00") {
                                    putCached(ip, mac)
                                    foundReadableSource = true
                                }
                            }
                        }
                    }
                    if (!proc.waitFor(2, TimeUnit.SECONDS)) {
                        proc.destroyForcibly()
                    }
                } finally {
                    proc.destroy()
                }
            }
        }

        arpTableReadable = foundReadableSource
        if (foundReadableSource) {
            consecutiveFailures.set(0)
        } else {
            consecutiveFailures.incrementAndGet()
        }
    }

    private fun putCached(ip: String, mac: String) {
        if (ipToMacCache.size >= MAX_CACHE_ENTRIES) {
            ipToMacCache.keys.take(64).forEach { ipToMacCache.remove(it) }
        }
        ipToMacCache[ip] = mac
    }
}
