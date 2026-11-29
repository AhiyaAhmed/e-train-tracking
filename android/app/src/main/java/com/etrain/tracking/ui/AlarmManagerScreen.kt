package com.etrain.tracking.ui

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.etrain.tracking.R
import com.etrain.tracking.data.alarm.StationAlarm
import com.etrain.tracking.data.alarm.StationAlarmRepository
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmManagerScreen(
    onBack: () -> Unit,
    onOpenTrain: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val repo = remember { StationAlarmRepository(ctx) }
    val scope = rememberCoroutineScope()
    var alarms by remember { mutableStateOf<List<StationAlarm>>(emptyList()) }

    LaunchedEffect(Unit) {
        alarms = runCatching { repo.listAll() }.getOrDefault(emptyList())
    }

    Scaffold(
        containerColor = Color(0xFF0A1020),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.alarm_manager_title),
                        color = Color.White
                    )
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
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF0A1020)
                )
            )
        }
    ) { padding ->
        Box(modifier.fillMaxSize().padding(padding)) {
            if (alarms.isEmpty()) {
                Text(
                    stringResource(R.string.alarm_manager_empty),
                    color = Color(0xFF94A3B8),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp)
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    items(alarms, key = { it.alarmId }) { alarm ->
                        AlarmRow(
                            alarm = alarm,
                            onClick = { onOpenTrain(alarm.trainId) },
                            onDelete = {
                                scope.launch {
                                    runCatching { repo.delete(alarm.alarmId) }
                                    alarms = runCatching { repo.listAll() }
                                        .getOrDefault(emptyList())
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlarmRow(
    alarm: StationAlarm,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        color = Color(0xFF141B2B),
        shape = RoundedCornerShape(14.dp),
        onClick = onClick
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    alarm.stationName,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${alarm.trainName} · ${alarm.stationCode}",
                    color = Color(0xFF94A3B8),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${(alarm.triggerRadiusMeters / 1000f).toInt()} km / " +
                        "${alarm.triggerMinutesBefore} min",
                    color = Color(0xFF60A5FA),
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (alarm.firedCount > 0) {
                        Text(
                            stringResource(R.string.alarm_manager_fired_count, alarm.firedCount),
                            color = Color(0xFFFBBF24),
                            style = MaterialTheme.typography.labelSmall
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    alarm.scheduledArrivalUtc?.let { arr ->
                        Text(
                            stringResource(
                                R.string.alarm_manager_due_at,
                                java.time.Instant.ofEpochMilli(arr)
                                    .atZone(java.time.ZoneId.systemDefault())
                                    .format(
                                        java.time.format.DateTimeFormatter.ofPattern("HH:mm")
                                    )
                            ),
                            color = Color(0xFF60A5FA),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.alarm_manager_delete),
                    tint = Color(0xFFF97316)
                )
            }
        }
    }
}
