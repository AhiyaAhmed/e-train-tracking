package com.etrain.tracking.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.etrain.tracking.data.country.Country
import com.etrain.tracking.data.eta.EtaResult
import com.etrain.tracking.data.model.TrainPosition
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionBase
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionColor
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionHeight
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * OpenFreeMap "dark" style — free, no API key, real streets/roads/labels.
 * Matches the app's dark navy theme; the old MapLibre demo style was a bare
 * test basemap (that is why the map looked empty). Swap to your own
 * PMTiles/MapTiler in production if you ever want to.
 */
private const val BASE_STYLE = "https://tiles.openfreemap.org/styles/dark"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    trains: List<TrainPosition>,
    countries: List<Country> = emptyList(),
    selectedCountryIso: String? = null,
    onCountrySelect: (Country?) -> Unit = {},
    onSearchTap: () -> Unit = {},
    onAlarmsTap: () -> Unit = {},
    onSettingsTap: () -> Unit = {},
    loadEta: (suspend (String) -> EtaResult?)? = null,
    onTrainClick: (TrainPosition) -> Unit = {},
    panToStation: LatLng? = null,
    onPanComplete: () -> Unit = {}
) {
    var showPicker by remember { mutableStateOf(false) }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var is3d by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<TrainPosition?>(null) }
    var selectedEta by remember { mutableStateOf<EtaResult?>(null) }

    LaunchedEffect(selected?.trainId) {
        selectedEta = selected?.let { loadEta?.invoke(it.trainId) }
    }

    // Station pan: search → tap a station → camera flies to it
    LaunchedEffect(panToStation) {
        panToStation?.let { target ->
            mapRef?.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(target).zoom(11.0).tilt(55.0).build()
                ), 800
            )
            onPanComplete()
        }
    }

    var query by remember { mutableStateOf("") }

    val visible = remember(trains, query) {
        if (query.isBlank()) trains
        else trains.filter {
            it.trainName.contains(query, true) || it.trainNumber?.contains(query) == true
        }
    }

    // Train markers + 3D buildings (added 2026-11-29 — build #14).
    // Trains used to be plain green dots on the bare demo basemap; now they
    // are train icons (rotated by bearing when the feed provides one) on the
    // OpenFreeMap dark style, and buildings extrude in 3D when tilted.
    // getStyle queues the callback until the style is loaded.
    LaunchedEffect(visible, mapRef) {
        val map = mapRef ?: return@LaunchedEffect
        map.getStyle { style ->
            val features = visible
                .filter { it.lat != null && it.lon != null }
                .map {
                    val f = Feature.fromGeometry(Point.fromLngLat(it.lon!!, it.lat!!))
                    it.bearing?.let { b -> f.addNumberProperty("bearing", b) }
                    f
                }
            val fc = FeatureCollection.fromFeatures(features)
            val existing = style.getSourceAs<GeoJsonSource>("trains-src")
            if (existing != null) {
                existing.setGeoJson(fc)
            } else {
                val source = GeoJsonSource("trains-src")
                source.setGeoJson(fc)
                style.addSource(source)
                try {
                    style.addImage("train-icon", makeTrainIcon())
                } catch (_: Exception) {
                    // Image already registered (style reloaded) — reuse it.
                }
                style.addLayer(
                    SymbolLayer("trains-layer", "trains-src").withProperties(
                        iconImage("train-icon"),
                        iconSize(
                            Expression.interpolate(
                                Expression.exponential(1.5f),
                                Expression.zoom(),
                                Expression.stop(5, 0.35f),
                                Expression.stop(10, 0.7f),
                                Expression.stop(14, 1.0f)
                            )
                        ),
                        iconRotate(
                            Expression.coalesce(
                                Expression.get("bearing"),
                                Expression.literal(0)
                            )
                        ),
                        iconAllowOverlap(true),
                        iconIgnorePlacement(true)
                    )
                )
            }
            // 3D buildings: extrude the style's building footprints so the
            // tilt/3D button shows real depth. Inserted below the first
            // symbol layer so street labels stay on top.
            if (style.getLayer("3d-buildings") == null) {
                val buildings = FillExtrusionLayer("3d-buildings", "openmaptiles")
                    .withSourceLayer("building")
                    .withProperties(
                        fillExtrusionColor("#3B4A63"),
                        fillExtrusionHeight(
                            Expression.coalesce(
                                Expression.get("render_height"),
                                Expression.get("height"),
                                Expression.literal(12)
                            )
                        ),
                        fillExtrusionBase(
                            Expression.coalesce(
                                Expression.get("render_min_height"),
                                Expression.get("min_height"),
                                Expression.literal(0)
                            )
                        ),
                        fillExtrusionOpacity(0.9f)
                    )
                try {
                    style.addLayerBelow(buildings, "water_name")
                } catch (_: Exception) {
                    style.addLayer(buildings)
                }
            }
        }
    }


    Box(Modifier.fillMaxSize()) {
        MaplibreView(
            modifier = Modifier.fillMaxSize(),
            onMapReady = { map ->
                mapRef = map
                map.setStyle(Style.Builder().fromUri(BASE_STYLE))
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(60.17, 24.94))
                    .zoom(6.0).tilt(55.0).build()
                map.addOnMapClickListener { point ->
                    val nearest = visible
                        .filter { it.lat != null && it.lon != null }
                        .minByOrNull {
                            val dLat = (it.lat!! - point.latitude)
                            val dLon = (it.lon!! - point.longitude)
                            dLat * dLat + dLon * dLon
                        }
                    nearest?.let { selected = it; onTrainClick(it) }
                    true
                }
            }
        )

        // Search bar + country button
        Row(
            modifier = Modifier.align(Alignment.TopCenter)
                .padding(top = 48.dp, start = 16.dp, end = 16.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                color = Color(0xF01B2436),
                shape = RoundedCornerShape(16.dp)
            ) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search train, number…") },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = Color(0xFF34D399)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Box(
                modifier = Modifier
                    .background(Color(0xF01B2436), RoundedCornerShape(16.dp))
                    .clickable { showPicker = true }
                    .padding(horizontal = 14.dp, vertical = 18.dp)
            ) {
                Text(
                    selectedCountryIso ?: "ALL",
                    color = Color(0xFF34D399),
                    style = MaterialTheme.typography.labelLarge
                )
            }
            Box(
                modifier = Modifier
                    .background(Color(0xF01B2436), RoundedCornerShape(16.dp))
                    .clickable { onSearchTap() }
                    .padding(horizontal = 14.dp, vertical = 18.dp)
            ) {
                Text("🔍", color = Color.White)
            }
            Box(
                modifier = Modifier
                    .background(Color(0xF01B2436), RoundedCornerShape(16.dp))
                    .clickable { onAlarmsTap() }
                    .padding(horizontal = 14.dp, vertical = 18.dp)
            ) {
                Text("🔔", color = Color.White)
            }
            Box(
                modifier = Modifier
                    .background(Color(0xF01B2436), RoundedCornerShape(16.dp))
                    .clickable { onSettingsTap() }
                    .padding(horizontal = 14.dp, vertical = 18.dp)
            ) {
                Text("⚙", color = Color.White)
            }
        }

        // 2D / 3D toggle
        FloatingActionButton(
            onClick = {
                is3d = !is3d
                mapRef?.animateCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder()
                            .tilt(if (is3d) 55.0 else 0.0).build()
                    ), 600
                )
            },
            modifier = Modifier.align(Alignment.CenterEnd).padding(16.dp),
            containerColor = Color(0xFF1B2436)
        ) { Text(if (is3d) "3D" else "2D", color = Color(0xFF34D399)) }

        // Train detail sheet
        selected?.let { train ->
            TrainSheet(
                train = train,
                eta = selectedEta,
                onDismiss = {
                    selected = null
                    selectedEta = null
                },
                onOpenDetails = { /* Phase 3: navigate to TrainDetails */ },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // Country picker sheet
        if (showPicker) {
            ModalBottomSheet(
                onDismissRequest = { showPicker = false },
                containerColor = Color(0xFF141B2B),
                dragHandle = null
            ) {
                CountryPickerSheet(
                    countries = countries,
                    selectedIso = selectedCountryIso,
                    onSelect = { c ->
                        onCountrySelect(c)
                        showPicker = false
                    },
                    onDismiss = { showPicker = false }
                )
            }
        }
    }
}

/** Train marker: dark badge with a green ring and a train glyph. */
private fun makeTrainIcon(): Bitmap {
    val size = 112
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val bg = Paint().apply {
        isAntiAlias = true
        color = android.graphics.Color.parseColor("#1B2436")
        style = Paint.Style.FILL
    }
    canvas.drawCircle(size / 2f, size / 2f, size / 2f - 4f, bg)
    val ring = Paint().apply {
        isAntiAlias = true
        color = android.graphics.Color.parseColor("#34D399")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    canvas.drawCircle(size / 2f, size / 2f, size / 2f - 4f, ring)
    val glyph = Paint().apply {
        isAntiAlias = true
        textSize = 62f
        textAlign = Paint.Align.CENTER
        color = android.graphics.Color.WHITE
    }
    val fm = glyph.fontMetrics
    val y = size / 2f - (fm.ascent + fm.descent) / 2f
    canvas.drawText("\uD83D\uDE86", size / 2f, y, glyph)
    return bmp
}

@Composable
fun MaplibreView(modifier: Modifier = Modifier, onMapReady: (MapLibreMap) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapView = remember { MapView(context).apply { onCreate(null) } }

    DisposableEffect(Unit) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
        update = { mv ->
            mv.getMapAsync(onMapReady)
        }
    )
}
