package com.etrain.tracking.data.routes

import com.etrain.tracking.data.model.RailRoute
import org.json.JSONArray
import org.json.JSONObject

sealed class ImportResult {
    data class Success(val route: RailRoute, val running: Boolean) : ImportResult()
    data class Failure(val message: String) : ImportResult()
}

/**
 * Parses a route pasted by the user. Input shape matches
 * functions/src/data/routes.json, so a route can be copied straight out of
 * the seed file. Validation is delegated to RouteLoader.parse(),
 * which renumbers sequences, expands HH:mm into UTC for today,
 * and rejects unusable geometry.
 */
object LocalRouteImporter {

    fun fromJsonText(text: String, loader: RouteLoader): ImportResult {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ImportResult.Failure("Empty input")

        val root = runCatching { JSONObject(trimmed) }.getOrNull()
            ?: return ImportResult.Failure("Not a valid JSON object")

        @Suppress("UNCHECKED_CAST")
        val map = jsonToAny(root) as? Map<String, Any?>
            ?: return ImportResult.Failure("Wrong JSON shape")

        val route = loader.parseExternal(map)
            ?: return ImportResult.Failure(
                "Route rejected. Needs at least 2 stops, valid lat/lon, " +
                    "and HH:mm times on the first/last stop."
            )

        val running = RouteToPosition.scheduledPosition(route) != null
        return ImportResult.Success(route, running)
    }

    private fun jsonToAny(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONArray -> (0 until v.length()).map { jsonToAny(v.get(it)) }
        is JSONObject -> {
            val m = mutableMapOf<String, Any?>()
            val keys = v.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                m[k] = jsonToAny(v.get(k))
            }
            m
        }
        else -> v
    }

    /** Short example so the user does not have to invent the schema. */
    val SAMPLE_JSON: String = """
{
  "trainId": "BD:900",
  "countryIso": "BD",
  "operatorId": "BD.BR",
  "trainName": "Test Express",
  "trainNumber": "900",
  "timezone": "Asia/Dhaka",
  "stops": [
    {"stationCode":"DAKA","name":"Dhaka Kamalapur","lat":23.7330,"lon":90.4160,
     "arrTimeOfDay":null,"depTimeOfDay":"08:00","dwellSeconds":0},
    {"stationCode":"CMLA","name":"Cumilla","lat":23.4600,"lon":91.1800,
     "arrTimeOfDay":"10:15","depTimeOfDay":"10:18","dwellSeconds":180},
    {"stationCode":"CTGR","name":"Chattogram","lat":22.3376,"lon":91.8124,
     "arrTimeOfDay":"12:30","depTimeOfDay":null,"dwellSeconds":0}
  ]
}
""".trimIndent()
}
