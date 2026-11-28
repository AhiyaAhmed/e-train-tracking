package com.etrain.tracking.data.location

import android.content.Context
import androidx.room.*

@Entity(tableName = "pending_gps_reports")
data class PendingGpsReportEntity(
    @PrimaryKey val reportId: String,
    val uid: String,
    val trainId: String,
    val latitude: Double,
    val longitude: Double,
    val speedMps: Double?,
    val accuracyMeters: Double?,
    val bearingDegrees: Double?,
    val altitudeMeters: Double?,
    val createdMs: Long,
    val submitted: Boolean = false,
    val retryCount: Int = 0,
    val lastError: String? = null
) {
    companion object {
        fun from(m: GpsReport): PendingGpsReportEntity = PendingGpsReportEntity(
            reportId = m.reportId,
            uid = m.uid,
            trainId = m.trainId,
            latitude = m.latitude,
            longitude = m.longitude,
            speedMps = m.speedMps,
            accuracyMeters = m.accuracyMeters,
            bearingDegrees = m.bearingDegrees,
            altitudeMeters = m.altitudeMeters,
            createdMs = m.createdMs,
            submitted = m.submitted,
            lastError = null
        )

        fun toDomain(e: PendingGpsReportEntity): GpsReport = GpsReport(
            reportId = e.reportId,
            uid = e.uid,
            trainId = e.trainId,
            latitude = e.latitude,
            longitude = e.longitude,
            speedMps = e.speedMps,
            accuracyMeters = e.accuracyMeters,
            bearingDegrees = e.bearingDegrees,
            altitudeMeters = e.altitudeMeters,
            createdMs = e.createdMs,
            submitted = e.submitted
        )
    }
}

@Dao
interface GpsReportDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(report: PendingGpsReportEntity)

    @Query("SELECT * FROM pending_gps_reports WHERE submitted = 0 ORDER BY createdMs ASC LIMIT :limit")
    suspend fun readPending(limit: Int = 50): List<PendingGpsReportEntity>

    @Query("UPDATE pending_gps_reports SET submitted = 1, lastError = NULL WHERE reportId = :id")
    suspend fun markSubmitted(id: String)

    @Query("UPDATE pending_gps_reports SET retryCount = retryCount + 1, lastError = :error WHERE reportId = :id")
    suspend fun recordError(id: String, error: String?)

    @Query("DELETE FROM pending_gps_reports WHERE submitted = 1 AND createdMs < :cutoff")
    suspend fun cleanupOld(cutoff: Long)

    @Query("SELECT COUNT(*) FROM pending_gps_reports WHERE submitted = 0")
    suspend fun pendingCount(): Int
}

@Database(entities = [PendingGpsReportEntity::class], version = 1, exportSchema = false)
abstract class GpsDatabase : RoomDatabase() {
    abstract fun gpsDao(): GpsReportDao

    companion object {
        @Volatile private var INSTANCE: GpsDatabase? = null
        fun get(context: Context): GpsDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    GpsDatabase::class.java,
                    "gps_reports.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
    }
}
