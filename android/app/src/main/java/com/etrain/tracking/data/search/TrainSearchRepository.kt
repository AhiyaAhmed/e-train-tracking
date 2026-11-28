package com.etrain.tracking.data.search

import com.etrain.tracking.data.model.GeoPoint
import com.etrain.tracking.data.routes.RouteLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class TrainSearchRepository(
    private val routeLoader: RouteLoader,
    private val index: SearchIndex = SearchIndex()
) {
    /** Countries we currently have seed routes for. Prewarmed so search is useful cold. */
    companion object {
        private val PREWARM_COUNTRIES = listOf("BD", "FI")
    }

    suspend fun prewarm() = withContext(Dispatchers.IO) {
        for (iso in PREWARM_COUNTRIES) {
            runCatching { routeLoader.loadByCountry(iso) }
        }
        refreshIndex()
    }

    suspend fun refreshIndex() = withContext(Dispatchers.IO) {
        val cached = routeLoader.loadAllCached()
        index.rebuildIfChanged(cached)
        cached.size
    }

    suspend fun searchTrains(
        query: String,
        countryIso: String? = null,
        limit: Int = 50
    ): List<TrainSearchResult> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        if (index.size == 0) refreshIndex()
        index.searchTrains(query, countryIso, limit)
    }

    suspend fun searchStations(
        query: String,
        countryIso: String? = null,
        limit: Int = 50
    ): List<StationSearchResult> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        if (index.size == 0) refreshIndex()
        index.searchStations(query, countryIso, limit)
    }

    suspend fun nearby(lat: Double, lon: Double, radiusKm: Double = 25.0): List<TrainSearchResult> =
        withContext(Dispatchers.IO) {
            val cached = routeLoader.loadAllCached()
            index.trainsWithin(GeoPoint(lat, lon), cached, radiusKm)
        }

    suspend fun loadRoute(trainId: String) = routeLoader.load(trainId)
}
