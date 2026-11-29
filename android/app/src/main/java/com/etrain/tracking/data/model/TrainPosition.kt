package com.etrain.tracking.data.model

enum class TrackingLevel {
    OFFICIAL_LIVE,      // Level 1 — operator/govt GPS
    COMMUNITY_LIVE,     // Level 2 — verified community GPS
    SCHEDULE_ESTIMATED, // Level 3 — computed from timetable + route geometry
    STALE_DATA,         // was live, expired
    NOT_AVAILABLE       // Level 4 — never fabricate
}

/** One normalized train observation. Every adapter must produce this. */
data class TrainPosition(
    val trainId: String,          // global id: "FI:IC-123:2024-05-01"
    val operatorId: String,
    val countryIso: String,
    val trainName: String,
    val trainNumber: String?,
    val lat: Double?,
    val lon: Double?,
    val speedKph: Int?,
    val bearing: Double?,
    val delaySeconds: Int?,
    val nextStationCode: String?,
    val level: TrackingLevel,
    val sourceId: String,
    val confidence: Double,       // 0.0–1.0
    val observedAtUtc: Long,
    val receivedAtUtc: Long = System.currentTimeMillis(),
    /** True when the train has not departed yet — position is the origin station. */
    val stationaryAtOrigin: Boolean = false,
    /** UTC millis of the next scheduled departure, only meaningful when idle. */
    val nextDepartureUtc: Long? = null
) {
    val isDisplayable: Boolean
        get() = level != TrackingLevel.NOT_AVAILABLE && lat != null && lon != null

    fun ageSeconds(now: Long = System.currentTimeMillis()) = (now - observedAtUtc) / 1000

    fun downgradeIfStale(maxAgeSec: Long = 180): TrainPosition =
        if (ageSeconds() > maxAgeSec && level != TrackingLevel.SCHEDULE_ESTIMATED)
            copy(level = TrackingLevel.STALE_DATA, confidence = 0.3)
        else this
}
