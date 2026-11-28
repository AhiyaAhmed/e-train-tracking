package com.etrain.tracking.data.adapters

import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

/**
 * Finnish Transport Agency open data. Public, no auth, CC BY 4.0.
 * https://www.digitraffic.fi/en/railway-traffic/
 */
class DigitrafficAdapter(
    private val http: OkHttpClient
) : RailAdapter {

    override val sourceId = "fi.digitraffic"
    override val countryIso = "FI"
    override val displayName = "Finland — Digitraffic"
    override val supportsGps = true

    override suspend fun fetchPositions(): List<TrainPosition> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://rata.digitraffic.fi/api/v1/train-locations/latest")
            .header("Digitraffic-User", "E-TrainTracking/0.1")
            .build()

        http.newCall(req).execute().use { resp ->
            require(resp.isSuccessful) { "Digitraffic HTTP ${resp.code}" }
            val arr = JSONArray(resp.body!!.string())
            val now = System.currentTimeMillis()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val loc = o.getJSONObject("location")
                    val coords = loc.getJSONArray("coordinates")
                    add(
                        TrainPosition(
                            trainId = "FI:${o.getInt("trainNumber")}:${o.getString("departureDate")}",
                            operatorId = "FI.VR",
                            countryIso = countryIso,
                            trainName = o.optString("trainType", "Train") + " " + o.getInt("trainNumber"),
                            trainNumber = o.getInt("trainNumber").toString(),
                            lat = coords.getDouble(1),
                            lon = coords.getDouble(0),
                            speedKph = o.optInt("speed", -1).takeIf { it >= 0 },
                            bearing = o.optDouble("heading", 0.0).takeIf { it > 0.0 },
                            delaySeconds = null,
                            nextStationCode = null,
                            level = TrackingLevel.OFFICIAL_LIVE,
                            sourceId = sourceId,
                            confidence = 0.98,
                            observedAtUtc = o.optLong("timestamp", now / 1000) * 1000
                        )
                    )
                }
            }
        }
    }
}
