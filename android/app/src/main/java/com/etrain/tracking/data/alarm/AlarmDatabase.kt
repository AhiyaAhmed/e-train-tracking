package com.etrain.tracking.data.alarm

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "station_alarms")
data class StationAlarmEntity(
    @PrimaryKey val alarmId: String,
    val trainId: String,
    val trainName: String,
    val stationCode: String,
    val stationName: String,
    val stationLat: Double,
    val stationLon: Double,
    val triggerRadiusMeters: Float,
    val triggerMinutesBefore: Int,
    val scheduledArrivalUtc: Long? = null,
    val repeatEveryMinutes: Int? = null,
    val lastFiredAtMs: Long? = null,
    val firedCount: Int = 0,
    val enabledByUser: Boolean = true,
    val triggered: Boolean = false,
    val createdAtMs: Long
) {
    fun toDomain() = StationAlarm(
        alarmId = alarmId,
        trainId = trainId,
        trainName = trainName,
        stationCode = stationCode,
        stationName = stationName,
        stationLat = stationLat,
        stationLon = stationLon,
        triggerRadiusMeters = triggerRadiusMeters,
        triggerMinutesBefore = triggerMinutesBefore,
        scheduledArrivalUtc = scheduledArrivalUtc,
        repeatEveryMinutes = repeatEveryMinutes,
        lastFiredAtMs = lastFiredAtMs,
        firedCount = firedCount,
        enabledByUser = enabledByUser,
        triggered = triggered,
        createdAtMs = createdAtMs
    )

    companion object {
        fun from(input: StationAlarmInput): StationAlarmEntity = StationAlarmEntity(
            alarmId = UUID.randomUUID().toString(),
            trainId = input.trainId,
            trainName = input.trainName,
            stationCode = input.stationCode,
            stationName = input.stationName,
            stationLat = input.stationLat,
            stationLon = input.stationLon,
            triggerRadiusMeters = input.triggerRadiusMeters,
            triggerMinutesBefore = input.triggerMinutesBefore,
            scheduledArrivalUtc = input.scheduledArrivalUtc,
            repeatEveryMinutes = input.repeatEveryMinutes,
            createdAtMs = System.currentTimeMillis()
        )
    }
}

@Dao
interface StationAlarmDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(a: StationAlarmEntity)

    @Query("SELECT * FROM station_alarms ORDER BY createdAtMs DESC")
    suspend fun readAll(): List<StationAlarmEntity>

    @Query(
        """
        UPDATE station_alarms
        SET lastFiredAtMs = :firedAt,
            firedCount = firedCount + 1,
            triggered = CASE WHEN repeatEveryMinutes IS NULL THEN 1 ELSE 0 END
        WHERE alarmId = :id
        """
    )
    suspend fun recordFired(id: String, firedAt: Long)

    @Query("SELECT * FROM station_alarms WHERE enabledByUser = 1 AND triggered = 0")
    suspend fun readActive(): List<StationAlarmEntity>

    @Query("SELECT * FROM station_alarms ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<StationAlarmEntity>>

    @Query("UPDATE station_alarms SET triggered = 1 WHERE alarmId = :id")
    suspend fun markTriggered(id: String)

    @Query("UPDATE station_alarms SET enabledByUser = :enabled WHERE alarmId = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM station_alarms WHERE alarmId = :id")
    suspend fun delete(id: String)

    @Query("SELECT EXISTS(SELECT 1 FROM station_alarms WHERE trainId = :trainId AND stationCode = :code AND enabledByUser = 1 AND triggered = 0)")
    suspend fun hasActive(trainId: String, code: String): Boolean
}

@Database(entities = [StationAlarmEntity::class], version = 2, exportSchema = false)
abstract class AlarmDatabase : RoomDatabase() {
    abstract fun alarmDao(): StationAlarmDao

    companion object {
        @Volatile private var INSTANCE: AlarmDatabase? = null
        fun get(context: Context): AlarmDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AlarmDatabase::class.java,
                    "station_alarms.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
    }
}
