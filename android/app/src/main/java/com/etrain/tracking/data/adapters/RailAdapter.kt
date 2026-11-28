package com.etrain.tracking.data.adapters

import com.etrain.tracking.data.model.TrainPosition

/**
 * A pluggable railway data source. Adding a country = adding an adapter,
 * never touching the app core.
 */
interface RailAdapter {
    val sourceId: String          // unique, matches Firestore dataSources doc
    val countryIso: String
    val displayName: String
    val supportsGps: Boolean

    /** Throws on failure — callers wrap in retry/circuit-breaker. */
    suspend fun fetchPositions(): List<TrainPosition>
}

data class AdapterHealth(
    val sourceId: String,
    val ok: Boolean,
    val latencyMs: Long,
    val itemCount: Int,
    val lastSuccessUtc: Long?,
    val error: String? = null
)
