package com.etrain.tracking.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.etrain.tracking.R
import com.etrain.tracking.data.routes.RouteLoader
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Bg = Color(0xFF0A1020)
private val Card = Color(0xFF141B2B)
private val Muted = Color(0xFF94A3B8)
private val Emerald = Color(0xFF34D399)
private val Orange = Color(0xFFF97316)
private val Blue = Color(0xFF60A5FA)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteManagerScreen(
    routeLoader: RouteLoader,
    onBack: () -> Unit,
    onOpenTrain: (String) -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var routes by remember { mutableStateOf<List<RouteLoader.LocalRouteMeta>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var pendingDelete by remember { mutableStateOf<RouteLoader.LocalRouteMeta?>(null) }

    suspend fun reload() {
        routes = runCatching { routeLoader.listLocalsWithMeta() }.getOrDefault(emptyList())
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.settings_known_routes), color = Color.White)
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
                actions = {
                    TextButton(onClick = onImport) {
                        Text(stringResource(R.string.import_route_title), color = Emerald)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg)
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                loading -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = Emerald
                )
                routes.isEmpty() -> Text(
                    stringResource(R.string.route_manager_empty),
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp)
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    items(routes, key = { it.trainId }) { meta ->
                        RouteRow(
                            meta = meta,
                            onClick = { onOpenTrain(meta.trainId) },
                            onDelete = { pendingDelete = meta }
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { meta ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = Card,
            title = {
                Text(stringResource(R.string.route_manager_delete_title), color = Color.White)
            },
            text = {
                Text(
                    stringResource(R.string.route_manager_delete_body, meta.trainName),
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = meta
                    pendingDelete = null
                    scope.launch {
                        runCatching { routeLoader.deleteLocal(target.trainId) }
                        reload()
                    }
                }) { Text(stringResource(R.string.alarm_manager_delete), color = Orange) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel), color = Muted)
                }
            }
        )
    }
}

@Composable
private fun RouteRow(
    meta: RouteLoader.LocalRouteMeta,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val stamp = remember(meta.fetchedAtUtc) {
        runCatching {
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(Instant.ofEpochMilli(meta.fetchedAtUtc).atZone(ZoneId.systemDefault()))
        }.getOrNull() ?: "—"
    }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        color = Card,
        shape = RoundedCornerShape(14.dp),
        onClick = onClick
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    meta.trainName,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${meta.countryIso} · ${meta.operatorId}" +
                        (meta.trainNumber?.let { " · #$it" } ?: ""),
                    color = Blue,
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    String.format(
                        Locale.US, "%d stops · %.0f km · %s",
                        meta.stopCount, meta.totalDistanceKm, stamp
                    ),
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.alarm_manager_delete),
                    tint = Orange
                )
            }
        }
    }
}
