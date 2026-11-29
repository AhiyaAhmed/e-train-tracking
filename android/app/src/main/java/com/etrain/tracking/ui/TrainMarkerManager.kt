package com.etrain.tracking.ui

import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * Renders train markers as two native MapLibre circle layers driven by one
 * GeoJSON source. Uses no extra dependency and no annotation plugin.
 * Marks off-service trains with a smaller, faded, grey dot.
 */
object TrainMarkerManager {

    private const val SOURCE = "etrain-trains-src"
    private const val LAYER_RUNNING = "etrain-trains-running"
    private const val LAYER_IDLE = "etrain-trains-idle"

    fun ensureLayers(style: Style) {
        if (style.getSource(SOURCE) != null) return

        style.addSource(GeoJsonSource(SOURCE, FeatureCollection.fromFeatures(emptyArray())))

        // Running trains — colour follows tracking level
        style.addLayer(
            CircleLayer(LAYER_RUNNING, SOURCE).withProperties(
                circleRadius(8f),
                circleColor(Expression.toColor(Expression.get("color"))),
                circleOpacity(1f),
                circleStrokeWidth(2f),
                circleStrokeColor("#0A1020")
            ).withFilter(Expression.eq(Expression.get("idle"), Expression.literal(false)))
        )

        // Idle trains — dim grey, smaller
        style.addLayer(
            CircleLayer(LAYER_IDLE, SOURCE).withProperties(
                circleRadius(5.5f),
                circleColor("#64748B"),
                circleOpacity(0.65f),
                circleStrokeWidth(1.5f),
                circleStrokeColor("#0A1020")
            ).withFilter(Expression.eq(Expression.get("idle"), Expression.literal(true)))
        )
    }

    fun update(style: Style, trains: List<TrainPosition>) {
        val source = style.getSourceAs<GeoJsonSource>(SOURCE) ?: return
        val features = trains
            .filter { it.lat != null && it.lon != null }
            .map { t ->
                Feature.fromGeometry(Point.fromLngLat(t.lon!!, t.lat!!)).apply {
                    addStringProperty("trainId", t.trainId)
                    addStringProperty("name", t.trainName)
                    addStringProperty("level", t.level.name)
                    addStringProperty("color", colorFor(t.level))
                    addBooleanProperty("idle", t.stationaryAtOrigin)
                    addNumberProperty("speed", t.speedKph ?: 0)
                }
            }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun colorFor(level: TrackingLevel): String = when (level) {
        TrackingLevel.OFFICIAL_LIVE -> "#34D399"
        TrackingLevel.COMMUNITY_LIVE -> "#60A5FA"
        TrackingLevel.SCHEDULE_ESTIMATED -> "#FBBF24"
        TrackingLevel.STALE_DATA -> "#F97316"
        TrackingLevel.NOT_AVAILABLE -> "#64748B"
    }

    /** Nearest train within roughly ~15 km — rejects far taps. */
    fun nearestTo(
        trains: List<TrainPosition>,
        lat: Double,
        lon: Double,
        thresholdDeg: Double = 0.15
    ): TrainPosition? = trains
        .filter { it.lat != null && it.lon != null }
        .minByOrNull { t ->
            val dLat = t.lat!! - lat
            val dLon = t.lon!! - lon
            dLat * dLat + dLon * dLon
        }
        ?.takeIf { t ->
            val dLat = t.lat!! - lat
            val dLon = t.lon!! - lon
            dLat * dLat + dLon * dLon <= thresholdDeg * thresholdDeg
        }
}
