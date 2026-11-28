package com.etrain.tracking.data.search

data class TrainSearchResult(
    val trainId: String,
    val trainName: String,
    val trainNumber: String?,
    val countryIso: String,
    val operatorId: String,
    val originName: String,
    val destinationName: String,
    val stopCount: Int,
    val totalDistanceKm: Double,
    val score: Int
)

data class StationSearchResult(
    val stationCode: String,
    val name: String,
    val countryIso: String,
    val lat: Double,
    val lon: Double,
    val trainIds: List<String>
)
