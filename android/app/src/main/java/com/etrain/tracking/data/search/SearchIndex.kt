package com.etrain.tracking.data.search

import com.etrain.tracking.data.model.GeoPoint
import com.etrain.tracking.data.model.GeoMath
import com.etrain.tracking.data.model.RailRoute
import java.util.concurrent.atomic.AtomicReference

/**
 * In-memory search index over loaded routes.
 *
 * Scope: works on whatever routes the client has cached (RouteLoader.loadAllCached).
 * It is NOT a global index — a country that was never opened has no routes here.
 * That limitation is intentional for Phase 3; a global `globalTrains` collection
 * comes later.
 */
class SearchIndex {

    private data class TrainDoc(
        val route: RailRoute,
        val nameLc: String,
        val numberLc: String,
        val operatorLc: String,
        val originLc: String,
        val destinationLc: String,
        val stopNamesLc: List<String>
    )

    private data class StationDoc(
        val code: String,
        val nameLc: String,
        val countryIso: String,
        val lat: Double,
        val lon: Double,
        val trainIds: MutableSet<String> = mutableSetOf()
    )

    private val trainDocs = AtomicReference<List<TrainDoc>>(emptyList())
    private val stationDocs = AtomicReference<Map<String, StationDoc>>(emptyMap())
    private val sourceRouteIds = AtomicReference<Set<String>>(emptySet())

    val size: Int get() = trainDocs.get().size
    val stationCount: Int get() = stationDocs.get().size

    /** Rebuild only when the route set actually changed. */
    fun rebuildIfChanged(routes: List<RailRoute>): Boolean {
        val newIds = routes.map { it.trainId }.toSet()
        if (newIds == sourceRouteIds.get()) return false
        rebuild(routes)
        return true
    }

    fun rebuild(routes: List<RailRoute>) {
        val usable = routes.filter { it.isUsable() }

        val trains = usable.map { r ->
            TrainDoc(
                route = r,
                nameLc = r.trainName.lowercase(),
                numberLc = (r.trainNumber ?: "").lowercase(),
                operatorLc = r.operatorId.lowercase(),
                originLc = r.stops.first().name.lowercase(),
                destinationLc = r.stops.last().name.lowercase(),
                stopNamesLc = r.stops.map { it.name.lowercase() }
            )
        }

        val stations = mutableMapOf<String, StationDoc>()
        for (r in usable) {
            for (s in r.stops) {
                val key = "${r.countryIso}:${s.stationCode}"
                val doc = stations.getOrPut(key) {
                    StationDoc(
                        code = s.stationCode,
                        nameLc = s.name.lowercase(),
                        countryIso = r.countryIso,
                        lat = s.lat,
                        lon = s.lon
                    )
                }
                doc.trainIds += r.trainId
            }
        }

        trainDocs.set(trains)
        stationDocs.set(stations)
        sourceRouteIds.set(usable.map { it.trainId }.toSet())
    }

    fun searchTrains(
        query: String,
        countryIso: String? = null,
        limit: Int = 50
    ): List<TrainSearchResult> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()

        return trainDocs.get()
            .asSequence()
            .filter { countryIso == null || it.route.countryIso == countryIso }
            .map { doc -> doc to trainScore(q, doc) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { (doc, sc) ->
                val r = doc.route
                TrainSearchResult(
                    trainId = r.trainId,
                    trainName = r.trainName,
                    trainNumber = r.trainNumber,
                    countryIso = r.countryIso,
                    operatorId = r.operatorId,
                    originName = r.stops.first().name,
                    destinationName = r.stops.last().name,
                    stopCount = r.stops.size,
                    totalDistanceKm = r.totalDistanceKm,
                    score = sc
                )
            }
            .toList()
    }

    fun searchStations(
        query: String,
        countryIso: String? = null,
        limit: Int = 50
    ): List<StationSearchResult> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()

        return stationDocs.get().values
            .asSequence()
            .filter { countryIso == null || it.countryIso == countryIso }
            .map { doc ->
                doc to maxOf(fieldScore(q, doc.nameLc), fieldScore(q, doc.code.lowercase()))
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { (doc, _) ->
                StationSearchResult(
                    stationCode = doc.code,
                    name = doc.nameLc.replaceFirstChar { it.uppercase() },
                    countryIso = doc.countryIso,
                    lat = doc.lat,
                    lon = doc.lon,
                    trainIds = doc.trainIds.toList()
                )
            }
            .toList()
    }

    /** Trains whose current position is inside [radiusKm]. Requires live parks. */
    fun trainsWithin(
        center: GeoPoint,
        routes: List<RailRoute>,
        radiusKm: Double = 25.0
    ): List<TrainSearchResult> {
        return routes
            .filter { it.isUsable() }
            .mapNotNull { r ->
                val nearest = r.stops.minByOrNull {
                    GeoMath.haversineKm(center, GeoPoint(it.lat, it.lon))
                } ?: return@mapNotNull null
                val d = GeoMath.haversineKm(center, GeoPoint(nearest.lat, nearest.lon))
                if (d > radiusKm) null else TrainSearchResult(
                    trainId = r.trainId,
                    trainName = r.trainName,
                    trainNumber = r.trainNumber,
                    countryIso = r.countryIso,
                    operatorId = r.operatorId,
                    originName = r.stops.first().name,
                    destinationName = r.stops.last().name,
                    stopCount = r.stops.size,
                    totalDistanceKm = r.totalDistanceKm,
                    score = (100 - d.toInt()).coerceAtLeast(0)
                )
            }
            .sortedByDescending { it.score }
    }

    // ---- scoring ----

    private fun fieldScore(q: String, target: String): Int = when {
        target.isEmpty() -> 0
        target == q -> 100
        target.startsWith(q) -> 80
        target.contains(" $q") -> 60
        target.contains(q) -> 40
        else -> 0
    }

    private fun trainScore(q: String, doc: TrainDoc): Int {
        val primary = maxOf(
            fieldScore(q, doc.nameLc),
            fieldScore(q, doc.numberLc)
        )
        if (primary > 0) return primary

        var best = 0
        if (doc.originLc.contains(q)) best = maxOf(best, 50)
        if (doc.destinationLc.contains(q)) best = maxOf(best, 50)
        for (sn in doc.stopNamesLc) {
            if (sn == q) { best = maxOf(best, 60); break }
            if (sn.contains(q)) best = maxOf(best, 35)
        }
        if (doc.operatorLc.contains(q)) best = maxOf(best, 25)
        return best
    }
}
