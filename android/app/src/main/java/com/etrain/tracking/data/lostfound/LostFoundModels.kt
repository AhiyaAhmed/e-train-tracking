package com.etrain.tracking.data.lostfound

import com.google.firebase.Timestamp

enum class LostFoundType { LOST, FOUND }

enum class LostFoundStatus { OPEN, CLAIMED, RESOLVED }

/**
 * One lost-or-found listing. Stored in Firestore collection `lostFound`.
 *
 * Mapping is manual (toMap/fromMap), the same convention ChatMessage uses —
 * no Firestore annotations anywhere in this codebase.
 *
 * photoUrl stays nullable: photos are NOT uploaded in this build (Firebase
 * Storage needs a paid Blaze plan; the project stays on free Spark), so it
 * is always null for now and reserved for a future drop.
 */
data class LostFoundItem(
    val id: String = "",
    val type: LostFoundType = LostFoundType.LOST,
    val countryIso: String = "",
    val countryName: String = "",
    val stationName: String = "",
    val title: String = "",
    val description: String = "",
    val photoUrl: String? = null,
    val status: LostFoundStatus = LostFoundStatus.OPEN,
    val uid: String = "",
    val authorName: String = "",
    val createdAt: Timestamp = Timestamp.now(),
    val updatedAt: Timestamp = Timestamp.now()
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "type" to type.name,
        "countryIso" to countryIso,
        "countryName" to countryName,
        "stationName" to stationName,
        "title" to title,
        "description" to description,
        "photoUrl" to photoUrl,
        "status" to status.name,
        "uid" to uid,
        "authorName" to authorName,
        "createdAt" to createdAt,
        "updatedAt" to updatedAt
    )

    companion object {
        fun fromMap(id: String, data: Map<String, Any?>?): LostFoundItem? {
            if (data == null) return null
            return runCatching {
                LostFoundItem(
                    id = id,
                    type = runCatching {
                        LostFoundType.valueOf(data["type"] as? String ?: "LOST")
                    }.getOrDefault(LostFoundType.LOST),
                    countryIso = data["countryIso"] as? String ?: "",
                    countryName = data["countryName"] as? String ?: "",
                    stationName = data["stationName"] as? String ?: "",
                    title = data["title"] as? String ?: "",
                    description = data["description"] as? String ?: "",
                    photoUrl = data["photoUrl"] as? String,
                    status = runCatching {
                        LostFoundStatus.valueOf(data["status"] as? String ?: "OPEN")
                    }.getOrDefault(LostFoundStatus.OPEN),
                    uid = data["uid"] as? String ?: "",
                    authorName = data["authorName"] as? String ?: "Passenger",
                    createdAt = (data["createdAt"] as? Timestamp) ?: Timestamp.now(),
                    updatedAt = (data["updatedAt"] as? Timestamp) ?: Timestamp.now()
                )
            }.getOrNull()
        }
    }
}

/** One abuse report on a listing. Stored under lostFound/{itemId}/reports. */
data class LostFoundReport(
    val reporterUid: String = "",
    val reason: String = "",
    val createdAt: Timestamp = Timestamp.now()
)
