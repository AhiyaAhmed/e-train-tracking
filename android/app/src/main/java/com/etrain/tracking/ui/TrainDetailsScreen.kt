package com.etrain.tracking.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.etrain.tracking.data.chat.ChatRepository
import com.etrain.tracking.data.eta.EtaBasis
import com.etrain.tracking.data.eta.EtaResult
import com.etrain.tracking.data.model.RailRoute
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Bg = Color(0xFF0A1020)
private val Card = Color(0xFF141B2B)
private val Line = Color(0xFF22304A)
private val Muted = Color(0xFF94A3B8)
private val Emerald = Color(0xFF34D399)
private val Blue = Color(0xFF60A5FA)
private val Amber = Color(0xFFFBBF24)
private val Orange = Color(0xFFF97316)

private val clockFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

private fun clockOrDash(ms: Long?, zone: ZoneId): String =
    ms?.let { clockFmt.format(Instant.ofEpochMilli(it).atZone(zone)) } ?: "—"

private fun zoneOf(route: RailRoute): ZoneId = when (route.countryIso) {
    "BD" -> ZoneId.of("Asia/Dhaka")
    "IN" -> ZoneId.of("Asia/Kolkata")
    "FI" -> ZoneId.of("Europe/Helsinki")
    "NO" -> ZoneId.of("Europe/Oslo")
    "GB" -> ZoneId.of("Europe/London")
    else -> runCatching { ZoneId.systemDefault() }.getOrDefault(ZoneId.of("UTC"))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainDetailsScreen(
    route: RailRoute,
    eta: EtaResult?,
    onBack: () -> Unit,
    onShowOnMap: () -> Unit = {},
    chatRepo: ChatRepository? = null,
    onSignInRequired: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var alarmTarget by remember { mutableStateOf<com.etrain.tracking.data.model.StationStop?>(null) }
    var showChat by remember { mutableStateOf(false) }
    var showGps by remember { mutableStateOf(false) }
    val zone = zoneOf(route)
    Surface(modifier.fillMaxSize(), color = Bg) {
        Column(Modifier.fillMaxSize()) {

            // ---- top bar ----
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        route.trainName,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${route.countryIso} · ${route.operatorId}" +
                            (route.trainNumber?.let { " · #$it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = Muted
                    )
                }
                IconButton(onClick = onShowOnMap) {
                    Icon(Icons.Default.LocationOn, "Show on map", tint = Emerald)
                }
                if (chatRepo != null) {
                    IconButton(onClick = { showChat = true }) {
                        Text("💬", color = Color.White)
                    }
                }
                // Community GPS (build #23): share this train's live position.
                // Reports carry route.trainId ("BD:787" etc.) so the server
                // aggregator's COMMUNITY_LIVE dot merges with this route.
                IconButton(onClick = { showGps = true }) {
                    Text("📍", color = Color.White)
                }
            }

            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {

                // ---- summary card ----
                item {
                    Surface(color = Card, shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            Row {
                                MetricCell(
                                    Modifier.weight(1f), "Stops",
                                    route.stops.size.toString(), Color.White
                                )
                                MetricCell(
                                    Modifier.weight(1f), "Distance",
                                    String.format(Locale.US, "%.0f km", route.totalDistanceKm),
                                    Color.White
                                )
                                MetricCell(
                                    Modifier.weight(1f), "Basis",
                                    when (eta?.basis) {
                                        EtaBasis.OFFICIAL_GPS -> "GPS"
                                        EtaBasis.COMMUNITY_GPS -> "Community"
                                        EtaBasis.SCHEDULE_ONLY -> "Timetable"
                                        null -> "—"
                                    },
                                    when (eta?.basis) {
                                        EtaBasis.OFFICIAL_GPS -> Emerald
                                        EtaBasis.COMMUNITY_GPS -> Blue
                                        EtaBasis.SCHEDULE_ONLY -> Amber
                                        null -> Muted
                                    }
                                )
                            }
                            if (eta != null) {
                                Spacer(Modifier.height(14.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Progress", color = Muted,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.weight(1f))
                                    Text(
                                        String.format(Locale.US, "%.0f%%", eta.progressPercent),
                                        color = Emerald,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { (eta.progressPercent / 100.0).toFloat() },
                                    modifier = Modifier.fillMaxWidth().height(6.dp),
                                    color = Emerald,
                                    trackColor = Bg
                                )
                                if (eta.destination != null) {
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        "Predicted arrival ${clockOrDash(eta.destination.etaUtc, zone)}"
                                            + "  ±${eta.arrivalWindowSeconds / 60} min",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White
                                    )
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    "Live position unavailable — arrival shown from timetable only.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Amber
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "ROUTE",
                        style = MaterialTheme.typography.labelSmall,
                        color = Muted
                    )
                    Spacer(Modifier.height(8.dp))
                }

                // ---- stop timeline ----
                itemsIndexed(route.stops) { i, stop ->
                    val etaStop = eta?.upcoming?.firstOrNull { it.sequence == stop.sequence }
                    val isPassed = eta != null &&
                        eta.nextStation != null &&
                        stop.sequence < eta.nextStation.sequence

                    StopRow(
                        index = i,
                        isFirst = i == 0,
                        isLast = i == route.stops.size - 1,
                        isPassed = isPassed,
                        name = stop.name,
                        code = stop.stationCode,
                        arrival = etaStop?.etaUtc ?: stop.scheduledArrivalUtc,
                        departure = stop.scheduledDepartureUtc,
                        delaySeconds = etaStop?.delaySeconds,
                        distanceKm = etaStop?.distanceRemainingKm,
                        zone = zone,
                        onAlarmClick = { alarmTarget = stop }
                    )
                }

                // ---- facilities (honest) ----
                item {
                    Spacer(Modifier.height(16.dp))
                    Surface(color = Card, shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Facilities", color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Not verified for this train. Facility information is only " +
                                    "shown once confirmed against the operator's data.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Muted
                            )
                        }
                    }
                }

                // ---- honesty footer ----
                item {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Times marked with \u00b1 are predictions, not official railway " +
                            "announcements. Station names are shown exactly as provided by the source.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Muted
                    )
                }
            }
        }
    }

    alarmTarget?.let { stop ->
        ModalBottomSheet(
            onDismissRequest = { alarmTarget = null },
            containerColor = Color(0xFF141B2B)
        ) {
            StationAlarmSheet(
                trainId = route.trainId,
                trainName = route.trainName,
                stationCode = stop.stationCode,
                stationName = stop.name,
                stationLat = stop.lat,
                stationLon = stop.lon,
                scheduledArrivalUtc = stop.scheduledArrivalUtc,
                onDismiss = { alarmTarget = null }
            )
        }
    }

    if (showChat && chatRepo != null) {
        ModalBottomSheet(
            onDismissRequest = { showChat = false },
            containerColor = Color(0xFF141B2B),
            dragHandle = null
        ) {
            ChatSheet(
                trainId = route.trainId,
                trainName = route.trainName,
                chatRepo = chatRepo,
                onSignInRequired = {
                    showChat = false
                    onSignInRequired()
                },
                onDismiss = { showChat = false }
            )
        }
    }

    if (showGps) {
        ModalBottomSheet(
            onDismissRequest = { showGps = false },
            containerColor = Color(0xFF141B2B)
        ) {
            GpsSharingSheet(trainId = route.trainId)
        }
    }
}

@Composable
private fun MetricCell(modifier: Modifier, label: String, value: String, accent: Color) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Muted)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.titleMedium,
            color = accent, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StopRow(
    index: Int,
    isFirst: Boolean,
    isLast: Boolean,
    isPassed: Boolean,
    name: String,
    code: String,
    arrival: Long?,
    departure: Long?,
    delaySeconds: Int?,
    distanceKm: Double?,
    zone: ZoneId,
    onAlarmClick: (() -> Unit)? = null
) {
    val accent = when {
        isPassed -> Muted
        isFirst || isLast -> Emerald
        else -> Color.White
    }
    val dotColor = when {
        isPassed -> Line
        isFirst || isLast -> Emerald
        else -> Blue
    }

    Row(Modifier.fillMaxWidth()) {
        // Rail line + dot
        Column(Modifier.width(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .width(2.dp)
                    .height(if (isFirst) 22.dp else 14.dp)
                    .background(if (isFirst) Color.Transparent else Line)
            )
            Box(
                Modifier
                    .size(10.dp)
                    .background(dotColor, RoundedCornerShape(50))
            )
            Box(
                Modifier
                    .width(2.dp)
                    .height(if (isLast) 22.dp else 30.dp)
                    .background(if (isLast) Color.Transparent else Line)
            )
        }

        Spacer(Modifier.width(8.dp))

        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = accent,
                    fontWeight = if (isFirst || isLast) FontWeight.SemiBold
                                else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    clockOrDash(arrival, zone),
                    style = MaterialTheme.typography.bodyLarge,
                    color = accent,
                    fontWeight = FontWeight.SemiBold
                )
                if (!isFirst && !isPassed && onAlarmClick != null) {
                    IconButton(
                        onClick = onAlarmClick,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            androidx.compose.material.icons.Icons.Default.NotificationsActive,
                            contentDescription = "Set alarm",
                            tint = Emerald
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    code,
                    style = MaterialTheme.typography.labelSmall,
                    color = Muted
                )
                if (departure != null && departure != arrival) {
                    Text(
                        "  ·  dep ${clockOrDash(departure, zone)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Muted
                    )
                }
                Spacer(Modifier.weight(1f))
                if (distanceKm != null) {
                    Text(
                        String.format(Locale.US, "%.1f km", distanceKm),
                        style = MaterialTheme.typography.labelSmall,
                        color = Muted
                    )
                } else if (delaySeconds != null && delaySeconds > 60) {
                    Text(
                        "+${delaySeconds / 60} min",
                        style = MaterialTheme.typography.labelSmall,
                        color = Orange
                    )
                }
            }
        }
    }
}
