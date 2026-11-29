package com.example.data.audit

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.model.ProtocolType
import com.example.model.TrafficStatus

enum class AuditCategory(val id: String, val label: String) {
    CONNECTION("CONNECTION", "Connection"),
    BLOCKED("BLOCKED", "Blocked"),
    DNS("DNS", "DoH DNS"),
    POLICY("POLICY", "Policy");

    companion object {
        fun fromId(id: String): AuditCategory =
            entries.firstOrNull { it.id == id } ?: CONNECTION
    }
}

enum class AuditTrendRange(
    val id: String,
    val label: String,
    val windowMillis: Long,
    val bucketGroupMillis: Long
) {
    ONE_HOUR(
        id = "1h",
        label = "1H",
        windowMillis = 60 * 60 * 1000L,
        bucketGroupMillis = 2 * 60 * 1000L // 2-minute bars
    ),
    TWENTY_FOUR_HOURS(
        id = "24h",
        label = "24H",
        windowMillis = 24 * 60 * 60 * 1000L,
        bucketGroupMillis = 60 * 60 * 1000L // 1-hour bars
    ),
    SEVEN_DAYS(
        id = "7d",
        label = "7D",
        windowMillis = 7L * 24 * 60 * 60 * 1000L,
        bucketGroupMillis = 6 * 60 * 60 * 1000L // 6-hour bars
    )
}

@Entity(
    tableName = "audit_events",
    indices = [
        Index(value = ["timestampMillis"]),
        Index(value = ["category"]),
        Index(value = ["status"])
    ]
)
data class AuditEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMillis: Long,
    val category: String,
    val protocol: String,
    val status: String,
    val encryptedPayload: String,
    val latencyMs: Long?,
    val bytesTransferred: Long,
    val previousHash: String,
    val entryHash: String
)

@Entity(tableName = "data_volume_buckets")
data class DataVolumeBucketEntity(
    @PrimaryKey val bucketStartMillis: Long,
    val bytesUp: Long = 0L,
    val bytesDown: Long = 0L,
    val connectionAttempts: Int = 0,
    val blockedAttempts: Int = 0,
    val dnsQueries: Int = 0,
    val peakActiveClients: Int = 0
)

/**
 * Decrypted, UI-ready audit record reconstructed from encrypted Room storage.
 */
@Immutable
data class AuditLogRecord(
    val id: Long,
    val timestampMillis: Long,
    val category: AuditCategory,
    val protocol: ProtocolType,
    val status: TrafficStatus,
    val clientIp: String,
    val clientMac: String?,
    val target: String,
    val detail: String,
    val latencyMs: Long?,
    val bytesTransferred: Long,
    val entryHashShort: String,
    val decryptionOk: Boolean
)

/**
 * Aggregated time-series bar point for the persistent Data Volume Trends chart.
 */
@Immutable
data class DataVolumeTrendPoint(
    val bucketStartMillis: Long,
    val bytesUp: Long,
    val bytesDown: Long,
    val connectionAttempts: Int,
    val blockedAttempts: Int,
    val dnsQueries: Int,
    val peakActiveClients: Int
) {
    val totalBytes: Long get() = bytesUp + bytesDown
}

@Immutable
data class AuditVaultSummary(
    val totalEvents: Int = 0,
    val connectionEvents: Int = 0,
    val blockedEvents: Int = 0,
    val dnsEvents: Int = 0,
    val policyEvents: Int = 0,
    val totalBytesUp: Long = 0L,
    val totalBytesDown: Long = 0L,
    val oldestEventMillis: Long? = null,
    val latestEventMillis: Long? = null
) {
    val totalVolumeBytes: Long get() = totalBytesUp + totalBytesDown
}

@Immutable
data class AuditIntegrityResult(
    val verifiedCount: Int,
    val isValid: Boolean,
    val brokenEventId: Long? = null,
    val checkedAtMillis: Long = System.currentTimeMillis(),
    val hardwareKeystoreBacked: Boolean = AuditCryptoEngine.isHardwareKeystoreActive
)
