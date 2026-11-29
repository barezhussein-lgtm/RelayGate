package com.example.data.audit

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        AuditEventEntity::class,
        DataVolumeBucketEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class RelayGateAuditDatabase : RoomDatabase() {

    abstract fun auditDao(): AuditDao

    companion object {
        const val DATABASE_NAME = "relaygate_audit_vault.db"

        @Volatile
        private var INSTANCE: RelayGateAuditDatabase? = null

        fun getInstance(context: Context): RelayGateAuditDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    RelayGateAuditDatabase::class.java,
                    DATABASE_NAME
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
