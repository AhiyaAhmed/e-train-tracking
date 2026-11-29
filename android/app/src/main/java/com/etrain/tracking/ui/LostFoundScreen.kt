package com.etrain.tracking.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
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
import com.etrain.tracking.data.chat.ChatRepository
import com.etrain.tracking.data.country.Country
import com.etrain.tracking.data.lostfound.LostFoundItem
import com.etrain.tracking.data.lostfound.LostFoundRepository
import com.etrain.tracking.data.lostfound.LostFoundStatus
import com.etrain.tracking.data.lostfound.LostFoundType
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

/** Shared by the list and the detail screen (same package). */
@Composable
internal fun lostFoundRelativeTime(createdAtMs: Long): String {
    if (createdAtMs <= 0) return "—"
    val diffMin = (System.currentTimeMillis() - createdAtMs) / 60_000L
    return when {
        diffMin < 1 -> stringResource(R.string.lostfound_time_min_ago, 1)
        diffMin < 60 -> stringResource(R.string.lostfound_time_min_ago, diffMin.toInt())
        diffMin < 60 * 24 -> stringResource(
            R.string.lostfound_time_hour_ago, (diffMin / 60).toInt()
        )
        diffMin < 60 * 24 * 7 -> stringResource(
            R.string.lostfound_time_day_ago, (diffMin / (60 * 24)).toInt()
        )
        else -> runCatching {
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(Instant.ofEpochMilli(createdAtMs).atZone(ZoneId.systemDefault()))
        }.getOrNull() ?: "—"
    }
}

@Composable
internal fun LostFoundTypeChip(type: LostFoundType) {
    val (label, color) = if (type == LostFoundType.LOST) {
        stringResource(R.string.lostfound_type_lost) to Orange
    } else {
        stringResource(R.string.lostfound_type_found) to Emerald
    }
    Surface(color = color.copy(alpha = 0.16f), shape = RoundedCornerShape(8.dp)) {
        Text(
            label,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
internal fun LostFoundStatusChip(status: LostFoundStatus) {
    val (label, color) = when (status) {
        LostFoundStatus.OPEN -> stringResource(R.string.lostfound_status_open) to Emerald
        LostFoundStatus.CLAIMED -> stringResource(R.string.lostfound_status_claimed) to Blue
        LostFoundStatus.RESOLVED -> stringResource(R.string.lostfound_status_resolved) to Muted
    }
    Surface(color = color.copy(alpha = 0.16f), shape = RoundedCornerShape(8.dp)) {
        Text(
            label,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LostFoundScreen(
    repo: LostFoundRepository,
    countries: List<Country>,
    chatRepo: ChatRepository,
    onBack: () -> Unit,
    onSignInRequired: () -> Unit,
    modifier: Modifier = Modifier
) {
    var items by remember { mutableStateOf<List<LostFoundItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var typeFilter by remember { mutableStateOf<LostFoundType?>(null) }
    var countryQuery by remember { mutableStateOf("") }
    var showForm by remember { mutableStateOf(false) }
    var selectedItem by remember { mutableStateOf<LostFoundItem?>(null) }

    LaunchedEffect(typeFilter) {
        repo.itemsFlow(type = typeFilter).collect {
            items = it
            loading = false
        }
    }

    val visible = remember(items, countryQuery) {
        if (countryQuery.isBlank()) items
        else {
            val q = countryQuery.trim().lowercase()
            items.filter {
                it.countryName.lowercase().contains(q) ||
                    it.countryIso.lowercase() == q
            }
        }
    }

    // Keep the open detail in sync with list updates (e.g. status changes).
    LaunchedEffect(items) {
        selectedItem?.let { current ->
            items.firstOrNull { it.id == current.id }?.let { selectedItem = it }
        }
    }

    when {
        showForm -> {
            LostFoundFormScreen(
                repo = repo,
                countries = countries,
                onBack = { showForm = false },
                onSaved = { showForm = false },
                onSignInRequired = onSignInRequired
            )
        }
        selectedItem != null -> {
            LostFoundDetailScreen(
                item = selectedItem!!,
                repo = repo,
                chatRepo = chatRepo,
                onBack = { selectedItem = null },
                onSignInRequired = onSignInRequired,
                onDeleted = { selectedItem = null }
            )
        }
        else -> {
            Scaffold(
                modifier = modifier.fillMaxSize(),
                containerColor = Bg,
                topBar = {
                    TopAppBar(
                        title = {
                            Text(stringResource(R.string.lostfound_title), color = Color.White)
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
                },
                floatingActionButton = {
                    ExtendedFloatingActionButton(
                        onClick = { showForm = true },
                        containerColor = Emerald,
                        contentColor = Color(0xFF04121A)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.lostfound_report_item))
                    }
                }
            ) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
                ) {
                    Spacer(Modifier.height(8.dp))

                    // ---- type filter ----
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = typeFilter == null,
                            onClick = { typeFilter = null },
                            label = { Text(stringResource(R.string.lostfound_all)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Emerald,
                                selectedLabelColor = Color(0xFF04121A)
                            )
                        )
                        FilterChip(
                            selected = typeFilter == LostFoundType.LOST,
                            onClick = { typeFilter = LostFoundType.LOST },
                            label = { Text(stringResource(R.string.lostfound_type_lost)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Orange,
                                selectedLabelColor = Color(0xFF04121A)
                            )
                        )
                        FilterChip(
                            selected = typeFilter == LostFoundType.FOUND,
                            onClick = { typeFilter = LostFoundType.FOUND },
                            label = { Text(stringResource(R.string.lostfound_type_found)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Emerald,
                                selectedLabelColor = Color(0xFF04121A)
                            )
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    // ---- country filter (text search by country name/code) ----
                    OutlinedTextField(
                        value = countryQuery,
                        onValueChange = { countryQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(stringResource(R.string.lostfound_country), color = Muted)
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null, tint = Muted)
                        },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Card,
                            unfocusedContainerColor = Card,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Emerald,
                            unfocusedBorderColor = Color(0xFF22304A),
                            cursorColor = Emerald
                        )
                    )

                    Spacer(Modifier.height(12.dp))

                    when {
                        loading -> Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = Emerald)
                        }
                        visible.isEmpty() -> Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                stringResource(R.string.lostfound_empty),
                                color = Muted,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(32.dp)
                            )
                        }
                        else -> LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 4.dp)
                        ) {
                            items(visible, key = { it.id }) { item ->
                                LostFoundRow(
                                    item = item,
                                    onClick = { selectedItem = item }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LostFoundRow(item: LostFoundItem, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        color = Card,
        shape = RoundedCornerShape(14.dp),
        onClick = onClick
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LostFoundTypeChip(item.type)
                Spacer(Modifier.width(8.dp))
                LostFoundStatusChip(item.status)
                Spacer(Modifier.weight(1f))
                Text(
                    lostFoundRelativeTime(item.createdAt.toDate().time),
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                item.title,
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                "${item.stationName} · ${item.countryName}",
                color = Blue,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
