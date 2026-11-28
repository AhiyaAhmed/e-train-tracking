package com.etrain.tracking.data.eta

import com.etrain.tracking.data.model.GeoMath
import com.etrain.tracking.data.model.GeoPoint
import com.etrain.tracking.data.model.RailRoute
import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition
import kotlin.math.exp
import kotlin.math.roundToInt

/** How the estimate was produced — must be shown in the UI, never hidden. */
enum class EtaBasis { OFFICIAL_GPS, COMMUNITY_GPS, SCHEDULE_ONLY }

data class StationEta(
    val stationCode: String,
    val stationName: String,
    val sequence: Int,
    val etaUtc: Long,
    val delaySeconds: Int,
    val distanceRemainingKm: Double,
    val confidence: Double
)

data class EtaResult(
    val trainId: String,
    val generatedAtUtc: Long,
    val basis: EtaBasis,
    val progressPercent: Double,
    val segmentIndex: Int,
    val distanceRemainingKm: Double,
    val effectiveSpeedKph: Double,
    val nextStation: StationEta?,
    val destination: StationEta?,
    val estimatedDelaySeconds: Int,
    val arrivalWindowSeconds: Int,
    val confidence: Double,
    val upcoming: List<StationEta>
) {
    companion object {
        fun unknown(trainId: String, now: Long) = EtaResult(
            trainId = trainId,
            generatedAtUtc = now,
            basis = EtaBasis.SCHEDULE_ONLY,
            progressPercent = 0.0,
            segmentIndex = 0,
            distanceRemainingKm = 0.0,
            effectiveSpeedKph = 0.0,
            nextStation = null,
            destination = null,
            estimatedDelaySeconds = 0,
            arrivalWindowSeconds = 0,
            confidence = 0.0,
            upcoming = emptyList()
        )
    }
}

/** Phase 4: back with Firestore historical segment speeds. */
interface TravelHistoryProvider {
    fun averageSpeedKph(trainId: String, segmentIndex: Int): Double?
}

object NullTravelHistory : TravelHistoryProvider {
    override fun averageSpeedKph(trainId: String, segmentIndex: Int): Double? = null
}

class ETAEngine(
    private val history: TravelHistoryProvider = NullTravelHistory,
    private val clock: () -> Long = System::currentTimeMillis
) {
    companion object {
        private const val MIN_SPEED_KPH = 5.0
        private const val MAX_SPEED_KPH = 350.0
        private const val DEFAULT_SPEED_KPH = 55.0
        private const val MAX_SNAP_KM = 15.0      // reject positions this far off the line
        private const val MAX_POSITION_AGE_SEC = 1800L
    }

    private data class Snap(val segmentIndex: Int, val fraction: Double, val offsetKm: Double)

    fun estimate(route: RailRoute, position: TrainPosition?): EtaResult {
        val now = clock()
        if (!route.isUsable()) return EtaResult.unknown(route.trainId, now)

        val segments = route.segments
        val stops = route.stops

        val usable = position?.takeIf {
            it.lat != null && it.lon != null && it.ageSeconds() < MAX_POSITION_AGE_SEC
        }
        val snap = usable?.let { snapToRoute(route, GeoPoint(it.lat!!, it.lon!!)) }
            ?.takeIf { it.offsetKm <= MAX_SNAP_KM }

        val segIndex: Int
        val fraction: Double
        val basis: EtaBasis

        if (snap != null && usable != null) {
            segIndex = snap.segmentIndex
            fraction = snap.fraction
            basis = when (usable.level) {
                TrackingLevel.OFFICIAL_LIVE -> EtaBasis.OFFICIAL_GPS
                TrackingLevel.COMMUNITY_LIVE -> EtaBasis.COMMUNITY_GPS
                else -> EtaBasis.SCHEDULE_ONLY   // stale data never claims GPS basis
            }
        } else {
            val guess = scheduleSnap(route, now)
            segIndex = guess.first
            fraction = guess.second
            basis = EtaBasis.SCHEDULE_ONLY
        }

        val effectiveSpeed = usable?.speedKph?.toDouble()
            ?.takeIf { it in MIN_SPEED_KPH..MAX_SPEED_KPH }
            ?: history.averageSpeedKph(route.trainId, segIndex)
            ?: scheduledSpeedKph(segments[segIndex])
            ?: DEFAULT_SPEED_KPH

        val upcoming = buildUpcoming(route, now, segIndex, fraction, effectiveSpeed, basis, usable)

        val totalKm = route.totalDistanceKm
        val traveledKm = segments.take(segIndex).sumOf { it.distanceKm } +
            segments[segIndex].distanceKm * fraction
        val progress = if (totalKm > 0) (traveledKm / totalKm * 100.0).coerceIn(0.0, 100.0) else 0.0

        val next = upcoming.firstOrNull()
        val destination = upcoming.lastOrNull()
        val confidence = next?.confidence ?: 0.0
        val horizonSec = destination?.let { (it.etaUtc - now) / 1000.0 } ?: 0.0
        val window = ((1.0 - confidence) * horizonSec * 0.5).roundToInt().coerceAtLeast(60)

        return EtaResult(
            trainId = route.trainId,
            generatedAtUtc = now,
            basis = basis,
            progressPercent = progress,
            segmentIndex = segIndex,
            distanceRemainingKm = (totalKm - traveledKm).coerceAtLeast(0.0),
            effectiveSpeedKph = effectiveSpeed,
            nextStation = next,
            destination = destination,
            estimatedDelaySeconds = destination?.delaySeconds ?: 0,
            arrivalWindowSeconds = window,
            confidence = confidence,
            upcoming = upcoming
        )
    }

    private fun buildUpcoming(
        route: RailRoute,
        now: Long,
        segIndex: Int,
        fraction: Double,
        speedKph: Double,
        basis: EtaBasis,
        position: TrainPosition?
    ): List<StationEta> {
        val segments = route.segments
        val stops = route.stops
        val out = mutableListOf<StationEta>()

        var distanceKm = segments[segIndex].distanceKm * (1.0 - fraction)
        var dwellSec = 0

        for (k in (segIndex + 1) until stops.size) {
            if (k > segIndex + 1) {
                distanceKm += segments[k - 1].distanceKm
                dwellSec += stops[k - 1].dwellSeconds
            }
            val travelMs = (distanceKm / speedKph * 3_600_000.0).toLong()
            val etaUtc = now + travelMs + dwellSec * 1000L
            val scheduled = stops[k].scheduledArrivalUtc
            val delay = scheduled?.let { ((etaUtc - it) / 1000).toInt() } ?: 0

            out += StationEta(
                stationCode = stops[k].stationCode,
                stationName = stops[k].name,
                sequence = stops[k].sequence,
                etaUtc = etaUtc,
                delaySeconds = delay,
                distanceRemainingKm = distanceKm,
                confidence = confidenceFor(basis, position, etaUtc - now, distanceKm)
            )
        }
        return out
    }

    private fun scheduleSnap(route: RailRoute, now: Long): Pair<Int, Double> {
        val stops = route.stops
        for (k in 1 until stops.size) {
            val arr = stops[k].scheduledArrivalUtc ?: continue
            val depPrev = stops[k - 1].scheduledDepartureUtc ?: continue
            if (now < arr) {
                val span = (arr - depPrev).toDouble().coerceAtLeast(1.0)
                return (k - 1) to ((now - depPrev) / span).coerceIn(0.0, 1.0)
            }
        }
        val last = route.segments.lastIndex
        return last to 1.0
    }

    private fun snapToRoute(route: RailRoute, p: GeoPoint): Snap {
        var best = Snap(0, 0.0, Double.MAX_VALUE)
        route.segments.forEachIndexed { i, seg ->
            val a = GeoPoint(seg.from.lat, seg.from.lon)
            val b = GeoPoint(seg.to.lat, seg.to.lon)
            val f = GeoMath.projectFraction(p, a, b)
            val d = GeoMath.haversineKm(p, GeoMath.lerp(a, b, f))
            if (d < best.offsetKm) best = Snap(i, f, d)
        }
        return best
    }

    private fun scheduledSpeedKph(segment: com.etrain.tracking.data.model.RouteSegment): Double? =
        if (segment.scheduledMinutes > 0.0)
            segment.distanceKm / segment.scheduledMinutes * 60.0
        else null

    private fun confidenceFor(
        basis: EtaBasis,
        position: TrainPosition?,
        horizonMs: Long,
        distanceKm: Double
    ): Double {
        val base = when (basis) {
            EtaBasis.OFFICIAL_GPS -> 0.92
            EtaBasis.COMMUNITY_GPS -> 0.72
            EtaBasis.SCHEDULE_ONLY -> 0.45
        }
        val ageSec = position?.ageSeconds() ?: 600L
        val ageFactor = exp(-ageSec / 420.0).coerceIn(0.15, 1.0)
        val horizonHours = horizonMs / 3_600_000.0
        val horizonFactor = 1.0 / (1.0 + horizonHours * 0.18)
        val distanceFactor = 1.0 / (1.0 + distanceKm / 900.0)
        return (base * ageFactor * horizonFactor * distanceFactor).coerceIn(0.05, 0.97)
    }
}
