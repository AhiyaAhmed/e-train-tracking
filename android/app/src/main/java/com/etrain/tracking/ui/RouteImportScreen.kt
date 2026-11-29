package com.etrain.tracking.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.etrain.tracking.R
import com.etrain.tracking.data.model.RailRoute
import com.etrain.tracking.data.routes.ImportResult
import com.etrain.tracking.data.routes.LocalRouteImporter
import com.etrain.tracking.data.routes.RouteLoader
import kotlinx.coroutines.launch
import java.util.Locale

private val Bg = Color(0xFF0A1020)
private val Card = Color(0xFF141B2B)
private val Line = Color(0xFF22304A)
private val Muted = Color(0xFF94A3B8)
private val Emerald = Color(0xFF34D399)
private val Amber = Color(0xFFFBBF24)
private val Orange = Color(0xFFF97316)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteImportScreen(
    routeLoader: RouteLoader,
    onBack: () -> Unit,
    onSaved: (RailRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<ImportResult?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun validate() {
        result = LocalRouteImporter.fromJsonText(text, routeLoader)
    }

    fun save(route: RailRoute) {
        if (saving) return
        saving = true
        scope.launch {
            runCatching { routeLoader.persistLocally(route) }
            saving = false
            onSaved(route)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.import_route_title), color = Color.White)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.action_back),
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg)
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                stringResource(R.string.import_route_hint),
                color = Muted,
                style = MaterialTheme.typography.bodySmall
            )

            Spacer(Modifier.height(10.dp))
            TextButton(onClick = { text = LocalRouteImporter.SAMPLE_JSON; result = null }) {
                Text(stringResource(R.string.import_route_sample), color = Color(0xFF60A5FA))
            }

            OutlinedTextField(
                value = text,
                onValueChange = { text = it; result = null },
                modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 340.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    color = Color.White
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Card,
                    unfocusedContainerColor = Card,
                    focusedBorderColor = Emerald,
                    unfocusedBorderColor = Line,
                    cursorColor = Emerald
                )
            )

            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { validate() },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Line)
                ) { Text("Validate", color = Color.White) }

                Button(
                    onClick = {
                        val r = result
                        if (r is ImportResult.Success) save(r.route)
                        else validate()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    enabled = !saving,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Emerald,
                        contentColor = Color(0xFF04121A)
                    )
                ) {
                    Text(
                        if (saving) "Saving…" else stringResource(R.string.import_route_action)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            when (val r = result) {
                null -> Unit

                is ImportResult.Failure -> {
                    Surface(color = Card, shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                "Cannot import",
                                color = Orange,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                r.message,
                                color = Muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                is ImportResult.Success -> {
                    val route = r.route
                    Surface(color = Card, shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                route.trainName,
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "${route.countryIso} · ${route.operatorId}" +
                                    (route.trainNumber?.let { " · #$it" } ?: ""),
                                color = Muted,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "${route.stops.first().name} → ${route.stops.last().name}",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                String.format(
                                    Locale.US,
                                    "%d stops · %.0f km",
                                    route.stops.size,
                                    route.totalDistanceKm
                                ),
                                color = Muted,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                stringResource(
                                    if (r.running) R.string.import_route_running
                                    else R.string.import_route_not_running
                                ),
                                color = if (r.running) Emerald else Amber,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}
