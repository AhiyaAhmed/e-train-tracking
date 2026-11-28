package com.etrain.tracking.data.routes

import com.etrain.tracking.data.model.RailRoute
import com.etrain.tracking.data.model.RouteSegment
import com.etrain.tracking.data.model.StationStop
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON serde for Room cache. Uses org.json (built into Android) so no
 * extra dependency is needed and Firestore types never leak into storage.
 */
object RouteMapper {

    fun toJson(route: RailRoute): String {
        val stops = JSONArray()
        route.stops.forEach { s ->
            stops.put(JSONObject().apply {
                put("stationCode", s.stationCode)
                put("name", s.name)
                put("lat", s.lat)
                put("lon", s.lon)
                s.scheduledArrivalUtc?.let { put("arr", it) }
                s.scheduledDepartureUtc?.let { put("dep", it) }
                put("dwell", s.dwellSeconds)
            })
        }
        val segs = JSONArray()
        route.segments.forEach { g ->
            segs.put(JSONObject().apply {
                put("d", g.distanceKm)
                put("m", g.scheduledMinutes)
            })
        }
        return JSONObject().apply {
            put("trainId", route.trainId)
            put("countryIso", route.countryIso)
            put("operatorId", route.operatorId)
            put("trainName", route.trainName)
            route.trainNumber?.let { put("trainNumber", it) }
            put("stops", stops)
            put("segments", segs)
        }.toString()
    }

    fun fromJson(json: String): RailRoute? = runCatching {
        val o = JSONObject(json)
        val arr = o.getJSONArray("stops")
        val stops = (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            StationStop(
                sequence = i,
                stationCode = s.getString("stationCode"),
                name = s.getString("name"),
                lat = s.getDouble("lat"),
                lon = s.getDouble("lon"),
                scheduledArrivalUtc = s.optLong("arr", 0L).takeIf { it > 0 },
                scheduledDepartureUtc = s.optLong("dep", 0L).takeIf { it > 0 },
                dwellSeconds = s.optInt("dwell", 60)
            )
        }
        val sArr = o.getJSONArray("segments")
        val segments = (0 until sArr.length()).map { i ->
            val g = sArr.getJSONObject(i)
            RouteSegment(
                from = stops[i],
                to = stops[i + 1],
                distanceKm = g.getDouble("d"),
                scheduledMinutes = g.getDouble("m")
            )
        }
        RailRoute(
            trainId = o.getString("trainId"),
            countryIso = o.getString("countryIso"),
            operatorId = o.getString("operatorId"),
            trainName = o.getString("trainName"),
            trainNumber = o.optString("trainNumber", "").ifBlank { null },
            stops = stops,
            segments = segments
        )
    }.getOrNull()
}
