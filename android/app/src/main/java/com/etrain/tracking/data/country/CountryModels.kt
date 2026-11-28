package com.etrain.tracking.data.country

enum class CoverageLevel { OFFICIAL_LIVE, PARTIAL_LIVE, SCHEDULE_ONLY, COMMUNITY_ONLY, NONE }

data class CountryCoverage(
    val level: CoverageLevel,
    val sourceIds: List<String>,
    val notes: String
)

data class Country(
    val iso: String,
    val nameEn: String,
    val nameLocal: String,
    val region: String,
    val flag: String,
    val languages: List<String>,
    val currency: String,
    val timezones: List<String>,
    val aliases: List<String>,
    val coverage: CountryCoverage
) {
    /** Coverage label for the picker. Never says "live" when it is not. */
    val coverageLabel: String
        get() = when (coverage.level) {
            CoverageLevel.OFFICIAL_LIVE -> "Live GPS"
            CoverageLevel.PARTIAL_LIVE -> "Partial live"
            CoverageLevel.SCHEDULE_ONLY -> "Timetable only"
            CoverageLevel.COMMUNITY_ONLY -> "Community only"
            CoverageLevel.NONE -> "No data"
        }

    fun matches(query: String): Boolean {
        if (query.isBlank()) return true
        val q = query.trim().lowercase()
        return nameEn.lowercase().contains(q) ||
            nameLocal.lowercase().contains(q) ||
            iso.lowercase() == q ||
            aliases.any { it.lowercase().contains(q) }
    }
}
