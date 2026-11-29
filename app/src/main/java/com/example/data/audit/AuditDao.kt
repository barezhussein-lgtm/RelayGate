package com.example.data.audit

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

data class AuditEventCountsProjection(
    val totalEvents: Int,
    val connectionEvents: Int,
    val blockedEvents: Int,
    val dnsEvents: Int,
    val policyEvents: Int,
    val oldestEventMillis: Long?,
    val latestEventMillis: Long?
)

data class VolumeTotalsProjection(
    val totalBytesUp: Long,
    val totalBytesDown: Long
)

@Dao
interface AuditDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEvent(event: AuditEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEvents(events: List<AuditEventEntity>)

    @Query("SELECT * FROM audit_events ORDER BY id DESC LIMIT 1")
    suspend fun getLatestEvent(): AuditEventEntity?

    @Query("SELECT * FROM audit_events ORDER BY id DESC LIMIT :limit")
    fun observeRecentEvents(limit: Int = 300): Flow<List<AuditEventEntity>>

    @Query("SELECT * FROM audit_events ORDER BY id ASC")
    suspend fun getAllEventsAscending(): List<AuditEventEntity>

    @Query(
        """
        SELECT 
            COUNT(*) AS totalEvents,
            COALESCE(SUM(CASE WHEN category = 'CONNECTION' THEN 1 ELSE 0 END), 0) AS connectionEvents,
            COALESCE(SUM(CASE WHEN category = 'BLOCKED' THEN 1 ELSE 0 END), 0) AS blockedEvents,
            COALESCE(SUM(CASE WHEN category = 'DNS' THEN 1 ELSE 0 END), 0) AS dnsEvents,
            COALESCE(SUM(CASE WHEN category = 'POLICY' THEN 1 ELSE 0 END), 0) AS policyEvents,
            MIN(timestampMillis) AS oldestEventMillis,
            MAX(timestampMillis) AS latestEventMillis
        FROM audit_events
        """
    )
    fun observeEventCounts(): Flow<AuditEventCountsProjection>

    @Query(
        """
        DELETE FROM audit_events 
        WHERE id NOT IN (SELECT id FROM audit_events ORDER BY id DESC LIMIT :keepLatest)
        """
    )
    suspend fun trimOldEvents(keepLatest: Int)

    @Query("DELETE FROM audit_events")
    suspend fun clearAllEvents()

    // --- Data Volume Trend Buckets ---

    @Query("SELECT * FROM data_volume_buckets WHERE bucketStartMillis = :bucketStartMillis LIMIT 1")
    suspend fun getBucket(bucketStartMillis: Long): DataVolumeBucketEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBucket(bucket: DataVolumeBucketEntity)

    @Transaction
    suspend fun recordVolumeDelta(
        bucketStartMillis: Long,
        upBytesDelta: Long,
        downBytesDelta: Long,
        connectionDelta: Int,
        blockedDelta: Int,
        dnsDelta: Int,
        activeClients: Int
    ) {
        val existing = getBucket(bucketStartMillis)
        if (existing == null) {
            upsertBucket(
                DataVolumeBucketEntity(
                    bucketStartMillis = bucketStartMillis,
                    bytesUp = upBytesDelta.coerceAtLeast(0L),
                    bytesDown = downBytesDelta.coerceAtLeast(0L),
                    connectionAttempts = connectionDelta.coerceAtLeast(0),
                    blockedAttempts = blockedDelta.coerceAtLeast(0),
                    dnsQueries = dnsDelta.coerceAtLeast(0),
                    peakActiveClients = activeClients.coerceAtLeast(0)
                )
            )
        } else {
            upsertBucket(
                existing.copy(
                    bytesUp = existing.bytesUp + upBytesDelta.coerceAtLeast(0L),
                    bytesDown = existing.bytesDown + downBytesDelta.coerceAtLeast(0L),
                    connectionAttempts = existing.connectionAttempts + connectionDelta.coerceAtLeast(0),
                    blockedAttempts = existing.blockedAttempts + blockedDelta.coerceAtLeast(0),
                    dnsQueries = existing.dnsQueries + dnsDelta.coerceAtLeast(0),
                    peakActiveClients = maxOf(existing.peakActiveClients, activeClients)
                )
            )
        }
    }

    @Query(
        """
        SELECT * FROM data_volume_buckets 
        WHERE bucketStartMillis >= :sinceMillis 
        ORDER BY bucketStartMillis ASC
        """
    )
    fun observeBucketsSince(sinceMillis: Long): Flow<List<DataVolumeBucketEntity>>

    @Query(
        """
        SELECT 
            COALESCE(SUM(bytesUp), 0) AS totalBytesUp,
            COALESCE(SUM(bytesDown), 0) AS totalBytesDown
        FROM data_volume_buckets
        """
    )
    fun observeVolumeTotals(): Flow<VolumeTotalsProjection>

    @Query("DELETE FROM data_volume_buckets WHERE bucketStartMillis < :cutoffMillis")
    suspend fun pruneBucketsOlderThan(cutoffMillis: Long)

    @Query("DELETE FROM data_volume_buckets")
    suspend fun clearAllBuckets()
}
