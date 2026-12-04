package com.example.network

import com.example.data.audit.AuditCategory
import com.example.data.audit.AuditLogRepository
import com.example.model.ConnectedClient
import com.example.model.DiscoverySource
import com.example.model.GatewayStatus
import com.example.model.GatewayTelemetry
import com.example.model.NetworkDeviceType
import com.example.model.ProtocolType
import com.example.model.SignalStrengthLevel
import com.example.model.ThroughputSample
import com.example.model.TrafficLogEntry
import com.example.model.TrafficStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

object GatewayTelemetryStore {

    private const val MAX_LOGS = 120
    private const val MAX_HISTORY_SAMPLES = 45
    private const val MAX_TRACKED_CLIENTS = 64
    private const val STALE_CLIENT_IDLE_MS = 15 * 60 * 1000L // 15 min idle eviction threshold

    internal class ClientMutableStats(
        val ipAddress: String,
        val colorIndex: Int,
        val activeConnections: AtomicInteger = AtomicInteger(0),
        val totalBytesUp: AtomicLong = AtomicLong(0L),
        val totalBytesDown: AtomicLong = AtomicLong(0L),
        val intervalUpBytes: AtomicLong = AtomicLong(0L),
        val intervalDownBytes: AtomicLong = AtomicLong(0L),
        val history: ConcurrentLinkedDeque<ThroughputSample> = ConcurrentLinkedDeque(),
        val protocols: MutableSet<ProtocolType> = ConcurrentHashMap.newKeySet(),
        @Volatile var currentUpBps: Long = 0L,
        @Volatile var currentDownBps: Long = 0L,
        @Volatile var lastHost: String = "",
        @Volatile var lastSeenMillis: Long = System.currentTimeMillis(),
        @Volatile var hostname: String? = null,
        @Volatile var vendorName: String? = null,
        @Volatile var deviceType: NetworkDeviceType = NetworkDeviceType.UNKNOWN,
        @Volatile var estimatedSignalDbm: Int? = null,
        @Volatile var signalStrength: SignalStrengthLevel = SignalStrengthLevel.UNKNOWN,
        @Volatile var probeLatencyMs: Long? = null,
        val openServiceHints: MutableSet<String> = ConcurrentHashMap.newKeySet(),
        @Volatile var discoverySource: DiscoverySource = DiscoverySource.PROXY_TRAFFIC
    )

    private val _telemetry = MutableStateFlow(GatewayTelemetry())
    val telemetry: StateFlow<GatewayTelemetry> = _telemetry.asStateFlow()

    private val clientMap = ConcurrentHashMap<String, ClientMutableStats>()
    private val clientColorCounter = AtomicInteger(0)
    private val logQueue = ConcurrentLinkedDeque<TrafficLogEntry>()
    private val logIdGen = AtomicLong(0L)
    private val logVersion = AtomicLong(0L)
    private var lastPublishedLogVersion: Long = -1L
    private var lastPublishedDnsTotal: Long = -1L
    private var consecutiveIdleTicks: Int = 0
    private val clientsDirty = AtomicInteger(1)

    private val activeConnCount = AtomicInteger(0)
    private val totalUpBytes = AtomicLong(0L)
    private val totalDownBytes = AtomicLong(0L)
    private val intervalUpBytes = AtomicLong(0L)
    private val intervalDownBytes = AtomicLong(0L)

    private val dnsTotal = AtomicLong(0L)
    private val dnsHits = AtomicLong(0L)
    private val dnsLatencySum = AtomicLong(0L)
    private val dnsLatencyCount = AtomicLong(0L)
    private val dnsCacheSize = AtomicInteger(0)

    private val tunnelLatencySum = AtomicLong(0L)
    private val tunnelLatencyCount = AtomicLong(0L)
    private val blockedRequestsCount = AtomicLong(0L)
    private val privacyShieldBlockedRequestsCount = AtomicLong(0L)
    private val httpKeepAliveReused = AtomicLong(0L)
    private val dohFailoverCount = AtomicLong(0L)

    @Volatile
    private var activeFailoverDohName: String? = null

    @Volatile
    var loopbackIsolationEnabled: Boolean = false

    @Volatile
    var auditLoggingEnabled: Boolean = false

    fun isLoopbackClient(clientIp: String): Boolean {
        val clean = clientIp.trim().lowercase()
        return clean == "127.0.0.1" ||
            clean.startsWith("127.") ||
            clean == "::1" ||
            clean == "0:0:0:0:0:0:0:1" ||
            clean == "0.0.0.0" ||
            clean == "unknown" ||
            clean.isEmpty()
    }

    fun shouldIsolateLoopback(clientIp: String): Boolean {
        val clean = clientIp.trim().lowercase()
        if (clean.isEmpty() || clean == "unknown" || clean == "0.0.0.0") return true
        return loopbackIsolationEnabled && isLoopbackClient(clean)
    }

    @Volatile
    private var auditRepository: AuditLogRepository? = null

    @Volatile
    private var auditRepositoryProvider: (() -> AuditLogRepository)? = null

    @Volatile
    private var httpPoolStatsProvider: (() -> UpstreamPoolStats?)? = null

    @Volatile
    private var trafficActivityListener: (() -> Unit)? = null

    @Volatile
    private var lastIntervalDrainMs: Long = 0L

    private val pendingAuditUpBytes = AtomicLong(0L)
    private val pendingAuditDownBytes = AtomicLong(0L)
    private val pendingAuditPeakClients = AtomicInteger(0)
    private val auditTickCounter = AtomicInteger(0)

    fun attachAuditRepository(repository: AuditLogRepository) {
        auditRepository = repository
    }

    fun attachAuditRepositoryProvider(provider: (() -> AuditLogRepository)?) {
        auditRepositoryProvider = provider
    }

    private fun resolveAuditRepositoryIfEnabled(): AuditLogRepository? {
        if (!auditLoggingEnabled) return null
        return auditRepository ?: auditRepositoryProvider?.invoke()?.also { auditRepository = it }
    }

    fun attachHttpPoolStatsProvider(provider: (() -> UpstreamPoolStats?)?) {
        httpPoolStatsProvider = provider
    }

    fun attachTrafficActivityListener(listener: (() -> Unit)?) {
        trafficActivityListener = listener
    }

    fun recordPolicyAuditEvent(target: String, detail: String) {
        resolveAuditRepositoryIfEnabled()?.recordEventAsync(
            category = AuditCategory.POLICY,
            protocol = ProtocolType.HTTPS,
            status = TrafficStatus.RESOLVED,
            clientIp = "127.0.0.1",
            clientMac = null,
            target = target,
            detail = detail,
            latencyMs = null,
            bytesTransferred = 0L
        )
    }

    fun flushPendingAuditVolume() {
        if (!auditLoggingEnabled) {
            pendingAuditUpBytes.set(0L)
            pendingAuditDownBytes.set(0L)
            pendingAuditPeakClients.set(0)
            return
        }
        val repo = resolveAuditRepositoryIfEnabled() ?: return
        val up = pendingAuditUpBytes.getAndSet(0L)
        val down = pendingAuditDownBytes.getAndSet(0L)
        val peak = pendingAuditPeakClients.getAndSet(0)
        if (up > 0L || down > 0L || peak > 0) {
            repo.recordVolumeDeltaAsync(
                timestampMillis = System.currentTimeMillis(),
                upBytes = up,
                downBytes = down,
                activeClients = peak
            )
        }
    }

    private fun getOrCreateClient(clientIp: String): ClientMutableStats {
        clientMap[clientIp]?.let { return it }
        if (clientMap.size >= MAX_TRACKED_CLIENTS) {
            evictStaleClients(minIdleMs = 60_000L, targetMax = MAX_TRACKED_CLIENTS - 1)
        }
        return clientMap.computeIfAbsent(clientIp) { ip ->
            ClientMutableStats(
                ipAddress = ip,
                colorIndex = clientColorCounter.getAndIncrement()
            )
        }
    }

    fun trackedClientCount(): Int = clientMap.size

    fun trimMemory(aggressive: Boolean): Int {
        val minIdleMs = if (aggressive) 30_000L else 5 * 60 * 1000L
        val targetClients = if (aggressive) 16 else 40
        val evicted = evictStaleClients(minIdleMs = minIdleMs, targetMax = targetClients)
        val logCap = if (aggressive) 40 else 80
        while (logQueue.size > logCap) {
            logQueue.pollLast()
        }
        logVersion.incrementAndGet()
        if (aggressive) {
            NeighborArpResolver.trimCache()
        }
        FairQosScheduler.pruneIdleClients(force = true)
        clientsDirty.set(1)
        return evicted
    }

    private fun evictStaleClients(minIdleMs: Long, targetMax: Int): Int {
        val now = System.currentTimeMillis()
        var evicted = 0
        // First pass: drop idle clients older than minIdleMs
        val idleCandidates = clientMap.values
            .filter { it.activeConnections.get() <= 0 && (now - it.lastSeenMillis) >= minIdleMs }
            .sortedBy { it.lastSeenMillis }
        for (c in idleCandidates) {
            if (clientMap.size <= targetMax && (now - c.lastSeenMillis) < STALE_CLIENT_IDLE_MS) break
            if (clientMap.remove(c.ipAddress, c)) {
                evicted++
            }
        }
        // Hard cap fallback: if still above MAX_TRACKED_CLIENTS, evict oldest idle entries
        if (clientMap.size > MAX_TRACKED_CLIENTS) {
            val oldest = clientMap.values
                .filter { it.activeConnections.get() <= 0 }
                .sortedBy { it.lastSeenMillis }
            for (c in oldest) {
                if (clientMap.size <= MAX_TRACKED_CLIENTS) break
                if (clientMap.remove(c.ipAddress, c)) {
                    evicted++
                }
            }
        }
        return evicted
    }

    fun setStatus(
        status: GatewayStatus,
        errorMessage: String? = null,
        httpRunning: Boolean = _telemetry.value.httpRunning,
        socksRunning: Boolean = _telemetry.value.socksRunning,
        dnsRunning: Boolean = _telemetry.value.dnsRunning,
        preserveUptime: Boolean = false
    ) {
        val isStopping = status == GatewayStatus.STOPPED || status == GatewayStatus.ERROR
        if (isStopping || (status == GatewayStatus.STARTING && !preserveUptime)) {
            lastIntervalDrainMs = 0L
        }
        if (isStopping) {
            activeFailoverDohName = null
            activeConnCount.set(0)
            intervalUpBytes.set(0L)
            intervalDownBytes.set(0L)
            clientMap.values.forEach { stats ->
                stats.activeConnections.set(0)
                stats.intervalUpBytes.set(0L)
                stats.intervalDownBytes.set(0L)
                stats.currentUpBps = 0L
                stats.currentDownBps = 0L
            }
        }
        val startedAt = when (status) {
            GatewayStatus.RUNNING -> _telemetry.value.startedAtMillis ?: System.currentTimeMillis()
            GatewayStatus.STARTING -> if (preserveUptime) _telemetry.value.startedAtMillis else null
            GatewayStatus.STOPPED, GatewayStatus.ERROR -> null
        }
        _telemetry.update { current ->
            val updatedClients = if (isStopping) {
                current.clients.map { it.copy(activeConnections = 0, currentUpBps = 0L, currentDownBps = 0L) }
            } else {
                current.clients
            }
            current.copy(
                status = status,
                errorMessage = errorMessage,
                startedAtMillis = startedAt,
                uptimeSeconds = if (startedAt != null) {
                    ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
                } else {
                    0L
                },
                activeConnections = if (isStopping) 0 else current.activeConnections,
                currentUpBps = if (isStopping) 0L else current.currentUpBps,
                currentDownBps = if (isStopping) 0L else current.currentDownBps,
                httpRunning = httpRunning,
                socksRunning = socksRunning,
                dnsRunning = dnsRunning,
                clients = updatedClients,
                httpPoolActiveCount = if (isStopping) 0 else current.httpPoolActiveCount,
                activeFailoverDohName = if (isStopping) null else current.activeFailoverDohName
            )
        }
        clientsDirty.set(1)
    }

    fun recordHttpKeepAliveReuse() {
        httpKeepAliveReused.incrementAndGet()
        clientsDirty.set(1)
    }

    fun recordDohFailover(providerName: String) {
        dohFailoverCount.incrementAndGet()
        activeFailoverDohName = providerName.takeIf { it.isNotBlank() }
        clientsDirty.set(1)
    }

    fun clearDohFailover() {
        activeFailoverDohName = null
        clientsDirty.set(1)
    }

    fun onConnectionOpened(
        clientIp: String,
        protocol: ProtocolType,
        target: String,
        connectLatencyMs: Long? = null
    ) {
        activeConnCount.incrementAndGet()
        clientsDirty.set(1)
        trafficActivityListener?.invoke()
        if (connectLatencyMs != null && connectLatencyMs > 0) {
            tunnelLatencySum.addAndGet(connectLatencyMs)
            tunnelLatencyCount.incrementAndGet()
        }
        if (shouldIsolateLoopback(clientIp)) return
        val stats = getOrCreateClient(clientIp)
        stats.activeConnections.incrementAndGet()
        stats.protocols.add(protocol)
        stats.lastHost = target
        stats.discoverySource = DiscoverySource.PROXY_TRAFFIC
        stats.lastSeenMillis = System.currentTimeMillis()
    }

    /**
     * Upserts a local network node discovered by [LocalNetworkScanner] / [NetworkDiscoveryService].
     * Enriches existing proxy clients with hostname, vendor, device type, and signal strength
     * without clobbering active proxy tunnel counts or bandwidth totals.
     */
    fun upsertDiscoveredNode(
        ipAddress: String,
        macAddress: String? = null,
        hostname: String? = null,
        vendorName: String? = null,
        deviceType: NetworkDeviceType = NetworkDeviceType.UNKNOWN,
        estimatedSignalDbm: Int? = null,
        signalStrength: SignalStrengthLevel? = null,
        probeLatencyMs: Long? = null,
        openServiceHints: Set<String> = emptySet(),
        discoverySource: DiscoverySource = DiscoverySource.LAN_SCAN,
        refreshLastSeen: Boolean = true,
        publishUpdate: Boolean = true
    ) {
        val cleanIp = ipAddress.trim()
        if (shouldIsolateLoopback(cleanIp)) return

        val existed = clientMap.containsKey(cleanIp)
        val stats = getOrCreateClient(cleanIp)

        if (!existed) {
            stats.discoverySource = discoverySource
        } else if (stats.activeConnections.get() == 0 && stats.protocols.isEmpty() &&
            stats.totalBytesUp.get() == 0L && stats.totalBytesDown.get() == 0L
        ) {
            stats.discoverySource = discoverySource
        }

        if (!hostname.isNullOrBlank()) {
            stats.hostname = hostname.trim()
        }
        if (!vendorName.isNullOrBlank()) {
            stats.vendorName = vendorName.trim()
        }
        if (deviceType != NetworkDeviceType.UNKNOWN) {
            stats.deviceType = deviceType
        }
        if (estimatedSignalDbm != null) {
            stats.estimatedSignalDbm = estimatedSignalDbm
        }
        if (signalStrength != null && signalStrength != SignalStrengthLevel.UNKNOWN) {
            stats.signalStrength = signalStrength
        }
        if (probeLatencyMs != null && probeLatencyMs >= 0L) {
            stats.probeLatencyMs = probeLatencyMs
        }
        if (openServiceHints.isNotEmpty()) {
            stats.openServiceHints.addAll(openServiceHints)
        }
        if (!macAddress.isNullOrBlank() && NeighborArpResolver.resolveMac(cleanIp) == null) {
            NeighborArpResolver.bindManualMac(cleanIp, macAddress)
        }
        if (refreshLastSeen || !existed) {
            stats.lastSeenMillis = System.currentTimeMillis()
        }
        clientsDirty.set(1)
        if (publishUpdate) {
            refreshClientMetadata()
        }
    }

    /**
     * Evicts passive LAN-discovered nodes that have never routed proxy traffic and have not
     * responded to probes within [maxStaleMs], preventing vanished devices from lingering forever.
     */
    fun pruneStaleDiscoveredNodes(maxStaleMs: Long = 3 * 60 * 1000L): Int {
        val now = System.currentTimeMillis()
        var removed = 0
        for (stats in clientMap.values) {
            val isPassiveOnly = stats.discoverySource != DiscoverySource.PROXY_TRAFFIC &&
                stats.activeConnections.get() == 0 &&
                stats.totalBytesUp.get() == 0L &&
                stats.totalBytesDown.get() == 0L &&
                stats.protocols.isEmpty()
            if (isPassiveOnly && (now - stats.lastSeenMillis) > maxStaleMs) {
                if (clientMap.remove(stats.ipAddress, stats)) {
                    removed++
                }
            }
        }
        if (removed > 0) {
            clientsDirty.set(1)
            refreshClientMetadata()
        }
        return removed
    }

    fun onConnectionClosed(clientIp: String) {
        activeConnCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        clientsDirty.set(1)
        if (!shouldIsolateLoopback(clientIp)) {
            clientMap[clientIp]?.activeConnections?.updateAndGet { (it - 1).coerceAtLeast(0) }
        }
    }

    /**
     * Pre-resolved per-stream byte accounting handle avoiding per-chunk `trim().lowercase()`
     * and `ConcurrentHashMap` lookups inside high-speed TCP relay loops.
     */
    class ClientByteRecorder internal constructor(
        private val clientIp: String,
        private val alwaysIgnored: Boolean,
        private val isLoopback: Boolean,
        @Volatile private var cachedStats: ClientMutableStats?
    ) {
        private var chunkCounter: Int = 0

        fun record(upBytes: Long, downBytes: Long) {
            if (upBytes > 0L) {
                totalUpBytes.addAndGet(upBytes)
                intervalUpBytes.addAndGet(upBytes)
            }
            if (downBytes > 0L) {
                totalDownBytes.addAndGet(downBytes)
                intervalDownBytes.addAndGet(downBytes)
            }
            if (alwaysIgnored || (isLoopback && loopbackIsolationEnabled)) return
            val stats = cachedStats ?: getOrCreateClient(clientIp).also { cachedStats = it }
            if (upBytes > 0L) {
                stats.totalBytesUp.addAndGet(upBytes)
                stats.intervalUpBytes.addAndGet(upBytes)
            }
            if (downBytes > 0L) {
                stats.totalBytesDown.addAndGet(downBytes)
                stats.intervalDownBytes.addAndGet(downBytes)
            }
            // Refresh lastSeenMillis on first chunk and every 8 chunks to cut clock reads in hot loops
            if ((chunkCounter++ and 7) == 0) {
                stats.lastSeenMillis = System.currentTimeMillis()
                trafficActivityListener?.invoke()
            }
        }
    }

    fun resolveByteRecorder(clientIp: String): ClientByteRecorder {
        val clean = clientIp.trim().lowercase()
        val alwaysIgnored = clean.isEmpty() || clean == "unknown" || clean == "0.0.0.0"
        val isLoopback = !alwaysIgnored && isLoopbackClient(clean)
        val initialStats = if (!alwaysIgnored && !(isLoopback && loopbackIsolationEnabled)) {
            getOrCreateClient(clientIp)
        } else {
            null
        }
        return ClientByteRecorder(
            clientIp = clientIp,
            alwaysIgnored = alwaysIgnored,
            isLoopback = isLoopback,
            cachedStats = initialStats
        )
    }

    /**
     * Ultra-lightweight hot-path byte accounting for both global and per-device telemetry.
     */
    fun recordBytes(clientIp: String, upBytes: Long, downBytes: Long) {
        if (upBytes > 0L) {
            totalUpBytes.addAndGet(upBytes)
            intervalUpBytes.addAndGet(upBytes)
        }
        if (downBytes > 0L) {
            totalDownBytes.addAndGet(downBytes)
            intervalDownBytes.addAndGet(downBytes)
        }
        if (upBytes > 0L || downBytes > 0L) {
            trafficActivityListener?.invoke()
        }
        if (shouldIsolateLoopback(clientIp)) return
        val stats = getOrCreateClient(clientIp)
        if (upBytes > 0L) {
            stats.totalBytesUp.addAndGet(upBytes)
            stats.intervalUpBytes.addAndGet(upBytes)
        }
        if (downBytes > 0L) {
            stats.totalBytesDown.addAndGet(downBytes)
            stats.intervalDownBytes.addAndGet(downBytes)
        }
        stats.lastSeenMillis = System.currentTimeMillis()
    }

    fun recordDnsActivity(
        clientIp: String,
        domain: String,
        qTypeName: String,
        status: TrafficStatus,
        latencyMs: Long,
        detail: String,
        fromCache: Boolean,
        cacheSize: Int
    ) {
        trafficActivityListener?.invoke()
        dnsTotal.incrementAndGet()
        if (fromCache) {
            dnsHits.incrementAndGet()
        } else if (status == TrafficStatus.RESOLVED && latencyMs >= 0) {
            dnsLatencySum.addAndGet(latencyMs)
            dnsLatencyCount.incrementAndGet()
        }
        dnsCacheSize.set(cacheSize)

        if (!shouldIsolateLoopback(clientIp)) {
            val stats = getOrCreateClient(clientIp)
            stats.protocols.add(ProtocolType.DOH)
            stats.lastHost = domain
            stats.lastSeenMillis = System.currentTimeMillis()
        }

        addLog(
            clientIp = clientIp,
            protocol = ProtocolType.DOH,
            target = "$domain ($qTypeName)",
            detail = detail,
            status = status,
            latencyMs = latencyMs
        )
    }

    fun updateDnsCacheSize(size: Int) {
        dnsCacheSize.set(size)
        if (size == 0) {
            _telemetry.update { current ->
                if (current.dnsCacheEntries == 0) current else current.copy(dnsCacheEntries = 0)
            }
        } else {
            clientsDirty.set(1)
        }
    }

    fun addLog(
        clientIp: String,
        protocol: ProtocolType,
        target: String,
        detail: String,
        status: TrafficStatus,
        latencyMs: Long? = null,
        bytesTransferred: Long = 0L
    ) {
        if (status == TrafficStatus.BLOCKED) {
            blockedRequestsCount.incrementAndGet()
            if (detail.contains("Privacy Shield", ignoreCase = true)) {
                privacyShieldBlockedRequestsCount.incrementAndGet()
            }
        }
        val entry = TrafficLogEntry(
            id = logIdGen.incrementAndGet(),
            timestampMillis = System.currentTimeMillis(),
            clientIp = clientIp,
            protocol = protocol,
            target = target,
            detail = detail,
            status = status,
            latencyMs = latencyMs,
            bytesTransferred = bytesTransferred
        )
        logQueue.addFirst(entry)
        while (logQueue.size > MAX_LOGS) {
            logQueue.pollLast()
        }
        logVersion.incrementAndGet()

        if (auditLoggingEnabled) {
            val auditCategory = when {
                status == TrafficStatus.BLOCKED -> AuditCategory.BLOCKED
                protocol == ProtocolType.DOH -> AuditCategory.DNS
                else -> AuditCategory.CONNECTION
            }
            resolveAuditRepositoryIfEnabled()?.recordEventAsync(
                timestampMillis = entry.timestampMillis,
                category = auditCategory,
                protocol = protocol,
                status = status,
                clientIp = clientIp,
                clientMac = NeighborArpResolver.resolveMac(clientIp),
                target = target,
                detail = detail,
                latencyMs = latencyMs,
                bytesTransferred = bytesTransferred
            )
        }
    }

    fun publishSecondTick(
        allowIdleSkip: Boolean = false,
        elapsedMsOverride: Long? = null
    ): Boolean {
        val now = System.currentTimeMillis()
        val rawElapsedMs = elapsedMsOverride
            ?: if (lastIntervalDrainMs > 0L) (now - lastIntervalDrainMs).coerceAtLeast(1L) else 1_000L
        lastIntervalDrainMs = now
        val rateWindowMs = if (rawElapsedMs >= 1_500L) rawElapsedMs else 1_000L

        val rawUp = intervalUpBytes.getAndSet(0L)
        val rawDown = intervalDownBytes.getAndSet(0L)
        val upBps = (rawUp * 1000L) / rateWindowMs
        val downBps = (rawDown * 1000L) / rateWindowMs
        val activeConns = activeConnCount.get()
        val currentLogVer = logVersion.get()
        val currentDnsTotal = dnsTotal.get()
        val currentSnap = _telemetry.value

        val isCompletelyIdle = rawUp == 0L &&
            rawDown == 0L &&
            activeConns == 0 &&
            currentSnap.currentUpBps == 0L &&
            currentSnap.currentDownBps == 0L &&
            currentSnap.activeConnections == 0 &&
            currentLogVer == lastPublishedLogVersion &&
            currentDnsTotal == lastPublishedDnsTotal &&
            clientsDirty.get() == 0

        if (isCompletelyIdle) {
            // Skip redundant full client/history snapshot rebuilds on idle cycles (emit periodically for uptime)
            if (allowIdleSkip && ++consecutiveIdleTicks < 5) {
                val tick = auditTickCounter.incrementAndGet()
                if (tick % 30 == 0) {
                    FairQosScheduler.pruneIdleClients()
                    if (clientMap.size > 16) {
                        evictStaleClients(minIdleMs = STALE_CLIENT_IDLE_MS, targetMax = 32)
                    }
                }
                return false
            }
            consecutiveIdleTicks = 0
        } else {
            consecutiveIdleTicks = 0
            clientsDirty.set(0)
        }

        lastPublishedDnsTotal = currentDnsTotal
        val avgDnsLat = dnsLatencyCount.get().let { cnt ->
            if (cnt > 0) dnsLatencySum.get() / cnt else 0L
        }
        val avgTunnelLat = tunnelLatencyCount.get().let { cnt ->
            if (cnt > 0) tunnelLatencySum.get() / cnt else 0L
        }

        val clientsSnapshot = clientMap.values
            .filterNot { shouldIsolateLoopback(it.ipAddress) }
            .map { stats ->
                val rawClientUp = stats.intervalUpBytes.getAndSet(0L)
                val rawClientDown = stats.intervalDownBytes.getAndSet(0L)
                val clientUp = (rawClientUp * 1000L) / rateWindowMs
                val clientDown = (rawClientDown * 1000L) / rateWindowMs
                stats.currentUpBps = clientUp
                stats.currentDownBps = clientDown
                stats.history.addLast(ThroughputSample(now, clientUp, clientDown))
                while (stats.history.size > MAX_HISTORY_SAMPLES) {
                    stats.history.pollFirst()
                }
                ConnectedClient(
                    ipAddress = stats.ipAddress,
                    macAddress = NeighborArpResolver.resolveMac(stats.ipAddress),
                    activeConnections = stats.activeConnections.get(),
                    totalBytesUp = stats.totalBytesUp.get(),
                    totalBytesDown = stats.totalBytesDown.get(),
                    currentUpBps = clientUp,
                    currentDownBps = clientDown,
                    bandwidthHistory = stats.history.toList(),
                    protocols = stats.protocols.toSet(),
                    lastHost = stats.lastHost,
                    lastSeenMillis = stats.lastSeenMillis,
                    colorIndex = stats.colorIndex,
                    priority = FairQosScheduler.priorityFor(stats.ipAddress),
                    qosLane = FairQosScheduler.clientLane(stats.ipAddress),
                    hostname = stats.hostname,
                    vendorName = stats.vendorName,
                    deviceType = stats.deviceType,
                    estimatedSignalDbm = stats.estimatedSignalDbm,
                    signalStrength = stats.signalStrength,
                    probeLatencyMs = stats.probeLatencyMs,
                    openServiceHints = stats.openServiceHints.toSet(),
                    discoverySource = stats.discoverySource
                )
            }
            .sortedWith(
                compareByDescending<ConnectedClient> { it.activeConnections > 0 }
                    .thenByDescending { it.currentTotalBps }
                    .thenByDescending { it.totalBytes > 0L }
                    .thenByDescending { it.lastSeenMillis }
            )

        val updatedLogs = if (currentLogVer != lastPublishedLogVersion) {
            lastPublishedLogVersion = currentLogVer
            logQueue.toList()
        } else {
            null
        }

        val poolStats = runCatching { httpPoolStatsProvider?.invoke() }.getOrNull()

        _telemetry.update { current ->
            val uptime = current.startedAtMillis?.let { ((now - it) / 1000L).coerceAtLeast(0L) } ?: 0L
            val nextHistory = (current.throughputHistory + ThroughputSample(now, upBps, downBps))
                .takeLast(MAX_HISTORY_SAMPLES)
            current.copy(
                uptimeSeconds = uptime,
                activeConnections = activeConns,
                totalBytesUp = totalUpBytes.get(),
                totalBytesDown = totalDownBytes.get(),
                currentUpBps = upBps,
                currentDownBps = downBps,
                throughputHistory = nextHistory,
                dnsQueriesTotal = currentDnsTotal,
                dnsCacheHits = dnsHits.get(),
                dnsCacheEntries = dnsCacheSize.get(),
                avgDnsLatencyMs = avgDnsLat,
                avgTunnelLatencyMs = avgTunnelLat,
                blockedCount = blockedRequestsCount.get(),
                privacyShieldBlockedCount = privacyShieldBlockedRequestsCount.get(),
                clients = clientsSnapshot,
                logs = updatedLogs ?: current.logs,
                qosSnapshot = FairQosScheduler.snapshot(),
                httpKeepAliveReusedCount = httpKeepAliveReused.get(),
                httpPoolActiveCount = poolStats?.activePooled ?: current.httpPoolActiveCount,
                httpPoolMaxTotal = poolStats?.maxTotal ?: current.httpPoolMaxTotal,
                httpPoolHitRatePercent = poolStats?.hitRatePercent ?: current.httpPoolHitRatePercent,
                httpPoolEvictions = poolStats?.totalEvictions ?: current.httpPoolEvictions,
                dohFailoverCount = dohFailoverCount.get(),
                activeFailoverDohName = activeFailoverDohName
            )
        }

        val tick = auditTickCounter.incrementAndGet()
        if (auditLoggingEnabled) {
            // Batch data volume deltas to Room every 5 updates when Audit Vault logging is ON
            if (rawUp > 0L) pendingAuditUpBytes.addAndGet(rawUp)
            if (rawDown > 0L) pendingAuditDownBytes.addAndGet(rawDown)
            val activeClientCount = clientsSnapshot.count { it.activeConnections > 0 }
            pendingAuditPeakClients.updateAndGet { maxOf(it, activeClientCount) }
            if (tick % 5 == 0) {
                flushPendingAuditVolume()
            }
        }
        if (tick % 30 == 0) {
            FairQosScheduler.pruneIdleClients()
            if (clientMap.size > 16) {
                evictStaleClients(minIdleMs = STALE_CLIENT_IDLE_MS, targetMax = 32)
            }
        }
        return true
    }

    /**
     * Re-publishes client metadata (such as newly bound hardware MAC addresses or QoS priority
     * changes) without draining the 1-second bandwidth interval accumulators.
     */
    fun refreshClientMetadata() {
        val snapshot = clientMap.values
            .filterNot { shouldIsolateLoopback(it.ipAddress) }
            .map { stats ->
                ConnectedClient(
                    ipAddress = stats.ipAddress,
                    macAddress = NeighborArpResolver.resolveMac(stats.ipAddress),
                    activeConnections = stats.activeConnections.get(),
                    totalBytesUp = stats.totalBytesUp.get(),
                    totalBytesDown = stats.totalBytesDown.get(),
                    currentUpBps = stats.currentUpBps,
                    currentDownBps = stats.currentDownBps,
                    bandwidthHistory = stats.history.toList(),
                    protocols = stats.protocols.toSet(),
                    lastHost = stats.lastHost,
                    lastSeenMillis = stats.lastSeenMillis,
                    colorIndex = stats.colorIndex,
                    priority = FairQosScheduler.priorityFor(stats.ipAddress),
                    qosLane = FairQosScheduler.clientLane(stats.ipAddress),
                    hostname = stats.hostname,
                    vendorName = stats.vendorName,
                    deviceType = stats.deviceType,
                    estimatedSignalDbm = stats.estimatedSignalDbm,
                    signalStrength = stats.signalStrength,
                    probeLatencyMs = stats.probeLatencyMs,
                    openServiceHints = stats.openServiceHints.toSet(),
                    discoverySource = stats.discoverySource
                )
            }
            .sortedWith(
                compareByDescending<ConnectedClient> { it.activeConnections > 0 }
                    .thenByDescending { it.currentTotalBps }
                    .thenByDescending { it.totalBytes > 0L }
                    .thenByDescending { it.lastSeenMillis }
            )
        _telemetry.update { it.copy(clients = snapshot, qosSnapshot = FairQosScheduler.snapshot()) }
        clientsDirty.set(1)
    }

    fun clearLogs() {
        logQueue.clear()
        logVersion.incrementAndGet()
        clientsDirty.set(1)
        _telemetry.update { it.copy(logs = emptyList()) }
    }
}
