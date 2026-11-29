package com.etrain.tracking.data.routes

import android.util.LruCache
import com.etrain.tracking.data.db.RouteDao
import com.etrain.tracking.data.db.RouteEntity
import com.etrain.tracking.data.model.GeoMath
import com.etrain.tracking.data.model.GeoPoint
import com.etrain.tracking.data.model.RailRoute
import com.etrain.tracking.data.model.RouteSegment
import com.etrain.tracking.data.model.StationStop
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * Loads RailRoute documents from Firestore `globalRoutes`, validates them,
 * and caches the normalized result in Room for offline ETA calculation.
 *
 * Never throws for missing data — returns null so callers can fall back to
 * EtaResult.unknown().
 */
class RouteLoader(
    private val firestore: FirebaseFirestore?,
    private val dao: RouteDao?,
    private val clock: () -> Long = System::currentTimeMillis
) {
    companion object {
        private const val COLLECTION = "globalRoutes"
        private const val MEM_CACHE_SIZE = 64
        private const val DEFAULT_MAX_AGE_MS = 12L * 60 * 60 * 1000
        private const val ROUTE_RETENTION_MS = 30L * 24 * 60 * 60 * 1000
        private const val FALLBACK_KM_PER_MIN = 0.9   // ~54 km/h when timetable is missing
        private const val MAX_STOPS = 400
    }

    private val mem = LruCache<String, RailRoute>(MEM_CACHE_SIZE)

    suspend fun load(
        trainId: String,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
        forceRefresh: Boolean = false
    ): RailRoute? = withContext(Dispatchers.IO) {
        if (trainId.isBlank()) return@withContext null

        mem.get(trainId)?.let { return@withContext it }

        if (!forceRefresh) {
            dao?.readById(trainId)?.let { row ->
                if (clock() - row.fetchedAtUtc < maxAgeMs) {
                    RouteMapper.fromJson(row.payloadJson)?.let { cached ->
                        mem.put(trainId, cached)
                        return@withContext cached
                    }
                }
            }
        }

        val route = fetchRemote(trainId) ?: return@withContext null
        mem.put(trainId, route)
        dao?.upsert(
            RouteEntity(
                trainId = route.trainId,
                countryIso = route.countryIso,
                operatorId = route.operatorId,
                trainName = route.trainName,
                trainNumber = route.trainNumber,
                payloadJson = RouteMapper.toJson(route),
                fetchedAtUtc = clock()
            )
        )
        route
    }

    /** Prefetch every route of one country — used by the map at low zoom. */
    suspend fun loadByCountry(countryIso: String, limit: Int = 50): List<RailRoute> =
        withContext(Dispatchers.IO) {
            // 1) Locally imported / previously cached routes
            val fromCache: List<RailRoute> = runCatching {
                dao?.readByCountry(countryIso)
                    ?.mapNotNull { RouteMapper.fromJson(it.payloadJson) }
                    ?.filter { it.isUsable() }
                    ?: emptyList()
            }.getOrDefault(emptyList())

            // 2) Firestore routes — skipped silently when Firebase is not configured
            // (firestore is nullable in this class; the null-guard below keeps
            // the filed signature — without it this block does not compile.)
            val fromRemote: List<RailRoute> = runCatching {
                val fs = firestore ?: return@runCatching emptyList()
                val snap = fs.collection(COLLECTION)
                    .whereEqualTo("countryIso", countryIso)
                    .limit(limit.toLong())
                    .get().await()
                snap.documents.mapNotNull { parse(it.data) }.filter { it.isUsable() }
            }.getOrDefault(emptyList())

            (fromCache + fromRemote)
                .associateBy { it.trainId }
                .values
                .toList()
                .onEach { mem.put(it.trainId, it) }
        }

    /**
     * Public bridge so the local importer reuses the exact same parser as
     * Firestore documents — one code path, one set of guarantees.
     */
    fun parseExternal(raw: Map<String, Any?>?): RailRoute? = parse(raw)

    /** Saves a route to Room so it survives restart and feeds map + search. */
    suspend fun persistLocally(route: RailRoute) = withContext(Dispatchers.IO) {
        dao?.upsert(
            RouteEntity(
                trainId = route.trainId,
                countryIso = route.countryIso,
                operatorId = route.operatorId,
                trainName = route.trainName,
                trainNumber = route.trainNumber,
                payloadJson = RouteMapper.toJson(route),
                fetchedAtUtc = clock()   // fresh — bypasses the 12h staleness window
            )
        )
        mem.put(route.trainId, route)
    }

    /** All routes currently cached locally — used to build the search index. */
    suspend fun loadAllCached(): List<RailRoute> = withContext(Dispatchers.IO) {
        dao?.readAll()?.mapNotNull { RouteMapper.fromJson(it.payloadJson) }
            ?.filter { it.isUsable() }
            ?: emptyList()
    }

    data class LocalRouteMeta(
        val trainId: String,
        val trainName: String,
        val trainNumber: String?,
        val countryIso: String,
        val operatorId: String,
        val stopCount: Int,
        val totalDistanceKm: Double,
        val fetchedAtUtc: Long
    )

    suspend fun listLocalsWithMeta(): List<LocalRouteMeta> = withContext(Dispatchers.IO) {
        runCatching {
            dao?.readAllForManager()?.mapNotNull { row ->
                RouteMapper.fromJson(row.payloadJson)?.let { r ->
                    LocalRouteMeta(
                        trainId = r.trainId,
                        trainName = r.trainName,
                        trainNumber = r.trainNumber,
                        countryIso = r.countryIso,
                        operatorId = r.operatorId,
                        stopCount = r.stops.size,
                        totalDistanceKm = r.totalDistanceKm,
                        fetchedAtUtc = row.fetchedAtUtc
                    )
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun deleteLocal(trainId: String): Boolean = withContext(Dispatchers.IO) {
        mem.remove(trainId)
        (dao?.deleteById(trainId) ?: 0) > 0
    }

    suspend fun pruneCache() {
        dao?.deleteOlderThan(clock() - ROUTE_RETENTION_MS)
    }

    private suspend fun fetchRemote(trainId: String): RailRoute? = runCatching {
        val fs = firestore ?: return@runCatching null
        val snap = fs.collection(COLLECTION).document(trainId).get().await()
        if (!snap.exists()) null else parse(snap.data)
    }.getOrNull()

    private data class RawStop(
        val seq: Int,
        val code: String,
        val name: String,
        val lat: Double,
        val lon: Double,
        val arrUtc: Long?,
        val depUtc: Long?,
        val arrTod: String?,
        val depTod: String?,
        val dwell: Int
    )

    private fun zoneForCountry(iso: String): ZoneId = when (iso) {
        "BD" -> ZoneId.of("Asia/Dhaka")
        "IN" -> ZoneId.of("Asia/Kolkata")
        "PK" -> ZoneId.of("Asia/Karachi")
        "NP" -> ZoneId.of("Asia/Kathmandu")
        "LK" -> ZoneId.of("Asia/Colombo")
        "FI" -> ZoneId.of("Europe/Helsinki")
        "NO" -> ZoneId.of("Europe/Oslo")
        "GB" -> ZoneId.of("Europe/London")
        "DE" -> ZoneId.of("Europe/Berlin")
        "FR" -> ZoneId.of("Europe/Paris")
        "JP" -> ZoneId.of("Asia/Tokyo")
        "KR" -> ZoneId.of("Asia/Seoul")
        "CN" -> ZoneId.of("Asia/Shanghai")
        "AU" -> ZoneId.of("Australia/Sydney")
        "US" -> ZoneId.of("America/New_York")
        else  -> ZoneId.systemDefault()
    }

    private fun parse(raw: Map<String, Any?>?): RailRoute? {
        if (raw == null) return null

        val trainId = raw["trainId"] as? String ?: return null
        val countryIso = raw["countryIso"] as? String ?: return null
        val operatorId = raw["operatorId"] as? String ?: return null
        val trainName = raw["trainName"] as? String ?: return null

        val rawStops = raw["stops"] as? List<*> ?: return null
        if (rawStops.size < 2 || rawStops.size > MAX_STOPS) return null

        val parsed = rawStops.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val code = m["stationCode"] as? String ?: return@mapNotNull null
            val name = m["name"] as? String ?: return@mapNotNull null
            val lat = (m["lat"] as? Number)?.toDouble() ?: return@mapNotNull null
            val lon = (m["lon"] as? Number)?.toDouble() ?: return@mapNotNull null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null

            RawStop(
                seq = (m["sequence"] as? Number)?.toInt() ?: Int.MAX_VALUE,
                code = code, name = name, lat = lat, lon = lon,
                arrUtc = m["scheduledArrivalUtc"].asUtcMillis(),
                depUtc = m["scheduledDepartureUtc"].asUtcMillis(),
                arrTod = m["arrTimeOfDay"] as? String,
                depTod = m["depTimeOfDay"] as? String,
                dwell = (m["dwellSeconds"] as? Number)?.toInt()?.coerceIn(0, 3600) ?: 60
            )
        }

        val sorted = parsed.sortedBy { it.seq }
        if (sorted.size < 2) return null

        val zone = runCatching {
            (raw["timezone"] as? String)?.let { ZoneId.of(it) }
        }.getOrNull() ?: zoneForCountry(countryIso)

        val hasTimeOfDay = sorted.any { it.arrTod != null || it.depTod != null }
        val expandedTimes: List<Pair<Long?, Long?>>? = if (hasTimeOfDay) {
            DailySchedule.expandRoute(
                zone = zone,
                stops = sorted.map { Triple(it.arrTod, it.depTod, it.dwell) }
            )
        } else null
        if (hasTimeOfDay && expandedTimes == null) return null

        val stops = sorted.mapIndexed { i, s ->
            StationStop(
                sequence = i,
                stationCode = s.code,
                name = s.name,
                lat = s.lat,
                lon = s.lon,
                scheduledArrivalUtc = expandedTimes?.getOrNull(i)?.first ?: s.arrUtc,
                scheduledDepartureUtc = expandedTimes?.getOrNull(i)?.second ?: s.depUtc,
                dwellSeconds = s.dwell
            )
        }

        val storedSegs = raw["segments"] as? List<*>
        val segments = if (storedSegs != null && storedSegs.size == stops.size - 1) {
            storedSegs.mapIndexed { i, item ->
                @Suppress("UNCHECKED_CAST")
                val m = item as? Map<String, Any?> ?: return null
                val d = (m["distanceKm"] as? Number)?.toDouble() ?: return null
                val mins = (m["scheduledMinutes"] as? Number)?.toDouble()
                RouteSegment(
                    from = stops[i], to = stops[i + 1],
                    distanceKm = d,
                    scheduledMinutes = mins?.takeIf { it > 0.0 } ?: (d / FALLBACK_KM_PER_MIN)
                )
            }
        } else {
            stops.zipWithNext { a, b ->
                val d = GeoMath.haversineKm(GeoPoint(a.lat, a.lon), GeoPoint(b.lat, b.lon))
                val mins = if (a.scheduledDepartureUtc != null && b.scheduledArrivalUtc != null)
                    (b.scheduledArrivalUtc!! - a.scheduledDepartureUtc!!) / 60_000.0
                else 0.0
                RouteSegment(
                    from = a, to = b,
                    distanceKm = d,
                    scheduledMinutes = mins.takeIf { it > 0.0 } ?: (d / FALLBACK_KM_PER_MIN)
                )
            }
        }
        if (segments.size != stops.size - 1) return null

        val route = RailRoute(
            trainId = trainId,
            countryIso = countryIso,
            operatorId = operatorId,
            trainName = trainName,
            trainNumber = raw["trainNumber"] as? String,
            stops = stops,
            segments = segments
        )
        return if (route.isUsable()) route else null
    }

    private fun Any?.asUtcMillis(): Long? = when (this) {
        null -> null
        is Timestamp -> seconds * 1000L + nanoseconds / 1_000_000L
        is Number -> toLong()
        is String -> toLongOrNull()
        else -> null
    }
}
