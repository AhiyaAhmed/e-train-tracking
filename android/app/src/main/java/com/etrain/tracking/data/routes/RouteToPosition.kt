package com.etrain.tracking.data.routes

import com.etrain.tracking.data.model.RailRoute
import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition

object RouteToPosition {
    private const val SCHEDULE_CONFIDENCE = 0.45

    /** Current interpolated position on the route, or null if journey ended. */
    fun scheduledPosition(
        route: RailRoute,
        now: Long = System.currentTimeMillis()
    ): TrainPosition? {
        for (k in 1 until route.stops.size) {
            val arr = route.stops[k].scheduledArrivalUtc ?: continue
            val depPrev = route.stops[k - 1].scheduledDepartureUtc ?: continue
            if (now >= arr) continue

            val span = (arr - depPrev).toDouble().coerceAtLeast(1.0)
            val f = ((now - depPrev) / span).coerceIn(0.0, 1.0)

            val a = route.stops[k - 1]
            val b = route.stops[k]
            val lat = a.lat + (b.lat - a.lat) * f
            val lon = a.lon + (b.lon - a.lon) * f

            val segKm = route.segments[k - 1].distanceKm
            val remaining = segKm * (1.0 - f)
            val speed = if (route.segments[k - 1].scheduledMinutes > 0.0)
                (route.segments[k - 1].distanceKm /
                    route.segments[k - 1].scheduledMinutes * 60).toInt()
            else null

            return TrainPosition(
                trainId = route.trainId,
                operatorId = route.operatorId,
                countryIso = route.countryIso,
                trainName = route.trainName,
                trainNumber = route.trainNumber,
                lat = lat,
                lon = lon,
                speedKph = speed,
                bearing = null,
                delaySeconds = null,
                nextStationCode = b.stationCode,
                level = TrackingLevel.SCHEDULE_ESTIMATED,
                sourceId = "schedule.${route.countryIso.lowercase()}",
                confidence = SCHEDULE_CONFIDENCE,
                observedAtUtc = now
            ).also { /* remaining distance available via ETAEngine */ }
        }
        return null
    }
}
