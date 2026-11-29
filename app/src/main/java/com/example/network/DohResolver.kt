package com.example.network

import com.example.model.CustomDohBenchmarkItem
import com.example.model.CustomDohProviderEntry
import com.example.model.DohBenchmarkItem
import com.example.model.DohLookupResult
import com.example.model.DohProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

data class DohResolution(
    val responsePacket: ByteArray,
    val fromCache: Boolean,
    val latencyMs: Long,
    val parsed: ParsedDnsResponse?,
    val resolvedUrl: String = "",
    val resolvedProviderName: String? = null
)

/**
 * Low-latency RFC 8484 DNS-over-HTTPS (DoH) resolver with:
 * - Persistent HTTP/2 multiplexed connection pool
 * - Zero-DNS-bootstrap IP pinning for known DoH providers (eliminates circular DNS stalls)
 * - In-flight query deduplication (singleflight) for concurrent burst requests
 * - Stale-while-revalidate TTL cache for sub-millisecond repeat lookups
 */
class DohResolver(
    @Volatile var upstreamUrl: String = DohProvider.CLOUDFLARE.url,
    private val socketFactory: SocketFactory? = null,
    private val upstreamConfigProvider: (() -> com.example.model.GatewayConfig)? = null
) {
    companion object {
        private val DNS_MESSAGE_MEDIA_TYPE = "application/dns-message".toMediaType()
        private const val MAX_CACHE_ENTRIES = 1024
        private const val STALE_GRACE_MILLIS = 5 * 60 * 1000L // 5 min serve-stale window
        private const val MAX_DOH_RESPONSE_BYTES = 65_536 // RFC 1035 max DNS message size
        internal const val FAILURES_BEFORE_COOLDOWN = 2
        internal const val FAILURE_COOLDOWN_MS = 45_000L
    }

    internal data class EndpointHealth(
        val consecutiveFailures: Int = 0,
        val cooldownUntilMillis: Long = 0L
    )

    private data class CacheEntry(
        val responsePacket: ByteArray,
        val parsed: ParsedDnsResponse?,
        val freshUntilMillis: Long,
        val staleUntilMillis: Long
    )

    private data class HostAddressCacheEntry(
        val addresses: List<InetAddress>,
        val expiresAtMillis: Long
    )

    private val backgroundScope = CoroutineScope(SupervisorJob() + ProxyConcurrencyPools.controlPlaneDispatcher)
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val hostAddressCache = ConcurrentHashMap<String, HostAddressCacheEntry>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Result<DohResolution>?>>()
    private val endpointHealth = ConcurrentHashMap<String, EndpointHealth>()

    internal var clockMillisProvider: () -> Long = { System.currentTimeMillis() }
    internal var singleQueryExecutor: (suspend (ByteArray, String) -> Result<DohResolution>)? = null

    private val customBootstrapMap = ConcurrentHashMap<String, List<InetAddress>>()

    private val bootstrapMap: Map<String, List<InetAddress>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        DohProvider.entries
            .filter { it.host.isNotEmpty() && it.bootstrapIps.isNotEmpty() }
            .associate { provider ->
                provider.host.lowercase() to provider.bootstrapIps.mapNotNull { ip ->
                    parseNumericIpOrFallback(ip)
                }
            }
    }

    private fun parseNumericIpOrFallback(ip: String): InetAddress? {
        val parts = ip.split('.')
        if (parts.size == 4) {
            val bytes = ByteArray(4)
            var valid = true
            for (i in 0 until 4) {
                val octet = parts[i].toIntOrNull()
                if (octet == null || octet !in 0..255) {
                    valid = false
                    break
                }
                bytes[i] = octet.toByte()
            }
            if (valid) {
                return runCatching { InetAddress.getByAddress(bytes) }.getOrNull()
            }
        }
        return runCatching { InetAddress.getByName(ip) }.getOrNull()
    }

    fun updateCustomBootstrapIps(entries: List<CustomDohProviderEntry>) {
        customBootstrapMap.clear()
        entries.forEach { entry ->
            val host = entry.host.lowercase()
            if (host.isNotEmpty() && entry.bootstrapIps.isNotEmpty()) {
                val safeAddrs = entry.bootstrapIps.mapNotNull { ip ->
                    runCatching { InetAddress.getByName(ip) }.getOrNull()
                        ?.takeUnless { ProxySecurityGuard.isDisallowedDohAddress(it) }
                }
                if (safeAddrs.isNotEmpty()) {
                    customBootstrapMap[host] = safeAddrs
                }
            }
        }
    }

    private val bootstrapDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val lower = hostname.lowercase()
            val pinned = bootstrapMap[lower] ?: customBootstrapMap[lower]
            if (!pinned.isNullOrEmpty()) return pinned
            val resolved = Dns.SYSTEM.lookup(hostname)
            val safe = resolved.filterNot { ProxySecurityGuard.isDisallowedDohAddress(it) }
            if (safe.isEmpty()) {
                throw IOException("Blocked DoH resolution to loopback, private, or link-local address for $hostname")
            }
            return safe
        }
    }

    private val dynamicProxySelector = object : java.net.ProxySelector() {
        override fun select(uri: java.net.URI?): MutableList<java.net.Proxy> {
            val cfg = upstreamConfigProvider?.invoke()
            if (cfg != null && cfg.hasUpstreamVpnProxyConfigured) {
                val host = cfg.upstreamVpnHost.trim().ifEmpty { com.example.model.GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST }
                val list = mutableListOf<java.net.Proxy>()
                cfg.upstreamVpnSocksPort?.takeIf { it in 1024..65535 }?.let { port ->
                    list.add(java.net.Proxy(java.net.Proxy.Type.SOCKS, java.net.InetSocketAddress(host, port)))
                }
                cfg.upstreamVpnHttpPort?.takeIf { it in 1024..65535 }?.let { port ->
                    list.add(java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress(host, port)))
                }
                if (list.isNotEmpty()) {
                    // Add NO_PROXY as final fallback only when VPN Kill Switch is off
                    if (!cfg.requireVpnKillSwitch) {
                        list.add(java.net.Proxy.NO_PROXY)
                    }
                    return list
                }
            }
            return mutableListOf(java.net.Proxy.NO_PROXY)
        }

        override fun connectFailed(
            uri: java.net.URI?,
            sa: java.net.SocketAddress?,
            ioe: IOException?
        ) {
            // OkHttp automatically advances to the next Proxy entry in select()
        }
    }

    @Volatile
    private var httpClientInitialized: Boolean = false

    private val httpClient: OkHttpClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        httpClientInitialized = true
        OkHttpClient.Builder()
            .apply {
                if (socketFactory != null) {
                    socketFactory(socketFactory)
                }
            }
            .proxySelector(dynamicProxySelector)
            .dns(bootstrapDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 256
                    maxRequestsPerHost = 128
                }
            )
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    internal fun isHttpClientInitializedForTest(): Boolean = httpClientInitialized

    fun cacheSize(): Int {
        return cache.size
    }

    fun clearCache() {
        cache.clear()
        hostAddressCache.clear()
        GatewayTelemetryStore.updateDnsCacheSize(0)
    }

    /**
     * Sheds expired DNS entries (and trims down to a lean footprint when [aggressive] is true),
     * evicting earliest-expiring records first. Returns the number of entries evicted.
     */
    fun trimCache(aggressive: Boolean): Int {
        val before = cache.size + hostAddressCache.size
        evictExpired()
        val targetCap = if (aggressive) 64 else 256
        if (cache.size > targetCap) {
            val toDrop = cache.size - targetCap
            cache.entries
                .sortedBy { it.value.freshUntilMillis }
                .take(toDrop)
                .forEach { cache.remove(it.key) }
        }
        if (hostAddressCache.size > targetCap) {
            val toDropHost = hostAddressCache.size - targetCap
            hostAddressCache.entries
                .sortedBy { it.value.expiresAtMillis }
                .take(toDropHost)
                .forEach { hostAddressCache.remove(it.key) }
        }
        val evicted = (before - (cache.size + hostAddressCache.size)).coerceAtLeast(0)
        GatewayTelemetryStore.updateDnsCacheSize(cache.size)
        return evicted
    }

    /**
     * Releases background coroutines, idle HTTP/2 sockets, and OkHttp dispatcher threads.
     */
    fun close() {
        backgroundScope.cancel()
        val pending = inFlight.values.toList()
        inFlight.clear()
        val closedError = Result.failure<DohResolution>(IOException("DohResolver closed"))
        pending.forEach { deferred ->
            if (!deferred.isCompleted) {
                deferred.complete(closedError)
            }
        }
        if (httpClientInitialized) {
            runCatching { httpClient.dispatcher.cancelAll() }
            runCatching { httpClient.connectionPool.evictAll() }
            runCatching { httpClient.dispatcher.executorService.shutdown() }
        }
    }

    /**
     * Pre-warms the HTTP/2 TLS socket to the active DoH provider so the first client lookup has zero cold-start lag.
     */
    fun warmUpAsync() {
        backgroundScope.launch {
            runCatching {
                val probe = DnsPacketParser.buildQueryPacket("cloudflare.com", DnsPacketParser.TYPE_A)
                resolveWireQuery(probe, bypassCache = false)
            }
        }
    }

    fun resetHealthState() {
        endpointHealth.clear()
        GatewayTelemetryStore.clearDohFailover()
    }

    internal fun isInCooldown(url: String, now: Long = clockMillisProvider()): Boolean {
        val health = endpointHealth[url] ?: return false
        return health.cooldownUntilMillis > now
    }

    private fun recordEndpointSuccess(url: String) {
        endpointHealth.remove(url)
    }

    private fun recordEndpointFailure(url: String) {
        val now = clockMillisProvider()
        endpointHealth.compute(url) { _, prev ->
            val nextCount = (prev?.consecutiveFailures ?: 0) + 1
            val cooldownUntil = if (nextCount >= FAILURES_BEFORE_COOLDOWN) {
                now + FAILURE_COOLDOWN_MS
            } else {
                prev?.cooldownUntilMillis ?: 0L
            }
            EndpointHealth(consecutiveFailures = nextCount, cooldownUntilMillis = cooldownUntil)
        }
    }

    internal fun buildCandidateUrls(primaryUrl: String, allowFailover: Boolean): List<String> {
        val cleanPrimary = primaryUrl.trim()
        if (!allowFailover) return listOf(cleanPrimary)

        val ordered = LinkedHashSet<String>()
        if (cleanPrimary.isNotEmpty()) {
            ordered.add(cleanPrimary)
        }
        val cfg = upstreamConfigProvider?.invoke()
        if (cfg != null && cfg.dohBackupFailoverEnabled && cfg.dohBackupProvider != DohProvider.CUSTOM) {
            val pinnedUrl = cfg.dohBackupProvider.url.trim()
            if (pinnedUrl.isNotEmpty()) {
                ordered.add(pinnedUrl)
            }
        }
        DohProvider.builtInPresets.forEach { preset ->
            val u = preset.url.trim()
            if (u.isNotEmpty()) {
                ordered.add(u)
            }
        }

        val now = clockMillisProvider()
        val healthy = mutableListOf<String>()
        val cooledDown = mutableListOf<String>()
        for (url in ordered) {
            if (isInCooldown(url, now)) {
                cooledDown.add(url)
            } else {
                healthy.add(url)
            }
        }
        return if (healthy.isNotEmpty()) healthy + cooledDown else cooledDown
    }

    private fun providerLabelForUrl(url: String): String {
        val preset = DohProvider.builtInPresets.firstOrNull { it.url.equals(url, ignoreCase = true) }
        if (preset != null) return preset.displayName
        val cfg = upstreamConfigProvider?.invoke()
        val customMatch = cfg?.customDohProviders?.firstOrNull { it.url.equals(url, ignoreCase = true) }
        if (customMatch != null) return customMatch.name
        val host = runCatching { java.net.URI(url).host }.getOrNull()
        return host ?: "Fallback DoH"
    }

    /**
     * Benchmarks all built-in DoH providers concurrently over the active VPN/network and returns sorted latencies.
     */
    suspend fun benchmarkProviders(): List<DohBenchmarkItem> = coroutineScope {
        val builtIn = DohProvider.entries.filter { it != DohProvider.CUSTOM }
        val probePacket = DnsPacketParser.buildQueryPacket("cloudflare.com", DnsPacketParser.TYPE_A)

        builtIn.map { provider ->
            async(Dispatchers.IO) {
                val res = executeSingleHttpQuery(probePacket, provider.url)
                res.fold(
                    onSuccess = { r ->
                        DohBenchmarkItem(
                            provider = provider,
                            latencyMs = r.latencyMs,
                            success = (r.parsed?.rcode == 0)
                        )
                    },
                    onFailure = {
                        DohBenchmarkItem(
                            provider = provider,
                            latencyMs = null,
                            success = false
                        )
                    }
                )
            }
        }.awaitAll().sortedWith(
            compareBy<DohBenchmarkItem> { !it.success }
                .thenBy { it.latencyMs ?: Long.MAX_VALUE }
        )
    }

    /**
     * Benchmarks user-defined custom DoH providers concurrently over the active tunnel.
     */
    suspend fun benchmarkCustomProviders(
        entries: List<CustomDohProviderEntry>
    ): List<CustomDohBenchmarkItem> = coroutineScope {
        if (entries.isEmpty()) return@coroutineScope emptyList()
        updateCustomBootstrapIps(entries)
        val probePacket = DnsPacketParser.buildQueryPacket("cloudflare.com", DnsPacketParser.TYPE_A)

        entries.map { entry ->
            async(Dispatchers.IO) {
                val res = executeSingleHttpQuery(probePacket, entry.url)
                res.fold(
                    onSuccess = { r ->
                        val ok = r.parsed?.rcode == 0
                        CustomDohBenchmarkItem(
                            providerId = entry.id,
                            latencyMs = r.latencyMs,
                            success = ok,
                            errorMessage = if (ok) null else "DNS ${r.parsed?.rcodeName ?: "ERR"}"
                        )
                    },
                    onFailure = { err ->
                        CustomDohBenchmarkItem(
                            providerId = entry.id,
                            latencyMs = null,
                            success = false,
                            errorMessage = err.message ?: "Unreachable"
                        )
                    }
                )
            }
        }.awaitAll().sortedWith(
            compareBy<CustomDohBenchmarkItem> { !it.success }
                .thenBy { it.latencyMs ?: Long.MAX_VALUE }
        )
    }

    /**
     * Forwards a raw RFC 1035 DNS wire query packet over HTTP/2 DoH with singleflight deduplication
     * and stale-while-revalidate caching.
     */
    suspend fun resolveWireQuery(
        queryPacket: ByteArray,
        queryLength: Int = queryPacket.size,
        bypassCache: Boolean = false,
        overrideUrl: String? = null,
        allowFailover: Boolean = true
    ): Result<DohResolution> = withContext(ProxyConcurrencyPools.controlPlaneDispatcher) {
        if (queryLength !in 12..MAX_DOH_RESPONSE_BYTES || queryLength > queryPacket.size) {
            return@withContext Result.failure(
                IllegalArgumentException("Invalid DNS query wire packet length: $queryLength")
            )
        }
        val started = System.nanoTime()
        val parsedQuery = DnsPacketParser.parseQuery(queryPacket, queryLength)
        val targetUrl = (overrideUrl ?: upstreamUrl).trim()
        val cacheKey = parsedQuery?.let { "${it.domain.lowercase()}:${it.qType}:$targetUrl" }

        if (!bypassCache && cacheKey != null) {
            val cached = cache[cacheKey]
            val now = clockMillisProvider()
            if (cached != null) {
                if (cached.freshUntilMillis > now) {
                    val patched = DnsPacketParser.patchTransactionId(
                        cached.responsePacket,
                        parsedQuery.transactionId
                    )
                    val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
                    return@withContext Result.success(
                        DohResolution(
                            responsePacket = patched,
                            fromCache = true,
                            latencyMs = elapsedMs,
                            parsed = cached.parsed,
                            resolvedUrl = targetUrl
                        )
                    )
                } else if (cached.staleUntilMillis > now) {
                    // Serve stale immediately (<1ms) and revalidate quietly in background
                    val payloadCopy = queryPacket.copyOf(queryLength)
                    backgroundScope.launch {
                        fetchAndCacheSingleflight(cacheKey, payloadCopy, targetUrl, allowFailover)
                    }
                    val patched = DnsPacketParser.patchTransactionId(
                        cached.responsePacket,
                        parsedQuery.transactionId
                    )
                    val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
                    return@withContext Result.success(
                        DohResolution(
                            responsePacket = patched,
                            fromCache = true,
                            latencyMs = elapsedMs,
                            parsed = cached.parsed,
                            resolvedUrl = targetUrl
                        )
                    )
                }
            }
        }

        val payload = if (queryLength == queryPacket.size) {
            queryPacket
        } else {
            queryPacket.copyOf(queryLength)
        }

        if (cacheKey != null && !bypassCache) {
            val result = fetchAndCacheSingleflight(cacheKey, payload, targetUrl, allowFailover)
            // Patch TX ID in case this caller piggybacked on an in-flight query with a different TX ID
            return@withContext result.map { res ->
                val patched = parsedQuery?.let {
                    DnsPacketParser.patchTransactionId(res.responsePacket, it.transactionId)
                } ?: res.responsePacket
                res.copy(responsePacket = patched)
            }
        }

        executeHttpQueryWithFailover(payload, targetUrl, allowFailover).also { res ->
            if (cacheKey != null && res.isSuccess) {
                val value = res.getOrNull()
                if (value != null && value.parsed?.rcode == 0) {
                    putInCache(cacheKey, value)
                }
            }
        }
    }

    private suspend fun fetchAndCacheSingleflight(
        cacheKey: String,
        payload: ByteArray,
        targetUrl: String,
        allowFailover: Boolean
    ): Result<DohResolution> {
        while (true) {
            currentCoroutineContext().ensureActive()
            val newDeferred = CompletableDeferred<Result<DohResolution>?>()
            val existing = inFlight.putIfAbsent(cacheKey, newDeferred)
            if (existing != null) {
                val awaited = existing.await()
                if (awaited != null) return awaited
                // Leader coroutine was cancelled before completing; retry cleanly
                continue
            }

            var completed = false
            return try {
                val res = executeHttpQueryWithFailover(payload, targetUrl, allowFailover)
                val value = res.getOrNull()
                if (value != null && value.parsed?.rcode == 0) {
                    putInCache(cacheKey, value)
                }
                completed = true
                newDeferred.complete(res)
                res
            } catch (ce: CancellationException) {
                inFlight.remove(cacheKey, newDeferred)
                completed = true
                newDeferred.complete(null)
                throw ce
            } catch (t: Throwable) {
                val failure = Result.failure<DohResolution>(t)
                completed = true
                newDeferred.complete(failure)
                failure
            } finally {
                inFlight.remove(cacheKey, newDeferred)
                if (!completed && !newDeferred.isCompleted) {
                    newDeferred.complete(null)
                }
            }
        }
    }

    private suspend fun executeHttpQueryWithFailover(
        payload: ByteArray,
        primaryUrl: String,
        allowFailover: Boolean
    ): Result<DohResolution> {
        val candidates = buildCandidateUrls(primaryUrl, allowFailover)
        var lastFailure: Result<DohResolution>? = null
        for (candidateUrl in candidates) {
            currentCoroutineContext().ensureActive()
            val res = singleQueryExecutor?.invoke(payload, candidateUrl)
                ?: executeSingleHttpQuery(payload, candidateUrl)
            if (res.isSuccess) {
                recordEndpointSuccess(candidateUrl)
                val isFailover = !candidateUrl.equals(primaryUrl.trim(), ignoreCase = true)
                val providerName = providerLabelForUrl(candidateUrl)
                if (isFailover) {
                    GatewayTelemetryStore.recordDohFailover(providerName)
                } else {
                    GatewayTelemetryStore.clearDohFailover()
                }
                return res.map {
                    it.copy(
                        resolvedUrl = candidateUrl,
                        resolvedProviderName = providerName
                    )
                }
            } else {
                recordEndpointFailure(candidateUrl)
                lastFailure = res
            }
        }
        return lastFailure ?: Result.failure(IOException("No valid DoH endpoints configured"))
    }

    private suspend fun executeSingleHttpQuery(
        payload: ByteArray,
        targetUrl: String
    ): Result<DohResolution> {
        val started = System.nanoTime()
        currentCoroutineContext().ensureActive()
        val validationError = ProxySecurityGuard.validateDohEndpointUrl(targetUrl)
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }

        val request = Request.Builder()
            .url(targetUrl)
            .post(payload.toRequestBody(DNS_MESSAGE_MEDIA_TYPE))
            .header("Accept", "application/dns-message")
            .header("Content-Type", "application/dns-message")
            .header("User-Agent", "RelayGate-DoH/2.0")
            .build()

        val call = httpClient.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                call.cancel()
            }
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("DoH HTTP ${response.code}: ${response.message}")
                }
                val body = response.body
                    ?: throw IllegalStateException("Empty DoH response body")
                val declaredLen = body.contentLength()
                if (declaredLen > MAX_DOH_RESPONSE_BYTES) {
                    throw IllegalStateException("DoH response exceeds 64 KB limit")
                }
                val source = body.source()
                source.request(MAX_DOH_RESPONSE_BYTES.toLong() + 1L)
                if (source.buffer.size > MAX_DOH_RESPONSE_BYTES) {
                    throw IllegalStateException("DoH response exceeds 64 KB limit")
                }
                val bodyBytes = source.buffer.readByteArray()
                val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
                val parsedResp = validateAndParseWireResponse(
                    bodyBytes = bodyBytes,
                    contentTypeHeader = response.header("Content-Type")
                )

                Result.success(
                    DohResolution(
                        responsePacket = bodyBytes,
                        fromCache = false,
                        latencyMs = elapsedMs,
                        parsed = parsedResp
                    )
                )
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (t: Throwable) {
            if (!currentCoroutineContext().isActive) {
                throw CancellationException("DoH query coroutine cancelled", t)
            }
            Result.failure(t)
        } finally {
            cancelHandle?.dispose()
        }
    }

    internal fun validateAndParseWireResponse(
        bodyBytes: ByteArray,
        contentTypeHeader: String?
    ): ParsedDnsResponse {
        val mediaType = contentTypeHeader?.substringBefore(';')?.trim()
        if (!mediaType.isNullOrEmpty() && !mediaType.equals("application/dns-message", ignoreCase = true)) {
            throw IOException("Unexpected DoH Content-Type: $mediaType")
        }
        if (bodyBytes.size < 12 || bodyBytes.size > MAX_DOH_RESPONSE_BYTES) {
            throw IOException("Invalid DoH wire response size: ${bodyBytes.size}")
        }
        // RFC 1035 Section 4.1.1: QR bit (0x80) must be set (1) on DNS response packets
        if ((bodyBytes[2].toInt() and 0x80) == 0) {
            throw IOException("Invalid DoH response packet: missing DNS QR response bit")
        }
        return DnsPacketParser.parseResponse(bodyBytes)
            ?: throw IOException("Malformed RFC 8484 DNS wire response")
    }

    private fun putInCache(cacheKey: String, res: DohResolution) {
        if (cache.size >= MAX_CACHE_ENTRIES) {
            evictExpired()
            if (cache.size >= MAX_CACHE_ENTRIES) {
                cache.entries
                    .sortedBy { it.value.freshUntilMillis }
                    .take(128)
                    .forEach { cache.remove(it.key) }
            }
        }
        val now = clockMillisProvider()
        val ttlMs = (res.parsed?.minTtlSeconds ?: 60L) * 1000L
        cache[cacheKey] = CacheEntry(
            responsePacket = res.responsePacket,
            parsed = res.parsed,
            freshUntilMillis = now + ttlMs,
            staleUntilMillis = now + ttlMs + STALE_GRACE_MILLIS
        )
        GatewayTelemetryStore.updateDnsCacheSize(cache.size)
    }

    /**
     * Resolves a hostname to its ordered list of [InetAddress] records using encrypted DoH (RFC 8484)
     * with sub-millisecond host IP caching. Resolves all IPv4 (A) records first and falls back to
     * IPv6 (AAAA) only when no IPv4 records exist, enabling multi-IP failover across speedtest CDNs.
     */
    suspend fun resolveHostAddresses(
        host: String,
        strictDoh: Boolean = true,
        overrideUrl: String? = null
    ): List<InetAddress> = resolveHostAddressesInternal(
        host = host,
        strictDoh = strictDoh,
        overrideUrl = overrideUrl,
        remainingCnameDepth = 2
    )

    private suspend fun resolveHostAddressesInternal(
        host: String,
        strictDoh: Boolean,
        overrideUrl: String?,
        remainingCnameDepth: Int
    ): List<InetAddress> {
        val cleaned = host.trim().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (cleaned.isEmpty()) {
            throw IOException("Empty hostname for DNS resolution")
        }
        if (isIpLiteral(cleaned)) {
            return listOf(InetAddress.getByName(cleaned))
        }

        val targetUrl = (overrideUrl ?: upstreamUrl).trim()
        val now = clockMillisProvider()
        val cacheKey = "${cleaned.lowercase()}|$targetUrl"
        hostAddressCache[cacheKey]?.let { cached ->
            if (cached.expiresAtMillis > now && cached.addresses.isNotEmpty()) {
                return cached.addresses
            }
        }

        val aQuery = DnsPacketParser.buildQueryPacket(cleaned, DnsPacketParser.TYPE_A)
        val aResult = resolveWireQuery(aQuery, overrideUrl = targetUrl)
        val aParsed = aResult.getOrNull()?.parsed
        val ipv4List = aParsed?.answers?.filter { ProxySecurityGuard.isValidIpv4Literal(it) }.orEmpty()
        if (ipv4List.isNotEmpty()) {
            val addrs = withContext(ProxyConcurrencyPools.controlPlaneDispatcher) {
                ipv4List.mapNotNull { ip -> runCatching { InetAddress.getByName(ip) }.getOrNull() }
            }
            if (addrs.isNotEmpty()) {
                putHostAddressCache(cacheKey, addrs, aParsed?.minTtlSeconds)
                return addrs
            }
        }

        // Fall back to AAAA only when no IPv4 record was returned
        val aaaaQuery = DnsPacketParser.buildQueryPacket(cleaned, DnsPacketParser.TYPE_AAAA)
        val aaaaResult = resolveWireQuery(aaaaQuery, overrideUrl = targetUrl)
        val aaaaParsed = aaaaResult.getOrNull()?.parsed
        val ipv6List = aaaaParsed?.answers?.filter { it.contains(':') }.orEmpty()
        if (ipv6List.isNotEmpty()) {
            val addrs = withContext(ProxyConcurrencyPools.controlPlaneDispatcher) {
                ipv6List.mapNotNull { ip -> runCatching { InetAddress.getByName(ip) }.getOrNull() }
            }
            if (addrs.isNotEmpty()) {
                putHostAddressCache(cacheKey, addrs, aaaaParsed?.minTtlSeconds)
                return addrs
            }
        }

        // If resolver returned CNAME-only answers without glue A/AAAA records, follow up to 2 hops
        if (remainingCnameDepth > 0) {
            val cnameTarget = (aParsed?.answers.orEmpty() + aaaaParsed?.answers.orEmpty())
                .map { it.trim().trimEnd('.') }
                .firstOrNull { candidate ->
                    candidate.isNotEmpty() &&
                        !candidate.equals(cleaned, ignoreCase = true) &&
                        !isIpLiteral(candidate) &&
                        !candidate.startsWith("\"")
                }
            if (cnameTarget != null) {
                val chained = runCatching {
                    resolveHostAddressesInternal(
                        host = cnameTarget,
                        strictDoh = true,
                        overrideUrl = targetUrl,
                        remainingCnameDepth = remainingCnameDepth - 1
                    )
                }.getOrNull()
                if (!chained.isNullOrEmpty()) {
                    putHostAddressCache(cacheKey, chained, aParsed?.minTtlSeconds ?: aaaaParsed?.minTtlSeconds)
                    return chained
                }
            }
        }

        if (strictDoh) {
            val reason = aResult.exceptionOrNull()?.message
                ?: aaaaResult.exceptionOrNull()?.message
                ?: "No A/AAAA records via DoH"
            throw IOException("Force DoH blocked plaintext fallback for $cleaned ($reason)")
        }

        return withContext(ProxyConcurrencyPools.controlPlaneDispatcher) {
            InetAddress.getAllByName(cleaned)
                .toList()
                .sortedBy { if (it is java.net.Inet4Address) 0 else 1 }
        }
    }

    /**
     * Resolves a hostname to a single preferred [InetAddress] using [resolveHostAddresses].
     */
    suspend fun resolveHostToInetAddress(
        host: String,
        strictDoh: Boolean = true,
        overrideUrl: String? = null
    ): InetAddress = resolveHostAddresses(host, strictDoh, overrideUrl).first()

    /**
     * Blocking convenience wrapper for synchronous/OkHttp [Dns] callers.
     */
    @Throws(UnknownHostException::class)
    fun resolveHostAddressesBlocking(
        host: String,
        strictDoh: Boolean = true,
        overrideUrl: String? = null,
        timeoutMs: Long = 10_000L
    ): List<InetAddress> {
        return try {
            runBlocking {
                withTimeout(timeoutMs) {
                    resolveHostAddresses(
                        host = host,
                        strictDoh = strictDoh,
                        overrideUrl = overrideUrl
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw UnknownHostException("DoH DNS lookup cancelled for $host").apply { initCause(ce) }
        } catch (e: Exception) {
            throw UnknownHostException("DoH DNS lookup failed for $host: ${e.message}").apply { initCause(e) }
        }
    }

    /**
     * Returns an [okhttp3.Dns] adapter backed by this [DohResolver] so OkHttp clients on the local
     * device resolve hostnames over encrypted RFC 8484 DoH while optionally honoring bypass rules.
     */
    fun asOkHttpDns(
        strictDoh: Boolean = true,
        overrideUrlProvider: (() -> String?)? = null,
        bypassMatcher: ((String) -> Boolean)? = null,
        bypassResolver: ((String) -> List<InetAddress>)? = null
    ): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val cleaned = hostname.trim()
            if (bypassMatcher?.invoke(cleaned) == true) {
                val bypassed = runCatching {
                    bypassResolver?.invoke(cleaned) ?: Dns.SYSTEM.lookup(cleaned)
                }.getOrNull()
                if (!bypassed.isNullOrEmpty()) return bypassed
            }
            return resolveHostAddressesBlocking(
                host = cleaned,
                strictDoh = strictDoh,
                overrideUrl = overrideUrlProvider?.invoke()
            )
        }
    }

    private fun putHostAddressCache(key: String, addresses: List<InetAddress>, ttlSeconds: Long?) {
        val now = clockMillisProvider()
        if (hostAddressCache.size >= MAX_CACHE_ENTRIES) {
            val iter = hostAddressCache.entries.iterator()
            while (iter.hasNext()) {
                if (iter.next().value.expiresAtMillis <= now) iter.remove()
            }
            if (hostAddressCache.size >= MAX_CACHE_ENTRIES) {
                hostAddressCache.keys.take(128).forEach { hostAddressCache.remove(it) }
            }
        }
        val ttlMs = (ttlSeconds ?: 60L).coerceIn(15L, 3600L) * 1000L
        hostAddressCache[key] = HostAddressCacheEntry(
            addresses = addresses,
            expiresAtMillis = now + ttlMs
        )
    }

    suspend fun performLookup(
        domain: String,
        qType: Int = DnsPacketParser.TYPE_A,
        providerName: String = "",
        bypassCache: Boolean = true,
        overrideUrl: String? = null
    ): DohLookupResult {
        val cleanDomain = domain.trim().removePrefix("https://").removePrefix("http://")
            .substringBefore("/").trim()
        if (cleanDomain.isEmpty()) {
            return DohLookupResult(
                domain = domain,
                recordType = DnsPacketParser.typeName(qType),
                success = false,
                providerName = providerName,
                errorMessage = "Enter a valid domain name"
            )
        }

        val queryPacket = DnsPacketParser.buildQueryPacket(cleanDomain, qType)
        val result = resolveWireQuery(
            queryPacket = queryPacket,
            bypassCache = bypassCache,
            overrideUrl = overrideUrl,
            allowFailover = false
        )
        return result.fold(
            onSuccess = { res ->
                val answers = res.parsed?.answers ?: emptyList()
                val rcode = res.parsed?.rcodeName ?: "OK"
                DohLookupResult(
                    domain = cleanDomain,
                    recordType = DnsPacketParser.typeName(qType),
                    success = (res.parsed?.rcode == 0),
                    answers = if (answers.isNotEmpty()) answers else listOf("($rcode — no records)"),
                    latencyMs = res.latencyMs,
                    fromCache = res.fromCache,
                    providerName = providerName,
                    errorMessage = if (res.parsed?.rcode != 0) "DNS status: $rcode" else null
                )
            },
            onFailure = { err ->
                DohLookupResult(
                    domain = cleanDomain,
                    recordType = DnsPacketParser.typeName(qType),
                    success = false,
                    providerName = providerName,
                    errorMessage = err.message ?: "DoH resolution failed"
                )
            }
        )
    }

    private fun evictExpired() {
        val now = clockMillisProvider()
        val iterator = cache.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.staleUntilMillis <= now) {
                iterator.remove()
            }
        }
        val hostIter = hostAddressCache.entries.iterator()
        while (hostIter.hasNext()) {
            if (hostIter.next().value.expiresAtMillis <= now) {
                hostIter.remove()
            }
        }
    }

    private fun isIpLiteral(host: String): Boolean {
        return ProxySecurityGuard.isValidIpv4Literal(host) || host.contains(':')
    }
}
