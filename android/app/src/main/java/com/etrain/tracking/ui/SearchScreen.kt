package com.etrain.tracking.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.etrain.tracking.data.search.StationSearchResult
import com.etrain.tracking.data.search.TrainSearchRepository
import com.etrain.tracking.data.search.TrainSearchResult
import kotlinx.coroutines.delay

private val Bg = Color(0xFF0A1020)
private val Card = Color(0xFF141B2B)
private val Line = Color(0xFF22304A)
private val Muted = Color(0xFF94A3B8)
private val Emerald = Color(0xFF34D399)
private val Blue = Color(0xFF60A5FA)

@Composable
fun SearchScreen(
    searchRepo: TrainSearchRepository,
    countryIso: String?,
    onClose: () -> Unit,
    onTrainSelected: (TrainSearchResult) -> Unit,
    onStationSelected: (lat: Double, lon: Double, name: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var tab by remember { mutableIntStateOf(0) }   // 0 = trains, 1 = stations
    var trains by remember { mutableStateOf<List<TrainSearchResult>>(emptyList()) }
    var stations by remember { mutableStateOf<List<StationSearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    LaunchedEffect(query, tab, countryIso) {
        if (query.isBlank()) {
            trains = emptyList(); stations = emptyList(); searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(220) // debounce
        runCatching {
            if (tab == 0) {
                trains = searchRepo.searchTrains(query, countryIso, 50)
                stations = emptyList()
            } else {
                stations = searchRepo.searchStations(query, countryIso, 50)
                trains = emptyList()
            }
        }
        searching = false
    }

    Surface(modifier.fillMaxSize(), color = Bg) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close", tint = Color.White)
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Train name, number, station…", color = Muted) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Emerald,
                        unfocusedBorderColor = Line,
                        cursorColor = Emerald
                    )
                )
            }

            TabRow(
                selectedTabIndex = tab,
                containerColor = Bg,
                contentColor = Color.White
            ) {
                Tab(selected = tab == 0, onClick = { tab = 0 }) {
                    Text("Trains (${if (tab == 0) trains.size else 0})",
                        modifier = Modifier.padding(14.dp),
                        color = if (tab == 0) Emerald else Muted)
                }
                Tab(selected = tab == 1, onClick = { tab = 1 }) {
                    Text("Stations (${if (tab == 1) stations.size else 0})",
                        modifier = Modifier.padding(14.dp),
                        color = if (tab == 1) Emerald else Muted)
                }
            }

            if (searching) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = Emerald,
                    trackColor = Bg
                )
            }

            val emptyQuery = query.isBlank()
            if (emptyQuery) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "Search across every route cached on this device.\n" +
                            "Open a country on the map to cache its routes.",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                    if (tab == 0) {
                        items(trains, key = { it.trainId }) { r ->
                            TrainResultRow(r) { onTrainSelected(r) }
                        }
                        if (!searching && trains.isEmpty()) {
                            item { EmptyResult("No trains matched.") }
                        }
                    } else {
                        items(stations, key = { "${it.countryIso}:${it.stationCode}" }) { s ->
                            StationResultRow(s) { onStationSelected(s.lat, s.lon, s.name) }
                        }
                        if (!searching && stations.isEmpty()) {
                            item { EmptyResult("No stations matched.") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrainResultRow(r: TrainSearchResult, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .clickable(onClick = onClick),
        color = Card,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    r.trainName,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                r.trainNumber?.let {
                    Text("#$it", color = Emerald,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "${r.originName} → ${r.destinationName}",
                color = Color.White,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(4.dp))
            Row {
                Text(r.countryIso, color = Blue,
                    style = MaterialTheme.typography.labelSmall)
                Text("  ·  ${r.stopCount} stops  ·  " +
                        String.format(java.util.Locale.US, "%.0f km", r.totalDistanceKm),
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun StationResultRow(s: StationSearchResult, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .clickable(onClick = onClick),
        color = Card,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(s.name, color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "${s.stationCode}  ·  ${s.countryIso}  ·  ${s.trainIds.size} train(s)",
                color = Muted,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun EmptyResult(message: String) {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(message, color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}
