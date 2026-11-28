package com.etrain.tracking.data.model

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** WGS84 geographic point, degrees. */
data class GeoPoint(val lat: Double, val lon: Double)

/**
 * One scheduled station call. Times are UTC epoch millis — never local.
 * Local display is a UI concern (Phase 5 time-zone engine).
 */
data class StationStop(
    val sequence: Int,
    val stationCode: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val scheduledArrivalUtc: Long? = null,
    val scheduledDepartureUtc: Long? = null,
    val dwellSeconds: Int = 60
)

/** Directed leg between two consecutive stops. */
data class RouteSegment(
    val from: StationStop,
    val to: StationStop,
    val distanceKm: Double,
    val scheduledMinutes: Double
)

/** A full ordered train route. Loaded from Firestore `globalRoutes`. */
data class RailRoute(
    val trainId: String,
    val countryIso: String,
    val operatorId: String,
    val trainName: String,
    val trainNumber: String?,
    val stops: List<StationStop>,
    val segments: List<RouteSegment>
) {
    val totalDistanceKm: Double get() = segments.sumOf { it.distanceKm }

    /** Validates ordering and geometry; rejects routes the engine cannot trust. */
    fun isUsable(): Boolean =
        stops.size >= 2 &&
        segments.size == stops.size - 1 &&
        segments.all { it.distanceKm.isFinite() && it.distanceKm >= 0.0 } &&
        segments.all { it.scheduledMinutes.isFinite() && it.scheduledMinutes > 0.0 } &&
        stops.indices.all { i -> stops[i].sequence == i }
}

object GeoMath {
    private const val EARTH_RADIUS_KM = 6371.0088
    private const val KM_PER_DEG_LAT = 110.574

    private fun Double.toRad(): Double = this * PI / 180.0

    fun haversineKm(a: GeoPoint, b: GeoPoint): Double {
        val dLat = (b.lat - a.lat).toRad()
        val dLon = (b.lon - a.lon).toRad()
        val h = sin(dLat / 2).pow(2) +
            cos(a.lat.toRad()) * cos(b.lat.toRad()) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_KM * asin(min(1.0, sqrt(h)))
    }

    /**
     * Fraction 0..1 of point p projected onto segment a→b,
     * using a local equirectangular approximation (accurate enough below ~500 km).
     */
    fun projectFraction(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val kmPerDegLon =
            111.320 * cos(((a.lat + b.lat) / 2.0).toRad()).coerceAtLeast(1e-6)
        val ax = a.lon * kmPerDegLon
        val ay = a.lat * KM_PER_DEG_LAT
        val bx = b.lon * kmPerDegLon
        val by = b.lat * KM_PER_DEG_LAT
        val px = p.lon * kmPerDegLon
        val py = p.lat * KM_PER_DEG_LAT
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-9) return 0.0
        return (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
    }

    fun lerp(a: GeoPoint, b: GeoPoint, t: Double): GeoPoint =
        GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
}
