package com.etrain.tracking.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.etrain.tracking.data.location.GpsDatabase

private val Grey = Color(0xFF94A3B8)
private val Green = Color(0xFF34D399)
private val Amber = Color(0xFFFBBF24)

@Composable
fun GpsSyncStatusRow(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf(0) }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(refreshTick) {
        pending = runCatching {
            GpsDatabase.get(ctx).gpsDao().pendingCount()
        }.getOrDefault(0)
    }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(8.dp)
                .clip(CircleShape)
                .background(if (pending > 0) Amber else Grey)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (pending > 0) "$pending pending report(s)" else "All synced",
            style = MaterialTheme.typography.labelSmall,
            color = if (pending > 0) Amber else Grey
        )
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { refreshTick++ }) {
            Text("Retry now", color = Green)
        }
    }
}
