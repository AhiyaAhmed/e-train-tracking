package com.etrain.tracking.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.etrain.tracking.R
import com.etrain.tracking.data.alarm.AlarmWatchService
import com.etrain.tracking.data.alarm.StationAlarmInput
import com.etrain.tracking.data.alarm.StationAlarmRepository
import kotlinx.coroutines.launch

@Composable
fun StationAlarmSheet(
    trainId: String,
    trainName: String,
    stationCode: String,
    stationName: String,
    stationLat: Double,
    stationLon: Double,
    scheduledArrivalUtc: Long?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val repo = remember { StationAlarmRepository(ctx) }
    val scope = rememberCoroutineScope()

    var radiusKm by remember { mutableFloatStateOf(2.0f) }
    var minutesBefore by remember { mutableIntStateOf(10) }
    var repeatEvery by remember { mutableIntStateOf(0) }   // 0 = একবারই
    var saving by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            AlarmWatchService.start(ctx, trainId)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xFF141B2B),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("Station alarm",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Alert me before $stationName",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF94A3B8)
            )

            Spacer(Modifier.height(16.dp))
            Text("When within ${radiusKm.toInt()} km",
                style = MaterialTheme.typography.labelSmall, color = Color.White)
            Slider(
                value = radiusKm,
                onValueChange = { radiusKm = it },
                valueRange = 0.5f..5f,
                steps = 8,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFF34D399),
                    activeTrackColor = Color(0xFF34D399)
                )
            )

            Spacer(Modifier.height(8.dp))
            Text("Or $minutesBefore min before arrival",
                style = MaterialTheme.typography.labelSmall, color = Color.White)
            Slider(
                value = minutesBefore.toFloat(),
                onValueChange = { minutesBefore = it.toInt() },
                valueRange = 1f..30f,
                steps = 28,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFF34D399),
                    activeTrackColor = Color(0xFF34D399)
                )
            )

            Spacer(Modifier.height(8.dp))
            Text(
                if (repeatEvery == 0)
                    stringResource(R.string.alarm_repeat_once)
                else
                    stringResource(R.string.alarm_repeat_every, repeatEvery),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White
            )
            Slider(
                value = repeatEvery.toFloat(),
                onValueChange = { repeatEvery = (it / 5).toInt() * 5 },
                valueRange = 0f..30f,
                steps = 5,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFF34D399),
                    activeTrackColor = Color(0xFF34D399)
                )
            )

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Cancel", color = Color.White) }

                Button(
                    onClick = {
                        if (saving) return@Button
                        saving = true
                        scope.launch {
                            runCatching {
                                repo.create(
                                    StationAlarmInput(
                                        trainId = trainId,
                                        trainName = trainName,
                                        stationCode = stationCode,
                                        stationName = stationName,
                                        stationLat = stationLat,
                                        stationLon = stationLon,
                                        scheduledArrivalUtc = scheduledArrivalUtc,
                                        triggerRadiusMeters = radiusKm * 1000f,
                                        triggerMinutesBefore = minutesBefore,
                                        repeatEveryMinutes = repeatEvery.takeIf { it > 0 }
                                    )
                                )
                                val granted = ContextCompat.checkSelfPermission(
                                    ctx, Manifest.permission.ACCESS_FINE_LOCATION
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    AlarmWatchService.start(ctx, trainId)
                                } else {
                                    permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                                }
                                onDismiss()
                            }.onFailure {
                                saving = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF34D399),
                        contentColor = Color(0xFF04121A)
                    )
                ) { Text(if (saving) "Saving…" else "Set alarm") }
            }
        }
    }
}
