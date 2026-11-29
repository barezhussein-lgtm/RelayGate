package com.example.data.audit

import android.content.Context
import com.example.model.ProtocolType
import com.example.model.TrafficStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

/**
 * Repository encapsulating RelayGate's local-only, AES-256-GCM encrypted and SHA-256 hash-chained
 * activity audit log and persistent data volume trend aggregation.
 *
 * Memory & Freeze Hardening:
 * - Bounded Channel (512 cap, DROP_OLDEST) prevents unbounded coroutine/RAM buildup under traffic bursts.
 * - Single dedicated sequential batch writer flushes up to 32 events (or every 750ms) inside a single
 *   Room batch insert while caching the latest SHA-256 chain hash in memory.
 * - Bounded LRU cache (400 entries) avoids re-decrypting unchanged AES-256-GCM rows on UI refresh.
 */
class AuditLogRepository private constructor(
    private val dao: AuditDao
) {
    private data class PendingAuditEvent(
        val timestampMillis: Long,
        val category: AuditCategory,
        val protocol: ProtocolType,
        val status: TrafficStatus,
        val clientIp: String,
        val clientMac: String?,
        val target: String,
        val detail: String,
        val latencyMs: Long?,
        val bytesTransferred: Long
    )

    private sealed interface WriterCommand {
        data class Event(val payload: PendingAuditEvent) : WriterCommand
        data class Flush(val signal: CompletableDeferred<Unit>?) : WriterCommand
    }

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeChainMutex = Mutex()
    private val writeCounter = AtomicInteger(0)
    private val pendingCounter = AtomicInteger(0)

    @Volatile
    private var cachedLatestHash: String? = null

    private val commandChannel = Channel<WriterCommand>(
        capacity = CHANNEL_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    // Bounded LRU cache for decrypted AuditLogRecord UI rows (prevents AES re-decryption storms)
    private val decryptCache: MutableMap<Long, AuditLogRecord> = Collections.synchronizedMap(
        object : LinkedHashMap<Long, AuditLogRecord>(DECRYPT_CACHE_CAP, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, AuditLogRecord>?): Boolean {
                return size > DECRYPT_CACHE_CAP
            }
        }
    )

    init {
        startBatchWriter()
    }

    val recentEvents: Flow<List<AuditLogRecord>> = dao.observeRecentEvents(MAX_UI_EVENTS)
        .map { entities -> entities.map { decryptEntityCached(it) } }
        .flowOn(Dispatchers.Default)

    val vaultSummary: Flow<AuditVaultSummary> = combine(
        dao.observeEventCounts(),
        dao.observeVolumeTotals()
    ) { counts, volume ->
        AuditVaultSummary(
            totalEvents = counts.totalEvents,
            connectionEvents = counts.connectionEvents,
            blockedEvents = counts.blockedEvents,
            dnsEvents = counts.dnsEvents,
            policyEvents = counts.policyEvents,
            totalBytesUp = volume.totalBytesUp,
            totalBytesDown = volume.totalBytesDown,
            oldestEventMillis = counts.oldestEventMillis,
            latestEventMillis = counts.latestEventMillis
        )
    }

    fun observeVolumeTrends(range: AuditTrendRange): Flow<List<DataVolumeTrendPoint>> {
        val initialSince = System.currentTimeMillis() - range.windowMillis
        return dao.observeBucketsSince(initialSince)
            .map { rawBuckets ->
                val rollingSince = System.currentTimeMillis() - range.windowMillis
                val inWindow = rawBuckets.filter { it.bucketStartMillis >= rollingSince }
                aggregateBuckets(inWindow, range)
            }
            .flowOn(Dispatchers.Default)
    }

    fun pendingQueueSize(): Int = pendingCounter.get().coerceIn(0, CHANNEL_CAPACITY)

    fun requestFlushAsync() {
        commandChannel.trySend(WriterCommand.Flush(null))
    }

    suspend fun flushPendingQueue() {
        val deferred = CompletableDeferred<Unit>()
        if (commandChannel.trySend(WriterCommand.Flush(deferred)).isSuccess) {
            withTimeoutOrNull(3_000L) { deferred.await() }
        }
    }

    /**
     * Zero-coroutine, non-blocking enqueue from network threads into the bounded audit channel.
     * Drops oldest queued event only if bursts exceed [CHANNEL_CAPACITY] so RAM stays strictly capped.
     */
    fun recordEventAsync(
        timestampMillis: Long = System.currentTimeMillis(),
        category: AuditCategory,
        protocol: ProtocolType,
        status: TrafficStatus,
        clientIp: String,
        clientMac: String?,
        target: String,
        detail: String,
        latencyMs: Long? = null,
        bytesTransferred: Long = 0L
    ) {
        val event = PendingAuditEvent(
            timestampMillis = timestampMillis,
            category = category,
            protocol = protocol,
            status = status,
            clientIp = clientIp,
            clientMac = clientMac,
            target = target.take(256),
            detail = detail.take(256),
            latencyMs = latencyMs,
            bytesTransferred = bytesTransferred
        )
        if (commandChannel.trySend(WriterCommand.Event(event)).isSuccess) {
            pendingCounter.updateAndGet { (it + 1).coerceAtMost(CHANNEL_CAPACITY) }
        }
    }

    private fun startBatchWriter() {
        ioScope.launch {
            val batch = ArrayList<PendingAuditEvent>(MAX_BATCH_SIZE)
            val flushSignals = ArrayList<CompletableDeferred<Unit>>(4)

            while (isActive) {
                val first = commandChannel.receiveCatching().getOrNull() ?: break
                when (first) {
                    is WriterCommand.Event -> batch.add(first.payload)
                    is WriterCommand.Flush -> first.signal?.let { flushSignals.add(it) }
                }

                // Coalesce additional arriving events for up to BATCH_WINDOW_MS or MAX_BATCH_SIZE
                val deadline = System.currentTimeMillis() + BATCH_WINDOW_MS
                while (batch.size < MAX_BATCH_SIZE && flushSignals.isEmpty()) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0L) break
                    val next = withTimeoutOrNull(remaining) {
                        commandChannel.receiveCatching().getOrNull()
                    } ?: break
                    when (next) {
                        is WriterCommand.Event -> batch.add(next.payload)
                        is WriterCommand.Flush -> next.signal?.let { flushSignals.add(it) }
                    }
                }

                if (batch.isNotEmpty()) {
                    val drainedCount = batch.size
                    runCatching { persistBatch(batch) }
                    pendingCounter.updateAndGet { (it - drainedCount).coerceAtLeast(0) }
                    batch.clear()
                }
                if (flushSignals.isNotEmpty()) {
                    flushSignals.forEach { it.complete(Unit) }
                    flushSignals.clear()
                }
            }
        }
    }

    private suspend fun persistBatch(events: List<PendingAuditEvent>) {
        if (events.isEmpty()) return

        // Encrypt payloads outside DB lock
        val encryptedPayloads = events.map { ev ->
            AuditCryptoEngine.encryptPayload(
                AuditSensitivePayload(
                    clientIp = ev.clientIp,
                    clientMac = ev.clientMac,
                    target = ev.target,
                    detail = ev.detail
                )
            )
        }

        // Coalesce minute-bucket deltas across the entire batch so Room does 1 upsert per minute
        data class BucketAcc(var conn: Int = 0, var blocked: Int = 0, var dns: Int = 0)
        val bucketDeltas = LinkedHashMap<Long, BucketAcc>()

        writeChainMutex.withLock {
            var prevHash = cachedLatestHash
                ?: dao.getLatestEvent()?.entryHash
                ?: AuditCryptoEngine.GENESIS_HASH

            val entities = ArrayList<AuditEventEntity>(events.size)
            for (i in events.indices) {
                val ev = events[i]
                val encrypted = encryptedPayloads[i]
                val entryHash = AuditCryptoEngine.computeEntryHash(
                    previousHash = prevHash,
                    timestampMillis = ev.timestampMillis,
                    category = ev.category.id,
                    protocol = ev.protocol.name,
                    status = ev.status.name,
                    encryptedPayload = encrypted,
                    bytesTransferred = ev.bytesTransferred,
                    latencyMs = ev.latencyMs
                )
                entities.add(
                    AuditEventEntity(
                        timestampMillis = ev.timestampMillis,
                        category = ev.category.id,
                        protocol = ev.protocol.name,
                        status = ev.status.name,
                        encryptedPayload = encrypted,
                        latencyMs = ev.latencyMs,
                        bytesTransferred = ev.bytesTransferred,
                        previousHash = prevHash,
                        entryHash = entryHash
                    )
                )
                prevHash = entryHash

                val minuteBucket = alignToMinute(ev.timestampMillis)
                val acc = bucketDeltas.getOrPut(minuteBucket) { BucketAcc() }
                when (ev.category) {
                    AuditCategory.CONNECTION -> acc.conn++
                    AuditCategory.BLOCKED -> acc.blocked++
                    AuditCategory.DNS -> acc.dns++
                    AuditCategory.POLICY -> Unit
                }
            }

            dao.insertEvents(entities)
            cachedLatestHash = prevHash

            for ((bucketStart, acc) in bucketDeltas) {
                if (acc.conn > 0 || acc.blocked > 0 || acc.dns > 0) {
                    dao.recordVolumeDelta(
                        bucketStartMillis = bucketStart,
                        upBytesDelta = 0L,
                        downBytesDelta = 0L,
                        connectionDelta = acc.conn,
                        blockedDelta = acc.blocked,
                        dnsDelta = acc.dns,
                        activeClients = 0
                    )
                }
            }

            val totalWrites = writeCounter.addAndGet(entities.size)
            if (totalWrites % PRUNE_EVERY_N_WRITES < entities.size) {
                val latestTs = events.last().timestampMillis
                dao.trimOldEvents(MAX_STORED_EVENTS)
                dao.pruneBucketsOlderThan(latestTs - RETENTION_DAYS_MILLIS)
            }
        }
    }

    fun recordVolumeDeltaAsync(
        timestampMillis: Long,
        upBytes: Long,
        downBytes: Long,
        activeClients: Int
    ) {
        if (upBytes <= 0L && downBytes <= 0L && activeClients <= 0) return
        ioScope.launch {
            runCatching {
                dao.recordVolumeDelta(
                    bucketStartMillis = alignToMinute(timestampMillis),
                    upBytesDelta = upBytes,
                    downBytesDelta = downBytes,
                    connectionDelta = 0,
                    blockedDelta = 0,
                    dnsDelta = 0,
                    activeClients = activeClients
                )
            }
        }
    }

    /**
     * Cryptographically verifies the SHA-256 hash chain and AES-256-GCM authentication tags
     * across every locally stored audit record.
     */
    suspend fun verifyIntegrity(): AuditIntegrityResult = withContext(Dispatchers.IO) {
        flushPendingQueue()
        val events = dao.getAllEventsAscending()
        if (events.isEmpty()) {
            return@withContext AuditIntegrityResult(
                verifiedCount = 0,
                isValid = true
            )
        }

        val check = verifyEventChain(events)
        AuditIntegrityResult(
            verifiedCount = events.size,
            isValid = check.first,
            brokenEventId = check.second
        )
    }

    /**
     * Generates a safe CSV audit export string (with CSV formula injection escaping) ready for
     * Android's Share Sheet. Never writes unencrypted files to external storage.
     */
    suspend fun buildCsvAuditReport(): String = withContext(Dispatchers.IO) {
        flushPendingQueue()
        val events = dao.getAllEventsAscending().reversed().take(1000)
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val integrity = verifyEventChain(events.reversed())
        buildString {
            appendLine("# RelayGate Local Security Audit Export")
            appendLine("# Chain Integrity: ${if (integrity.first) "VERIFIED" else "MISMATCH at ID ${integrity.second}"} (${events.size} records)")
            appendLine("id,timestamp_utc,category,protocol,status,client_ip,client_mac,target,detail,latency_ms,bytes,hash_prefix")
            for (entity in events) {
                val rec = decryptEntityCached(entity)
                append(rec.id)
                append(',')
                append(isoFormat.format(Date(rec.timestampMillis)))
                append(',')
                append(rec.category.id)
                append(',')
                append(rec.protocol.badge)
                append(',')
                append(rec.status.label)
                append(',')
                append(csvEscape(rec.clientIp))
                append(',')
                append(csvEscape(rec.clientMac.orEmpty()))
                append(',')
                append(csvEscape(rec.target))
                append(',')
                append(csvEscape(rec.detail))
                append(',')
                append(rec.latencyMs?.toString().orEmpty())
                append(',')
                append(rec.bytesTransferred)
                append(',')
                appendLine(rec.entryHashShort)
            }
        }
    }

    suspend fun purgeVault() = withContext(Dispatchers.IO) {
        flushPendingQueue()
        writeChainMutex.withLock {
            dao.clearAllEvents()
            dao.clearAllBuckets()
            cachedLatestHash = AuditCryptoEngine.GENESIS_HASH
            decryptCache.clear()
        }
    }

    private fun decryptEntityCached(entity: AuditEventEntity): AuditLogRecord {
        decryptCache[entity.id]?.let { return it }
        val payload = AuditCryptoEngine.decryptPayload(entity.encryptedPayload)
        val protocol = runCatching { ProtocolType.valueOf(entity.protocol) }.getOrDefault(ProtocolType.HTTPS)
        val status = runCatching { TrafficStatus.valueOf(entity.status) }.getOrDefault(TrafficStatus.TUNNELED)
        val record = AuditLogRecord(
            id = entity.id,
            timestampMillis = entity.timestampMillis,
            category = AuditCategory.fromId(entity.category),
            protocol = protocol,
            status = status,
            clientIp = payload?.clientIp ?: "[encrypted]",
            clientMac = payload?.clientMac,
            target = payload?.target ?: "[decryption failed]",
            detail = payload?.detail ?: "Key mismatch or altered ciphertext",
            latencyMs = entity.latencyMs,
            bytesTransferred = entity.bytesTransferred,
            entryHashShort = entity.entryHash.take(8),
            decryptionOk = payload != null
        )
        decryptCache[entity.id] = record
        return record
    }

    companion object {
        const val CHANNEL_CAPACITY = 512
        private const val MAX_BATCH_SIZE = 32
        private const val BATCH_WINDOW_MS = 750L
        private const val DECRYPT_CACHE_CAP = 400
        private const val MINUTE_MILLIS = 60_000L
        private const val MAX_UI_EVENTS = 200
        private const val MAX_STORED_EVENTS = 3_500
        private const val PRUNE_EVERY_N_WRITES = 150
        private const val RETENTION_DAYS_MILLIS = 14L * 24 * 60 * 60 * 1000L

        @Volatile
        private var INSTANCE: AuditLogRepository? = null

        fun getInstance(context: Context): AuditLogRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AuditLogRepository(
                    RelayGateAuditDatabase.getInstance(context).auditDao()
                ).also { INSTANCE = it }
            }
        }

        fun alignToMinute(timestampMillis: Long): Long =
            (timestampMillis / MINUTE_MILLIS) * MINUTE_MILLIS

        /**
         * Pure-logic verification of the SHA-256 hash chain + AES-256-GCM decryption integrity.
         * Returns (isValid, brokenEventId).
         */
        fun verifyEventChain(eventsAscending: List<AuditEventEntity>): Pair<Boolean, Long?> {
            var expectedPrev: String? = null
            for (entity in eventsAscending) {
                if (expectedPrev != null && entity.previousHash != expectedPrev) {
                    return false to entity.id
                }
                val recomputed = AuditCryptoEngine.computeEntryHash(
                    previousHash = entity.previousHash,
                    timestampMillis = entity.timestampMillis,
                    category = entity.category,
                    protocol = entity.protocol,
                    status = entity.status,
                    encryptedPayload = entity.encryptedPayload,
                    bytesTransferred = entity.bytesTransferred,
                    latencyMs = entity.latencyMs
                )
                if (recomputed != entity.entryHash) {
                    return false to entity.id
                }
                if (AuditCryptoEngine.decryptPayload(entity.encryptedPayload) == null) {
                    return false to entity.id
                }
                expectedPrev = entity.entryHash
            }
            return true to null
        }

        fun aggregateBuckets(
            rawBuckets: List<DataVolumeBucketEntity>,
            range: AuditTrendRange
        ): List<DataVolumeTrendPoint> {
            if (rawBuckets.isEmpty()) return emptyList()
            val groupMs = range.bucketGroupMillis
            return rawBuckets
                .groupBy { (it.bucketStartMillis / groupMs) * groupMs }
                .entries
                .sortedBy { it.key }
                .map { (groupStart, list) ->
                    DataVolumeTrendPoint(
                        bucketStartMillis = groupStart,
                        bytesUp = list.sumOf { it.bytesUp },
                        bytesDown = list.sumOf { it.bytesDown },
                        connectionAttempts = list.sumOf { it.connectionAttempts },
                        blockedAttempts = list.sumOf { it.blockedAttempts },
                        dnsQueries = list.sumOf { it.dnsQueries },
                        peakActiveClients = list.maxOf { it.peakActiveClients }
                    )
                }
        }

        internal fun csvEscape(value: String): String {
            val cleaned = value.replace("\r", " ").replace("\n", " ").replace("\u0000", "")
            val firstNonSpace = cleaned.trimStart().firstOrNull()
            val needsFormulaGuard = cleaned.startsWith("\t") ||
                (firstNonSpace != null && firstNonSpace in charArrayOf('=', '+', '-', '@'))
            val safe = if (needsFormulaGuard) "'$cleaned" else cleaned
            return "\"${safe.replace("\"", "\"\"")}\""
        }
    }
}
