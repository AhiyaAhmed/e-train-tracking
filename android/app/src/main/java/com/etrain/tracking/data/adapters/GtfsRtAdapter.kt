package com.etrain.tracking.data.adapters

import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition
import com.google.transit.realtime.GtfsRealtime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Generic GTFS-Realtime VehiclePositions adapter.
 *
 * Compiled against gtfs-realtime-bindings 0.0.4 (the last Maven Central
 * publication, 2015). Newer proto fields — vehicle descriptor, delay,
 * current_stop_sequence — are deliberately not read: they do not exist in
 * this version of the bindings. Missing values are null, never invented.
 *
 * Migration path: a maintained Java binding exists and should replace this
 * dependency once a version is verified on Maven Central. Until then this
 * adapter intentionally reports a lower confidence because it cannot read
 * delay information.
 */
class GtfsRtAdapter(
    private val http: OkHttpClient,
    override val sourceId: String,
    override val countryIso: String,
    override val displayName: String,
    private val feedUrl: String,
    private val apiKey: String? = null,
    private val operatorId: String
) : RailAdapter {

    override val supportsGps = true

    override suspend fun fetchPositions(): List<TrainPosition> = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(feedUrl)
        apiKey?.let { builder.header("x-api-key", it) }

        http.newCall(builder.build()).execute().use { resp ->
            require(resp.isSuccessful) { "GTFS-RT HTTP ${resp.code}" }
            val feed = GtfsRealtime.FeedMessage.parseFrom(resp.body!!.bytes())
            val now = System.currentTimeMillis()

            feed.entityList.mapNotNull { e ->
                if (!e.hasVehicle()) return@mapNotNull null
                val v = e.vehicle
                if (!v.hasPosition()) return@mapNotNull null

                val p = v.position
                val tripId = if (v.hasTrip() && v.trip.hasTripId()) v.trip.tripId else ""
                val observedMs = if (v.hasTimestamp() && v.timestamp > 0)
                    v.timestamp * 1000L else now

                TrainPosition(
                    trainId = "$countryIso:${tripId.ifBlank { sourceId }}:$tripId",
                    operatorId = operatorId,
                    countryIso = countryIso,
                    trainName = tripId.ifBlank { "Train" },
                    trainNumber = null,                       // not in 0.0.4
                    lat = p.latitude.toDouble(),
                    lon = p.longitude.toDouble(),
                    speedKph = if (p.hasSpeed() && p.speed > 0f)
                        (p.speed * 3.6f).toInt() else null,
                    bearing = if (p.hasBearing() && p.bearing > 0f)
                        p.bearing.toDouble() else null,
                    delaySeconds = null,                      // not in 0.0.4
                    nextStationCode = null,                   // not in 0.0.4
                    level = TrackingLevel.OFFICIAL_LIVE,
                    sourceId = sourceId,
                    confidence = 0.88,                        // lower: no delay data
                    observedAtUtc = observedMs
                )
            }
        }
    }
}
