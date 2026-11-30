package com.etrain.tracking.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.etrain.tracking.R

/**
 * Full-screen startup splash (build #24): the user's own artwork
 * (drawable-nodpi/etrain_splash_source.jpg — logo, "ই-ট্রেন ট্র্যাকিং",
 * globe + trains, feature icons).
 *
 * The "78%" bar and "Loading..." text are BAKED INTO the artwork — they are
 * static, NOT live progress. Nothing is drawn on top of the artwork: no
 * second progress bar, no extra text. Shown only while the app is actually
 * initializing; MainActivity hides it once the initial load finishes (and
 * at least ~800ms have passed so it never just flashes).
 */
@Composable
fun SplashScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A1020))
    ) {
        Image(
            painter = painterResource(R.drawable.etrain_splash_source),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}
