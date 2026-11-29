package com.etrain.tracking.data.repo

import com.etrain.tracking.data.adapters.AdapterHealth
import com.etrain.tracking.data.adapters.RailAdapter
import com.etrain.tracking.data.eta.ETAEngine
import com.etrain.tracking.data.eta.EtaResult
import com.etrain.tracking.data.model.RailRoute
import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition
import com.etrain.tracking.data.routes.RouteLoader
import com.etrain.tracking.data.routes.RouteToPosition
import kotlinx.coroutines.delay

class TrainRepository(
    val adapters: List<RailAdapter>,
    val cache: TrainCache,
    private val etaEngine: ETAEngine = ETAEngine(),   // নতুন প্যারাম, ডিফল্ট দেওয়া
    private val routeLoader: RouteLoader? = null      // নতুন
) {
    private val failureCount = mutableMapOf<String, Int>()
    private val openCircuits = mutableSetOf<String>()

    suspend fun refreshAll(): Pair<List<TrainPosition>, List<AdapterHealth>> {
        val all = mutableListOf<TrainPosition>()
        val health = mutableListOf<AdapterHealth>()

        for (a in adapters) {
            if (a.sourceId in openCircuits) {
                health += AdapterHealth(a.sourceId, false, 0, 0, null, "circuit open")
                continue
            }
            val started = System.currentTimeMillis()
            var attempt = 0
            while (true) {
                try {
                    val items = a.fetchPositions().map { it.downgradeIfStale() }
                    all += items
                    failureCount[a.sourceId] = 0
                    health += AdapterHealth(
                        a.sourceId, true,
                        System.currentTimeMillis() - started, items.size,
                        System.currentTimeMillis()
                    )
                    break
                } catch (e: Exception) {
                    if (++attempt >= 3) {
                        val fails = (failureCount[a.sourceId] ?: 0) + 1
                        failureCount[a.sourceId] = fails
                        if (fails >= 5) openCircuits += a.sourceId   // trip after 5 bad cycles
                        health += AdapterHealth(
                            a.sourceId, false,
                            System.currentTimeMillis() - started, 0, null, e.message
                        )
                        break
                    }
                    delay(500L * (1 shl attempt))   // exponential backoff
                }
            }
        }

        cache.upsertAll(all)
        return all to health
    }

    /** Level 1–3 ETA. Never outputs a coordinate, only times — safe when GPS is absent. */
    suspend fun getETA(route: RailRoute): EtaResult {
        val cached = cache.readById(route.trainId)
        val live = cached?.downgradeIfStale()
        return etaEngine.estimate(route, live)
    }

    /** Convenience overload — returns null when the route does not exist. */
    suspend fun getETA(trainId: String): EtaResult? {
        val loader = routeLoader ?: return null
        val route = loader.load(trainId) ?: return null
        return getETA(route)
    }

    /**
     * Level 3 positions for a country. Only used for trains WITHOUT a live feed,
     * so an official GPS reading is never overwritten by a guessed position.
     */
    suspend fun scheduledTrainsFor(countryIso: String): List<TrainPosition> {
        val loader = routeLoader ?: return emptyList()
        val liveIds = cache.readAll()
            .filter { it.countryIso == countryIso }
            .map { it.trainId }
            .toSet()

        return runCatching {
            loader.loadByCountry(countryIso)
                .mapNotNull { route ->
                    RouteToPosition.scheduledPosition(route)
                        ?: RouteToPosition.idlePosition(route)
                }
                .filter { it.trainId !in liveIds }
        }.getOrDefault(emptyList())
    }

    /** Level 4 fallback: never invent coordinates. */
    fun forDisplay(positions: List<TrainPosition>): List<TrainPosition> =
        positions.filter { it.isDisplayable }

    fun markUnavailable(trainId: String): TrainPosition =
        throw IllegalStateException("Route through Firestore lookup for $trainId")
}

interface TrainCache {
    suspend fun upsertAll(items: List<TrainPosition>)
    suspend fun readAll(): List<TrainPosition>
    suspend fun readById(trainId: String): TrainPosition?   // নতুন
}
