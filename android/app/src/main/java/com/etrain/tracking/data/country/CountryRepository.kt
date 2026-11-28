package com.etrain.tracking.data.country

import com.etrain.tracking.data.db.CountryDao
import com.etrain.tracking.data.db.CountryEntity
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class CountryRepository(
    private val firestore: FirebaseFirestore?,
    private val dao: CountryDao,
    private val clock: () -> Long = System::currentTimeMillis
) {
    companion object {
        private const val COLLECTION = "countries"
        private const val REFRESH_INTERVAL_MS = 24L * 60 * 60 * 1000
    }

    /** Offline-first: cache first, network only when stale or forced. */
    suspend fun countries(forceRefresh: Boolean = false): List<Country> =
        withContext(Dispatchers.IO) {
            val cached = dao.readAll()
            val lastFetch = dao.lastFetchedAt() ?: 0L
            val stale = forceRefresh || clock() - lastFetch > REFRESH_INTERVAL_MS

            if (cached.isNotEmpty() && !stale) {
                return@withContext cached.map { it.toModel() }
            }

            val fresh = runCatching { fetchAll() }.getOrNull()
            if (fresh.isNullOrEmpty()) {
                // Network failed — serve whatever we have, stale is better than empty.
                return@withContext cached.map { it.toModel() }
            }

            val now = clock()
            dao.upsertAll(fresh.map { CountryEntity.from(it, now) })
            fresh
        }

    private suspend fun fetchAll(): List<Country> {
        val fs = firestore ?: return emptyList()
        val snap = fs.collection(COLLECTION)
            .whereEqualTo("active", true)
            .get().await()

        return snap.documents.mapNotNull { doc ->
            runCatching {
                val flag = doc.getString("flag") ?: ""
                val region = doc.getString("region") ?: return@mapNotNull null
                val coverage = doc.get("coverage") as? Map<*, *> ?: return@mapNotNull null
                val level = (coverage["level"] as? String)
                    ?.let { runCatching { CoverageLevel.valueOf(it) }.getOrNull() }
                    ?: CoverageLevel.NONE

                Country(
                    iso = doc.id,
                    nameEn = doc.getString("nameEn") ?: return@mapNotNull null,
                    nameLocal = doc.getString("nameLocal") ?: "",
                    region = region,
                    flag = flag,
                    languages = doc.get("languages") as? List<String> ?: emptyList(),
                    currency = doc.getString("currency") ?: "",
                    timezones = doc.get("timezones") as? List<String> ?: emptyList(),
                    aliases = doc.get("aliases") as? List<String> ?: emptyList(),
                    coverage = CountryCoverage(
                        level = level,
                        sourceIds = coverage["sourceIds"] as? List<String> ?: emptyList(),
                        notes = coverage["notes"] as? String ?: ""
                    )
                )
            }.getOrNull()
        }.sortedBy { it.nameEn }
    }
}
