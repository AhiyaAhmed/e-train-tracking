package com.etrain.tracking.data.location

import java.util.UUID

data class GpsReport(
    val reportId: String = UUID.randomUUID().toString(),
    val uid: String,
    val trainId: String,
    val latitude: Double,
    val longitude: Double,
    val speedMps: Double?,
    val accuracyMeters: Double?,
    val bearingDegrees: Double?,
    val altitudeMeters: Double?,
    val createdMs: Long = System.currentTimeMillis(),
    val submitted: Boolean = false
) {
    /** Approximate great-circle distance in metres to another report. */
    fun distanceTo(other: GpsReport): Double {
        val dLat = Math.toRadians(other.latitude - latitude)
        val dLon = Math.toRadians(other.longitude - longitude)
        val a = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(latitude)) *
            Math.cos(Math.toRadians(other.latitude)) *
            Math.sin(dLon / 2).let { it * it }
        return 6_371_000.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
    }
}
