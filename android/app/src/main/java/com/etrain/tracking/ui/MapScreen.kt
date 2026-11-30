package com.etrain.tracking.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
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

    val visible = remember(trains, query, selectedCountryIso) {
        val base = if (selectedCountryIso == null) trains
                   else trains.filter { it.countryIso == selectedCountryIso }
        if (query.isBlank()) base
        else base.filter {
            it.trainName.contains(query, true) ||
                it.trainNumber?.contains(query) == true
        }
    }

    // Train markers (TrainMarkerManager: circle layers, colour by level,
    // grey idle dots) + 3D buildings. getStyle queues the callback until
    // the style is loaded.
    LaunchedEffect(visible, mapRef) {
        val map = mapRef ?: return@LaunchedEffect
        map.getStyle { style ->
            TrainMarkerManager.ensureLayers(style)
            TrainMarkerManager.update(style, visible)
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
                map.setStyle(Style.Builder().fromUri(BASE_STYLE)) { style ->
                    TrainMarkerManager.ensureLayers(style)
                    TrainMarkerManager.update(style, trains)
                }
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(60.17, 24.94))
                    .zoom(6.0).tilt(55.0).build()
                map.addOnMapClickListener { point ->
                    val nearest = TrainMarkerManager.nearestTo(
                        trains, point.latitude, point.longitude
                    )
                    nearest?.let { selected = it; onTrainClick(it) }
                    nearest != null
                }
            }
        )

        // Search bar + country button (build #24 fix: the search field used to
        // collapse to a sliver on a 360dp phone — the four padding-sized
        // buttons ate ~240dp, leaving ~90dp, and the placeholder wrapped
        // into a ~200dp-tall pill. Now: fixed 48dp buttons, the 🔍 lives
        // INSIDE the field as a trailing icon (tap it for full search), and
        // the field has a 160dp floor. 360dp math: 360 − 32 side padding −
        // 3×48 buttons − 3×8 spacing = 160dp for the search field.)
        Row(
            modifier = Modifier.align(Alignment.TopCenter)
                .padding(top = 48.dp, start = 16.dp, end = 16.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.weight(1f).defaultMinSize(minWidth = 160.dp),
                color = Color(0xF01B2436),
                shape = RoundedCornerShape(16.dp)
            ) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = {
                        Text(
                            "Search train, number…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingIcon = {
                        IconButton(onClick = onSearchTap) {
                            Text("🔍", color = Color.White)
                        }
                    },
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
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xF01B2436))
                    .clickable { showPicker = true }
            ) {
                Text(
                    selectedCountryIso ?: "ALL",
                    color = Color(0xFF34D399),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xF01B2436))
                    .clickable { onAlarmsTap() }
            ) {
                Text("🔔", color = Color.White)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xF01B2436))
                    .clickable { onSettingsTap() }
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
