package com.etrain.tracking.data.alarm

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class StationAlarmRepository(private val context: Context) {

    private fun dao() = AlarmDatabase.get(context).alarmDao()

    suspend fun create(input: StationAlarmInput): String {
        val entity = StationAlarmEntity.from(input)
        dao().upsert(entity)
        return entity.alarmId
    }

    suspend fun listActive(): List<StationAlarm> =
        dao().readActive().map { it.toDomain() }

    suspend fun listAll(): List<StationAlarm> =
        dao().readAll().map { it.toDomain() }

    suspend fun recordFired(alarmId: String, atMs: Long = System.currentTimeMillis()) =
        dao().recordFired(alarmId, atMs)

    fun observeAll(): Flow<List<StationAlarm>> =
        dao().observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun hasActive(trainId: String, stationCode: String): Boolean =
        dao().hasActive(trainId, stationCode)

    suspend fun setEnabled(alarmId: String, enabled: Boolean) =
        dao().setEnabled(alarmId, enabled)

    suspend fun delete(alarmId: String) = dao().delete(alarmId)

    suspend fun markTriggered(alarmId: String) = dao().markTriggered(alarmId)
}
