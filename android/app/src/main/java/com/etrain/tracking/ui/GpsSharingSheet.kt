package com.etrain.tracking.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.etrain.tracking.data.location.GpsForegroundService

@Composable
fun GpsSharingSheet(
    trainId: String,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    var isSharing by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            ContextCompat.startForegroundService(
                ctx,
                Intent(ctx, GpsForegroundService::class.java)
                    .putExtra(GpsForegroundService.EXTRA_TRAIN_ID, trainId)
            )
            isSharing = true
        } else {
            isSharing = false
        }
    }

    Column(modifier.padding(20.dp)) {
        Text(
            "Community GPS",
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Share your live position with other passengers on this train. " +
                "Your exact coordinates are never shown unless you opt in.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8)
        )
        Spacer(Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = isSharing,
                onCheckedChange = { want ->
                    if (!want) {
                        ctx.stopService(Intent(ctx, GpsForegroundService::class.java))
                        isSharing = false
                        return@Switch
                    }
                    val granted = ContextCompat.checkSelfPermission(
                        ctx, Manifest.permission.ACCESS_FINE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        ContextCompat.startForegroundService(
                            ctx,
                            Intent(ctx, GpsForegroundService::class.java)
                                .putExtra(GpsForegroundService.EXTRA_TRAIN_ID, trainId)
                        )
                        isSharing = true
                    } else {
                        launcher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF34D399),
                    checkedTrackColor = Color(0xFF1E293B),
                    uncheckedThumbColor = Color(0xFF94A3B8),
                    uncheckedTrackColor = Color(0xFF1E293B)
                )
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (isSharing) "Sharing location" else "Not sharing",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White
            )
        }

        if (isSharing) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Foreground service active. Tap the notification to return.",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF60A5FA)
            )
        }
    }
}
