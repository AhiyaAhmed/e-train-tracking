package com.etrain.tracking.data.alarm

data class StationAlarm(
    val alarmId: String,
    val trainId: String,
    val trainName: String,
    val stationCode: String,
    val stationName: String,
    val stationLat: Double,
    val stationLon: Double,
    val triggerRadiusMeters: Float,
    val triggerMinutesBefore: Int,
    val scheduledArrivalUtc: Long?,
    val repeatEveryMinutes: Int?,
    val lastFiredAtMs: Long?,
    val firedCount: Int,
    val enabledByUser: Boolean,
    val triggered: Boolean,
    val createdAtMs: Long
)

data class StationAlarmInput(
    val trainId: String,
    val trainName: String,
    val stationCode: String,
    val stationName: String,
    val stationLat: Double,
    val stationLon: Double,
    val scheduledArrivalUtc: Long? = null,
    val triggerRadiusMeters: Float = 2000f,
    val triggerMinutesBefore: Int = 10,
    val repeatEveryMinutes: Int? = null
)
