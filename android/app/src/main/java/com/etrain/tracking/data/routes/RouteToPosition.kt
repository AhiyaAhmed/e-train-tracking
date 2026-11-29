package com.etrain.tracking.data.routes

import com.etrain.tracking.data.model.RailRoute
import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition

object RouteToPosition {

    private const val SCHEDULE_CONFIDENCE = 0.45
    private const val IDLE_CONFIDENCE = 0.30
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Departure of the first stop → arrival of the last stop. */
    fun isRunning(route: RailRoute, now: Long = System.currentTimeMillis()): Boolean {
        val dep = route.stops.firstOrNull()?.scheduledDepartureUtc ?: return false
        val arr = route.stops.lastOrNull()?.scheduledArrivalUtc ?: return false
        return now in dep until arr
    }

    /** Current interpolated position when the train is between departure and arrival. */
    fun scheduledPosition(
        route: RailRoute,
        now: Long = System.currentTimeMillis()
    ): TrainPosition? {
        if (!isRunning(route, now)) return null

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

            val seg = route.segments[k - 1]
            val speed = if (seg.scheduledMinutes > 0.0)
                (seg.distanceKm / seg.scheduledMinutes * 60).toInt() else null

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
            )
        }
        return null
    }

    /**
     * Off-service representation: parked at the origin, with the next departure.
     * Returns null while the train is running — the two functions never overlap.
     */
    fun idlePosition(
        route: RailRoute,
        now: Long = System.currentTimeMillis()
    ): TrainPosition? {
        if (isRunning(route, now)) return null
        val first = route.stops.firstOrNull() ?: return null
        var dep = first.scheduledDepartureUtc ?: return null
        // Schedule expansion targets "today or tomorrow"; roll forward if that
        // departure already passed so the label never shows a past time.
        var guard = 0
        while (dep <= now && guard++ < 7) dep += DAY_MS

        return TrainPosition(
            trainId = route.trainId,
            operatorId = route.operatorId,
            countryIso = route.countryIso,
            trainName = route.trainName,
            trainNumber = route.trainNumber,
            lat = first.lat,
            lon = first.lon,
            speedKph = null,
            bearing = null,
            delaySeconds = null,
            nextStationCode = first.stationCode,
            level = TrackingLevel.SCHEDULE_ESTIMATED,
            sourceId = "schedule.${route.countryIso.lowercase()}.idle",
            confidence = IDLE_CONFIDENCE,
            observedAtUtc = now,
            stationaryAtOrigin = true,
            nextDepartureUtc = dep
        )
    }
}
