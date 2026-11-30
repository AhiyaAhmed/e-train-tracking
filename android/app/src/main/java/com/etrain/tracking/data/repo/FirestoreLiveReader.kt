package com.etrain.tracking.data.repo

import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Live positions from Firestore (globalLivePositions) — written by the
 * server only: OFFICIAL_LIVE (syncFeeds / Digitraffic) and COMMUNITY_LIVE
 * (aggregateCommunityGps). No polling: a snapshot listener pushes updates.
 *
 * Positions flow through the same Room cache as the adapters, so
 * scheduledTrainsFor() excludes live trains and getETA() sees them.
 *
 * Query is a single orderBy + limit, so no composite index is needed.
 * Docs older than 15 min are dropped (same cutoff as proxyTrains) so a
 * stale position can never suppress a schedule marker forever.
 */
class FirestoreLiveReader(
    private val firestore: FirebaseFirestore?,
    private val cache: TrainCache,
    private val scope: CoroutineScope
) {
    private var registration: ListenerRegistration? = null

    fun start(onUpdate: (List<TrainPosition>) -> Unit) {
        if (firestore == null) return
        if (registration != null) return
        registration = firestore.collection("globalLivePositions")
            .orderBy("observedAtUtc", Query.Direction.DESCENDING)
            .limit(500)
            .addSnapshotListener { snap, _ ->
                val docs = snap?.documents ?: return@addSnapshotListener
                val now = System.currentTimeMillis()
                val positions = docs.mapNotNull { it.toTrainPosition() }
                    .filter { now - it.observedAtUtc <= 15 * 60 * 1000L }
                    .map { it.downgradeIfStale() }
                    .filter { it.isDisplayable }
                if (positions.isEmpty()) return@addSnapshotListener
                scope.launch(Dispatchers.IO) {
                    runCatching { cache.upsertAll(positions) }
                }
                onUpdate(positions)
            }
    }

    fun stop() {
        registration?.remove()
        registration = null
    }
}

private fun DocumentSnapshot.toTrainPosition(): TrainPosition? {
    val trainId = getString("trainId") ?: id
    val lat = getDouble("lat") ?: return null
    val lon = getDouble("lon") ?: return null
    val level = when (getString("level")) {
        "OFFICIAL_LIVE" -> TrackingLevel.OFFICIAL_LIVE
        "COMMUNITY_LIVE" -> TrackingLevel.COMMUNITY_LIVE
        "SCHEDULE_ESTIMATED" -> TrackingLevel.SCHEDULE_ESTIMATED
        "STALE_DATA" -> TrackingLevel.STALE_DATA
        else -> TrackingLevel.NOT_AVAILABLE
    }
    return TrainPosition(
        trainId = trainId,
        operatorId = getString("operatorId") ?: "",
        countryIso = getString("countryIso")
            ?: trainId.substringBefore(":").takeIf { it.length == 2 } ?: "",
        trainName = getString("trainName") ?: trainId,
        trainNumber = getString("trainNumber"),
        lat = lat,
        lon = lon,
        speedKph = getLong("speedKph")?.toInt(),
        bearing = getDouble("bearing"),
        delaySeconds = getLong("delaySeconds")?.toInt(),
        nextStationCode = null,
        level = level,
        sourceId = getString("sourceId") ?: "firestore",
        confidence = getDouble("confidence") ?: 0.5,
        observedAtUtc = getLong("observedAtUtc") ?: System.currentTimeMillis()
    )
}
