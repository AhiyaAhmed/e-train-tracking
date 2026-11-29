package com.etrain.tracking.data.db

import android.content.Context
import androidx.room.*
import com.etrain.tracking.data.country.Country
import com.etrain.tracking.data.country.CountryCoverage
import com.etrain.tracking.data.country.CoverageLevel
import com.etrain.tracking.data.model.TrackingLevel
import com.etrain.tracking.data.model.TrainPosition
import com.etrain.tracking.data.repo.TrainCache
import kotlinx.coroutines.flow.Flow

/* ---------------- Entities ---------------- */

@Entity(
    tableName = "train_positions",
    indices = [
        Index(value = ["countryIso", "observedAtUtc"]),
        Index(value = ["level"]),
        Index(value = ["observedAtUtc"])
    ]
)
data class TrainPositionEntity(
    @PrimaryKey val trainId: String,
    val operatorId: String,
    val countryIso: String,
    val trainName: String,
    val trainNumber: String?,
    val lat: Double?,
    val lon: Double?,
    val speedKph: Int?,
    val bearing: Double?,
    val delaySeconds: Int?,
    val nextStationCode: String?,
    val level: String,            // enum stored as name
    val sourceId: String,
    val confidence: Double,
    val observedAtUtc: Long,
    val cachedAtUtc: Long
) {
    fun toModel(): TrainPosition = TrainPosition(
        trainId = trainId,
        operatorId = operatorId,
        countryIso = countryIso,
        trainName = trainName,
        trainNumber = trainNumber,
        lat = lat,
        lon = lon,
        speedKph = speedKph,
        bearing = bearing,
        delaySeconds = delaySeconds,
        nextStationCode = nextStationCode,
        level = runCatching { TrackingLevel.valueOf(level) }
            .getOrDefault(TrackingLevel.NOT_AVAILABLE),
        sourceId = sourceId,
        confidence = confidence,
        observedAtUtc = observedAtUtc
    )

    companion object {
        fun from(m: TrainPosition, now: Long = System.currentTimeMillis()) =
            TrainPositionEntity(
                trainId = m.trainId,
                operatorId = m.operatorId,
                countryIso = m.countryIso,
                trainName = m.trainName,
                trainNumber = m.trainNumber,
                lat = m.lat,
                lon = m.lon,
                speedKph = m.speedKph,
                bearing = m.bearing,
                delaySeconds = m.delaySeconds,
                nextStationCode = m.nextStationCode,
                level = m.level.name,
                sourceId = m.sourceId,
                confidence = m.confidence,
                observedAtUtc = m.observedAtUtc,
                cachedAtUtc = now
            )
    }
}

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val trainId: String,
    val uid: String,
    val trainName: String,
    val countryIso: String,
    val addedAtUtc: Long
)

@Entity(tableName = "routes")
data class RouteEntity(
    @PrimaryKey val trainId: String,
    val countryIso: String,
    val operatorId: String,
    val trainName: String,
    val trainNumber: String?,
    val payloadJson: String,
    val fetchedAtUtc: Long
)

@Entity(tableName = "countries")
data class CountryEntity(
    @PrimaryKey val iso: String,
    val nameEn: String,
    val nameLocal: String,
    val region: String,
    val flag: String,
    val languagesCsv: String,
    val currency: String,
    val timezonesCsv: String,
    val aliasesCsv: String,
    val coverageLevel: String,
    val coverageNotes: String,
    val fetchedAtUtc: Long
) {
    fun toModel() = Country(
        iso = iso,
        nameEn = nameEn,
        nameLocal = nameLocal,
        region = region,
        flag = flag,
        languages = languagesCsv.split(",").filter { it.isNotBlank() },
        currency = currency,
        timezones = timezonesCsv.split(",").filter { it.isNotBlank() },
        aliases = aliasesCsv.split(",").filter { it.isNotBlank() },
        coverage = CountryCoverage(
            level = runCatching { CoverageLevel.valueOf(coverageLevel) }
                .getOrDefault(CoverageLevel.NONE),
            sourceIds = emptyList(),   // sources are server-side only
            notes = coverageNotes
        )
    )

    companion object {
        fun from(c: Country, now: Long) = CountryEntity(
            iso = c.iso,
            nameEn = c.nameEn,
            nameLocal = c.nameLocal,
            region = c.region,
            flag = c.flag,
            languagesCsv = c.languages.joinToString(","),
            currency = c.currency,
            timezonesCsv = c.timezones.joinToString(","),
            aliasesCsv = c.aliases.joinToString(","),
            coverageLevel = c.coverage.level.name,
            coverageNotes = c.coverage.notes,
            fetchedAtUtc = now
        )
    }
}

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val query: String,
    val countryIso: String?,
    val searchedAtUtc: Long
)

/* ---------------- DAO ---------------- */

@Dao
interface TrainPositionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<TrainPositionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: TrainPositionEntity)

    @Query("SELECT * FROM train_positions ORDER BY observedAtUtc DESC LIMIT :limit")
    suspend fun readAll(limit: Int = 2000): List<TrainPositionEntity>

    @Query("SELECT * FROM train_positions ORDER BY observedAtUtc DESC LIMIT :limit")
    fun observeAll(limit: Int = 2000): Flow<List<TrainPositionEntity>>

    @Query("SELECT * FROM train_positions WHERE countryIso = :iso ORDER BY observedAtUtc DESC")
    suspend fun readByCountry(iso: String): List<TrainPositionEntity>

    @Query("SELECT * FROM train_positions WHERE trainId = :trainId LIMIT 1")
    suspend fun readById(trainId: String): TrainPositionEntity?

    @Query("DELETE FROM train_positions WHERE observedAtUtc < :cutoffUtc")
    suspend fun deleteOlderThan(cutoffUtc: Long): Int

    @Query("DELETE FROM train_positions")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM train_positions")
    suspend fun count(): Int
}

@Dao
interface FavoriteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(item: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE trainId = :trainId AND uid = :uid")
    suspend fun remove(trainId: String, uid: String)

    @Query("SELECT * FROM favorites WHERE uid = :uid ORDER BY addedAtUtc DESC")
    fun observe(uid: String): Flow<List<FavoriteEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE trainId = :trainId AND uid = :uid)")
    suspend fun isFavorite(trainId: String, uid: String): Boolean
}

@Dao
interface SearchHistoryDao {
    @Insert
    suspend fun insert(item: SearchHistoryEntity)

    @Query("SELECT * FROM search_history ORDER BY searchedAtUtc DESC LIMIT :limit")
    fun observeRecent(limit: Int = 20): Flow<List<SearchHistoryEntity>>

    @Query("DELETE FROM search_history WHERE id NOT IN " +
           "(SELECT id FROM search_history ORDER BY searchedAtUtc DESC LIMIT 50)")
    suspend fun trim()
}

@Dao
interface RouteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: RouteEntity)

    @Query("SELECT * FROM routes WHERE trainId = :trainId LIMIT 1")
    suspend fun readById(trainId: String): RouteEntity?

    @Query("SELECT * FROM routes WHERE countryIso = :iso")
    suspend fun readByCountry(iso: String): List<RouteEntity>

    @Query("SELECT * FROM routes ORDER BY fetchedAtUtc DESC LIMIT :limit")
    suspend fun readAll(limit: Int = 500): List<RouteEntity>

    @Query("DELETE FROM routes WHERE trainId = :trainId")
    suspend fun deleteById(trainId: String): Int

    @Query("SELECT * FROM routes ORDER BY fetchedAtUtc DESC")
    suspend fun readAllForManager(): List<RouteEntity>

    @Query("DELETE FROM routes WHERE fetchedAtUtc < :cutoffUtc")
    suspend fun deleteOlderThan(cutoffUtc: Long): Int
}

@Dao
interface CountryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<CountryEntity>)

    @Query("SELECT * FROM countries ORDER BY nameEn ASC")
    suspend fun readAll(): List<CountryEntity>

    @Query("SELECT COUNT(*) FROM countries")
    suspend fun count(): Int

    @Query("SELECT MAX(fetchedAtUtc) FROM countries")
    suspend fun lastFetchedAt(): Long?

    @Query("DELETE FROM countries")
    suspend fun clear()
}

/* ---------------- Database ---------------- */

@Database(
    entities = [
        TrainPositionEntity::class,
        FavoriteEntity::class,
        SearchHistoryEntity::class,
        RouteEntity::class,
        CountryEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun trainPositionDao(): TrainPositionDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun routeDao(): RouteDao
    abstract fun countryDao(): CountryDao

    companion object {
        private const val DB_NAME = "etrain.db"

        @Volatile private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME
                )
                    // Phase 5: replace with real migrations before release
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
    }
}

/* ---------------- Cache adapter for TrainRepository ---------------- */

class RoomTrainCache(private val dao: TrainPositionDao) : TrainCache {

    /** Retention: keep 24h of positions locally, nothing longer. */
    private val retentionMs = 24 * 60 * 60 * 1000L

    override suspend fun upsertAll(items: List<TrainPosition>) {
        if (items.isEmpty()) return
        val now = System.currentTimeMillis()
        dao.upsertAll(items.map { TrainPositionEntity.from(it, now) })
        dao.deleteOlderThan(now - retentionMs)
    }

    override suspend fun readAll(): List<TrainPosition> =
        dao.readAll().map { it.toModel() }

    override suspend fun readById(trainId: String): TrainPosition? =
        dao.readById(trainId)?.toModel()
}
