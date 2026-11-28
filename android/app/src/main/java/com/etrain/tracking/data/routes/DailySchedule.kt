package com.etrain.tracking.data.routes

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Expands a route's time-of-day schedule into absolute UTC millis for
 * the trip nearest to "now". Keeps seed data stable forever — the seed
 * stores only HH:mm strings, the client expands them at read time.
 *
 * Handles overnight journeys: a stop whose time is earlier than the
 * previous stop's time rolls to the next day.
 */
object DailySchedule {

    private fun hhmm(s: String?): Pair<Int, Int>? {
        if (s == null) return null
        val p = s.split(":")
        if (p.size != 2) return null
        val h = p[0].toIntOrNull() ?: return null
        val m = p[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h to m
    }

    /**
     * @param stops  List of (arrTimeOfDay, depTimeOfDay, dwellSeconds). Either time
     *               may be null for terminus stops.
     * @return       List of (arrivalUtc, departureUtc) aligned with `stops`,
     *               or null if any time string is unparseable.
     */
    fun expandRoute(
        zone: ZoneId,
        stops: List<Triple<String?, String?, Int>>,
        now: Long = System.currentTimeMillis()
    ): List<Pair<Long?, Long?>>? {
        if (stops.isEmpty()) return null

        val firstDep = hhmm(stops.first().second) ?: hhmm(stops.first().first) ?: return null

        val nowZdt = Instant.ofEpochMilli(now).atZone(zone)
        var anchorDate: LocalDate = nowZdt.toLocalDate()
        val firstToday = anchorDate.atTime(firstDep.first, firstDep.second).atZone(zone)

        // If the trip is already more than 8h in the past, target tomorrow's run.
        if (nowZdt.isAfter(firstToday.plusHours(8))) anchorDate = anchorDate.plusDays(1)

        val result = mutableListOf<Pair<Long?, Long?>>()
        var prevEpochSec = anchorDate.atStartOfDay(zone).toEpochSecond()

        for ((arrStr, depStr, _) in stops) {
            val arrMs = arrStr?.let { expandOne(it, anchorDate, zone, prevEpochSec) }
            if (arrStr != null && arrMs == null) return null
            arrMs?.let { prevEpochSec = it / 1000 }

            val depMs = depStr?.let { expandOne(it, anchorDate, zone, prevEpochSec) }
            if (depStr != null && depMs == null) return null
            depMs?.let { prevEpochSec = it / 1000 }

            result += arrMs to depMs
        }
        return result
    }

    private fun expandOne(
        hhmmStr: String,
        anchor: LocalDate,
        zone: ZoneId,
        afterEpochSec: Long
    ): Long? {
        val hm = hhmm(hhmmStr) ?: return null
        var zdt = anchor.atTime(hm.first, hm.second).atZone(zone)
        while (zdt.toEpochSecond() < afterEpochSec) zdt = zdt.plusDays(1)
        return zdt.toInstant().toEpochMilli()
    }
}
