package com.etrain.tracking.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.etrain.tracking.R
import com.etrain.tracking.data.eta.EtaBasis
import com.etrain.tracking.data.eta.EtaResult
import com.etrain.tracking.data.eta.StationEta
import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SheetBg = Color(0xFF141B2B)
private val CardBg = Color(0xFF0A1020)
private val LineColor = Color(0xFF22304A)
private val TextMuted = Color(0xFF94A3B8)
private val Emerald = Color(0xFF34D399)
private val Blue = Color(0xFF60A5FA)
private val Amber = Color(0xFFFBBF24)
private val Orange = Color(0xFFF97316)
private val Grey = Color(0xFF94A3B8)

private data class Chip(val label: String, val color: Color)

/** Live status of the train itself. Must never be hidden from the user. */
private fun statusColor(level: TrackingLevel): Color = when (level) {
    TrackingLevel.OFFICIAL_LIVE -> Emerald
    TrackingLevel.COMMUNITY_LIVE -> Blue
    TrackingLevel.SCHEDULE_ESTIMATED -> Amber
    TrackingLevel.STALE_DATA -> Orange
    TrackingLevel.NOT_AVAILABLE -> Grey
}

@Composable
private fun statusLabel(level: TrackingLevel): String = stringResource(
    when (level) {
        TrackingLevel.OFFICIAL_LIVE -> R.string.status_official_live
        TrackingLevel.COMMUNITY_LIVE -> R.string.status_community_live
        TrackingLevel.SCHEDULE_ESTIMATED -> R.string.status_schedule_estimated
        TrackingLevel.STALE_DATA -> R.string.status_stale
        TrackingLevel.NOT_AVAILABLE -> R.string.status_unavailable
    }
)

/** How the arrival estimate was produced — separate concept from live status. */
private fun basisColor(basis: EtaBasis): Color = when (basis) {
    EtaBasis.OFFICIAL_GPS -> Emerald
    EtaBasis.COMMUNITY_GPS -> Blue
    EtaBasis.SCHEDULE_ONLY -> Amber
}

@Composable
private fun basisLabel(basis: EtaBasis): String = stringResource(
    when (basis) {
        EtaBasis.OFFICIAL_GPS -> R.string.eta_basis_gps
        EtaBasis.COMMUNITY_GPS -> R.string.eta_basis_community
        EtaBasis.SCHEDULE_ONLY -> R.string.eta_basis_timetable
    }
)

private val ClockFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

private fun formatClock(utcMillis: Long, zone: ZoneId): String =
    ClockFmt.format(Instant.ofEpochMilli(utcMillis).atZone(zone))

private fun formatDelay(seconds: Int): String {
    val mins = (seconds.coerceAtLeast(Int.MIN_VALUE) / 60)
    val abs = kotlin.math.abs(mins)
    return when {
        abs < 1 -> "On time"
        mins > 0 -> "${abs} min late"
        else -> "${abs} min early"
    }
}

private fun formatDistance(km: Double): String =
    if (km < 1.0) "${(km * 1000).toInt()} m"
    else String.format(Locale.getDefault(), "%.1f km", km)

@Composable
fun TrainSheet(
    train: TrainPosition,
    eta: EtaResult? = null,
    stationZone: ZoneId = ZoneId.systemDefault(),
    onDismiss: () -> Unit = {},
    onOpenDetails: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val windowMin = eta?.arrivalWindowSeconds?.div(60) ?: 0

    Surface(
        modifier = modifier.fillMaxWidth().padding(12.dp),
        color = SheetBg,
        shape = RoundedCornerShape(22.dp),
        tonalElevation = 0.dp
    ) {
        Column(Modifier.padding(20.dp)) {

            // ---- drag handle ----
            Box(
                Modifier.align(Alignment.CenterHorizontally)
                    .width(40.dp).height(4.dp)
                    .background(LineColor, RoundedCornerShape(2.dp))
            )
            Spacer(Modifier.height(16.dp))

            // ---- header ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        train.trainName,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        buildString {
                            append(train.countryIso).append(" · ").append(train.operatorId)
                            train.trainNumber?.let { append(" · #").append(it) }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        train.speedKph?.let { "$it" } ?: "—",
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Text("km/h", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- status + basis chips ----
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill(statusLabel(train.level), statusColor(train.level))
                eta?.let { StatusPill(basisLabel(it.basis), basisColor(it.basis)) }
            }

            if (train.stationaryAtOrigin && train.nextDepartureUtc != null) {
                Spacer(Modifier.height(10.dp))
                Surface(color = CardBg, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        stringResource(R.string.sheet_starts_at, formatClock(train.nextDepartureUtc!!, stationZone)),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = Amber
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // ---- progress ----
            if (eta != null && eta.progressPercent > 0.0) {
                val progressFraction = (eta.progressPercent / 100.0).toFloat()
                val progressDesc =
                    "Journey progress ${eta.progressPercent.toInt()} percent"
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier.fillMaxWidth().height(6.dp)
                        .semantics { contentDescription = progressDesc },
                    color = Emerald,
                    trackColor = CardBg
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        String.format(Locale.getDefault(), "%.0f%% complete", eta.progressPercent),
                        style = MaterialTheme.typography.labelSmall, color = TextMuted
                    )
                    Text(
                        formatDistance(eta.distanceRemainingKm) + " " + "remaining",
                        style = MaterialTheme.typography.labelSmall, color = TextMuted
                    )
                }
            } else {
                Box(
                    Modifier.fillMaxWidth().height(6.dp)
                        .background(CardBg, RoundedCornerShape(3.dp))
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Journey progress unavailable — route data missing",
                    style = MaterialTheme.typography.labelSmall, color = Amber
                )
            }

            Spacer(Modifier.height(16.dp))

            // ---- next station ----
            if (eta?.nextStation != null) {
                NextStationCard(eta.nextStation, stationZone, windowMin)
            } else {
                NotAvailableCard()
            }

            Spacer(Modifier.height(12.dp))

            // ---- destination + delay ----
            if (eta?.destination != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    InfoTile(
                        modifier = Modifier.weight(1f),
                        label = "Final arrival",
                        value = formatClock(eta.destination.etaUtc, stationZone),
                        sub = "±$windowMin min",
                        accent = Emerald
                    )
                    InfoTile(
                        modifier = Modifier.weight(1f),
                        label = "Delay",
                        value = formatDelay(eta.estimatedDelaySeconds),
                        sub = "as estimated",
                        accent = if (eta.estimatedDelaySeconds > 60) Orange else TextMuted
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            // ---- confidence ----
            eta?.let {
                val pct = (it.confidence * 100).toInt()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Prediction confidence",
                        style = MaterialTheme.typography.labelSmall, color = TextMuted,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "$pct%",
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            pct >= 70 -> Emerald
                            pct >= 40 -> Amber
                            else -> Orange
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { it.confidence.toFloat() },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    color = when {
                        pct >= 70 -> Emerald
                        pct >= 40 -> Amber
                        else -> Orange
                    },
                    trackColor = CardBg
                )
                Spacer(Modifier.height(14.dp))
            }

            // ---- honesty footer ----
            Text(
                "Estimated times are not official railway announcements.",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )

            Spacer(Modifier.height(14.dp))

            // ---- actions ----
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onOpenDetails,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, LineColor)
                ) { Text("Details", color = Color.White) }
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, LineColor)
                ) { Text("Close", color = Color.White) }
            }
        }
    }
}

@Composable
private fun StatusPill(label: String, color: Color) {
    Row(
        modifier = Modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(7.dp).background(color, RoundedCornerShape(50)))
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun NextStationCard(station: StationEta, zone: ZoneId, windowMin: Int) {
    Surface(color = CardBg, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "NEXT STOP",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    formatDistance(station.distanceRemainingKm) + " away",
                    style = MaterialTheme.typography.labelSmall, color = TextMuted
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                station.stationName,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatClock(station.etaUtc, zone),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Emerald,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(10.dp))
                Text("±$windowMin min", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                Spacer(Modifier.weight(1f))
                Text(
                    formatDelay(station.delaySeconds),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (station.delaySeconds > 60) Orange else TextMuted
                )
            }
        }
    }
}

@Composable
private fun NotAvailableCard() {
    Surface(color = CardBg, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text("NEXT STOP", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Spacer(Modifier.height(6.dp))
            Text(
                "DATA NOT AVAILABLE",
                style = MaterialTheme.typography.titleSmall,
                color = Grey,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "No reliable position or timetable for this train.",
                style = MaterialTheme.typography.labelSmall, color = TextMuted
            )
        }
    }
}

@Composable
private fun InfoTile(
    modifier: Modifier,
    label: String,
    value: String,
    sub: String,
    accent: Color
) {
    Surface(modifier = modifier, color = CardBg, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Spacer(Modifier.height(6.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            Text(sub, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        }
    }
}
