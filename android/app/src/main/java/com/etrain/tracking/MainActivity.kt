package com.etrain.tracking

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.lifecycleScope
import com.etrain.tracking.core.auth.AuthRepository
import com.etrain.tracking.core.auth.AuthState
import com.etrain.tracking.core.i18n.AppLanguage
import com.etrain.tracking.core.i18n.LocaleStore
import com.etrain.tracking.data.adapters.DigitrafficAdapter
import com.etrain.tracking.data.adapters.RailAdapter
import com.etrain.tracking.data.chat.ChatRepository
import com.etrain.tracking.data.country.Country
import com.etrain.tracking.data.country.CountryRepository
import com.etrain.tracking.data.db.AppDatabase
import com.etrain.tracking.data.db.RoomTrainCache
import com.etrain.tracking.data.eta.EtaResult
import com.etrain.tracking.data.lostfound.LostFoundRepository
import com.etrain.tracking.data.model.RailRoute
import com.etrain.tracking.data.model.TrainPosition
import com.etrain.tracking.data.repo.FirestoreLiveReader
import com.etrain.tracking.data.repo.TrainRepository
import com.etrain.tracking.data.routes.RouteLoader
import com.etrain.tracking.data.search.TrainSearchRepository
import com.etrain.tracking.ui.AlarmManagerScreen
import com.etrain.tracking.ui.AuthScreen
import com.etrain.tracking.ui.LostFoundScreen
import com.etrain.tracking.ui.SettingsScreen
import com.etrain.tracking.ui.CrashReportActivity
import com.etrain.tracking.ui.MapScreen
import com.etrain.tracking.ui.RouteImportScreen
import com.etrain.tracking.ui.RouteManagerScreen
import com.etrain.tracking.ui.SearchScreen
import com.etrain.tracking.ui.SplashScreen
import com.etrain.tracking.ui.TrainDetailsScreen
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.WellKnownTileServer
import org.maplibre.android.geometry.LatLng
import java.util.concurrent.TimeUnit

private val ETrainColors = darkColorScheme(
    primary = Color(0xFF34D399),   // emerald
    onPrimary = Color(0xFF04121A),
    secondary = Color(0xFF60A5FA),
    background = Color(0xFF0A1020), // navy
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF141B2B),
    onSurface = Color(0xFFF1F5F9),
    error = Color(0xFFF97316)
)

class MainActivity : ComponentActivity() {

    // Startup splash (build #24): the Android 12 system splash (launcher
    // icon on navy) stays on screen until the initial load finishes — the
    // Compose splash (full artwork) then takes over from the same state.
    private val splashStartMs = SystemClock.uptimeMillis()
    @Volatile private var splashKeepOnScreen = true

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleStore.wrapWithSaved(newBase))
    }

    private lateinit var http: OkHttpClient
    private lateinit var repo: TrainRepository

    // Location permission is only requested when the user opts into community GPS.
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // Phase 4: forward to foreground service only if granted
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must run before super.onCreate() — hands the system splash to us.
        installSplashScreen().setKeepOnScreenCondition { splashKeepOnScreen }
        super.onCreate(savedInstanceState)

        // Diagnostic: if the app crashes, show the stack trace on screen
        // (CrashReportActivity) instead of just dying, so the user can
        // screenshot it and send it to Muse. Remove once the launch crash
        // is fixed.
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            val trace = Log.getStackTraceString(e)
            try {
                val intent = Intent(this, CrashReportActivity::class.java).apply {
                    putExtra(CrashReportActivity.EXTRA_TRACE, trace)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                startActivity(intent)
            } catch (_: Exception) {
                // Even the report screen cannot start — let the process die.
            }
            android.os.Process.killProcess(android.os.Process.myPid())
        }

        // MapLibre 11.x REQUIRES this before any MapView is created —
        // without it MapView's constructor throws
        // MapLibreConfigurationException and the app dies on launch
        // (found from the crash-report screenshot 2026-11-28 18:39).
        // No API key needed: the demo style URL is fully qualified.
        // NOTE: the tile-server arg must NOT be null — build #8 passed
        // null and crashed with NPE in TileServerOptions.get
        // (screenshot 2026-11-28 18:59). MapLibre is the SDK default.
        MapLibre.getInstance(this, null, WellKnownTileServer.MapLibre)

        // No Firebase project / google-services.json yet: initializeApp returns
        // null and getInstance() would throw. Run without Firestore until the
        // project exists — Room cache + Digitraffic keep the map working.
        if (FirebaseApp.getApps(this).isEmpty()) FirebaseApp.initializeApp(this)
        val firestore = FirebaseApp.getApps(this).firstOrNull()
            ?.let { FirebaseFirestore.getInstance(it) }

        http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        val adapters: List<RailAdapter> = listOf(
            DigitrafficAdapter(http)
            // Add GTFS-RT / other adapters here, or load dynamically from
            // Firestore `dataSources` (Phase 2 dynamic loader).
        )

        val db = AppDatabase.get(this)
        val routeLoader = RouteLoader(
            firestore = firestore,
            dao = db.routeDao()
        )
        repo = TrainRepository(
            adapters = adapters,
            cache = RoomTrainCache(db.trainPositionDao()),
            routeLoader = routeLoader
        )
        // Firestore live positions (OFFICIAL_LIVE from syncFeeds,
        // COMMUNITY_LIVE from aggregateCommunityGps) — pushed, not polled.
        val liveReader = FirestoreLiveReader(
            firestore = firestore,
            cache = repo.cache,
            scope = lifecycleScope
        )
        val searchRepo = TrainSearchRepository(routeLoader)

        val countryRepo = CountryRepository(
            firestore = firestore,
            dao = db.countryDao()
        )

        // Anonymous sign-in so Firestore rules with isSignedIn() work.
        // Replace with real sign-in UI in Phase 1 completion.
        if (firestore != null && FirebaseAuth.getInstance().currentUser == null) {
            FirebaseAuth.getInstance().signInAnonymously()
                .addOnFailureListener {
                    // Offline first launch: app still works from Room cache.
                }
        }

        // Optional: push source health to Firestore (admin dashboard reads this).
        // FirebaseFirestore.getInstance().collection("sourceHealth") ...

        setContent {
            MaterialTheme(colorScheme = ETrainColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot(
                        repo = repo,
                        liveReader = liveReader,
                        countryRepo = countryRepo,
                        searchRepo = searchRepo,
                        routeLoader = routeLoader,
                        authRepo = AuthRepository(),
                        splashStartMs = splashStartMs,
                        onSplashDone = { splashKeepOnScreen = false },
                        onRequestLocation = {
                            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        http.dispatcher.executorService.shutdown()
    }
}

@Composable
private fun AppRoot(
    repo: TrainRepository,
    liveReader: FirestoreLiveReader? = null,
    countryRepo: CountryRepository,
    searchRepo: TrainSearchRepository,
    routeLoader: RouteLoader,
    authRepo: AuthRepository,
    splashStartMs: Long,
    onSplashDone: () -> Unit,
    onRequestLocation: () -> Unit
) {
    var authState by remember { mutableStateOf<AuthState>(AuthState.SignedOut) }
    LaunchedEffect(Unit) {
        authState = runCatching { authRepo.ensureAnonymous() }
            .getOrDefault(AuthState.SignedOut)
    }
    val chatRepo = remember {
        ChatRepository(FirebaseFirestore.getInstance())
    }
    val lostFoundRepo = remember {
        LostFoundRepository(
            firestore = runCatching { FirebaseFirestore.getInstance() }.getOrNull(),
            auth = authRepo
        )
    }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var language by remember { mutableStateOf(LocaleStore.effective(ctx)) }
    var showAlarms by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showRouteImport by remember { mutableStateOf(false) }
    var showAuth by remember { mutableStateOf(false) }
    var showRouteManager by remember { mutableStateOf(false) }
    var showLostFound by remember { mutableStateOf(false) }
    var scheduledRefreshTick by remember { mutableIntStateOf(0) }

    fun applyLanguage(lang: AppLanguage) {
        LocaleStore.save(ctx, lang)
        language = lang
        (ctx as? android.app.Activity)?.recreate()
    }

    var countries by remember { mutableStateOf<List<Country>>(emptyList()) }
    var selectedCountry by remember { mutableStateOf<Country?>(null) }
    // Two live sources, merged with Firestore winning on a duplicate trainId
    // (server data is fresher than a local adapter fetch). The map dedupes.
    var adapterTrains by remember { mutableStateOf<List<TrainPosition>>(emptyList()) }
    var firestoreTrains by remember { mutableStateOf<List<TrainPosition>>(emptyList()) }
    val liveTrains = remember(adapterTrains, firestoreTrains) {
        val byId = adapterTrains.associateBy { it.trainId }.toMutableMap()
        firestoreTrains.forEach { byId[it.trainId] = it }
        byId.values.toList()
    }
    var scheduledTrains by remember { mutableStateOf<List<TrainPosition>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var showSplash by remember { mutableStateOf(true) }
    var sourceError by remember { mutableStateOf<String?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var detailsRoute by remember { mutableStateOf<RailRoute?>(null) }
    var detailsEta by remember { mutableStateOf<EtaResult?>(null) }
    var panToStation by remember { mutableStateOf<LatLng?>(null) }

    // 1) Initial load: cache-first, then countries, then live refresh.
    // The splash stays up until this finishes AND ~800ms have passed since
    // launch (minimum display so it never just flashes — no artificial
    // fixed sleep: if init took longer, there is no extra wait at all).
    // The finally + NonCancellable guarantee the splash always dismisses,
    // even if a step throws or the effect is cancelled.
    LaunchedEffect(Unit) {
        try {
            // Step 1: offline-first — show cached data before touching the network
            val cachedTrains = withContext(Dispatchers.IO) {
                runCatching { repo.cache.readAll() }.getOrDefault(emptyList())
            }.map { it.downgradeIfStale() }.filter { it.isDisplayable }

            if (cachedTrains.isNotEmpty()) {
                adapterTrains = cachedTrains
                loading = false
            }

            // Step 2: countries (CountryRepository নিজেই cache-first)
            countries = runCatching { countryRepo.countries() }.getOrDefault(emptyList())

            // Step 3: network refresh — failure keeps the cached view
            runCatching {
                val (fresh, health) = repo.refreshAll()
                adapterTrains = repo.forDisplay(fresh)
                sourceError = health.filter { !it.ok }
                    .map { "${it.sourceId}: ${it.error}" }
                    .takeIf { it.isNotEmpty() }?.joinToString()
            }.onFailure {
                sourceError = it.message
            }

            // Search index prewarm (BD + FI routes cached for cold search)
            runCatching { searchRepo.prewarm() }

            loading = false
        } finally {
            withContext(NonCancellable) {
                val elapsed = SystemClock.uptimeMillis() - splashStartMs
                if (elapsed < 800L) delay(800L - elapsed)
                showSplash = false
                onSplashDone()
            }
        }
    }

    // 1b) Live refresh: re-fetch positions every 30s so the dots move
    // (added 2026-11-28 19:21 — previously the feed was fetched once).
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            runCatching {
                val (fresh, _) = repo.refreshAll()
                adapterTrains = repo.forDisplay(fresh)
            }
        }
    }

    // 1c) Firestore live positions (build #23): listener, lifecycle-aware —
    // stops when this screen leaves composition. No polling.
    DisposableEffect(liveReader) {
        liveReader?.start { positions -> firestoreTrains = positions }
        onDispose { liveReader?.stop() }
    }

    // 2) When a country is picked, fetch schedule-estimated positions
    LaunchedEffect(selectedCountry?.iso, scheduledRefreshTick) {
        scheduledTrains = selectedCountry?.let { c ->
            runCatching { repo.scheduledTrainsFor(c.iso) }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    // 3) Merge for map
    val visibleTrains = remember(liveTrains, scheduledTrains, selectedCountry) {
        val merged = liveTrains + scheduledTrains
        if (selectedCountry == null) merged
        else merged.filter { it.countryIso == selectedCountry!!.iso }
    }

    Box(Modifier.fillMaxSize()) {
        if (showSplash) {
            // Full artwork splash while the app initializes (build #24).
            SplashScreen()
        } else if (loading && liveTrains.isEmpty()) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            when {
                detailsRoute != null -> {
                    TrainDetailsScreen(
                        route = detailsRoute!!,
                        eta = detailsEta,
                        onBack = {
                            detailsRoute = null
                            detailsEta = null
                        },
                        onShowOnMap = {
                            detailsRoute = null
                            detailsEta = null
                        },
                        chatRepo = chatRepo,
                        onSignInRequired = { showAuth = true }
                    )
                }
                showAlarms -> {
                    AlarmManagerScreen(
                        onBack = { showAlarms = false },
                        onOpenTrain = { trainId ->
                            showAlarms = false
                            scope.launch {
                                val route = searchRepo.loadRoute(trainId)
                                if (route != null) {
                                    detailsRoute = route
                                    detailsEta = repo.getETA(route)
                                }
                            }
                        }
                    )
                }
                showRouteImport -> {
                    RouteImportScreen(
                        routeLoader = routeLoader,
                        onBack = { showRouteImport = false },
                        onSaved = { route ->
                            showRouteImport = false
                            scope.launch {
                                runCatching { searchRepo.refreshIndex() }
                                selectedCountry =
                                    countries.firstOrNull { it.iso == route.countryIso }
                                        ?: route.countryIso.let { iso ->
                                            Country(
                                                iso = iso, nameEn = iso, nameLocal = "",
                                                region = "", flag = "", languages = emptyList(),
                                                currency = "", timezones = emptyList(),
                                                aliases = emptyList(),
                                                coverage = com.etrain.tracking.data.country.CountryCoverage(
                                                    level = com.etrain.tracking.data.country.CoverageLevel.COMMUNITY_ONLY,
                                                    sourceIds = emptyList(),
                                                    notes = "User-imported route"
                                                )
                                            )
                                        }
                                scheduledRefreshTick++
                            }
                        }
                    )
                }
                showAuth -> {
                    AuthScreen(
                        onBack = { showAuth = false },
                        onAuthenticated = {
                            showAuth = false
                            authState = authRepo.current()
                        }
                    )
                }
                showRouteManager -> {
                    RouteManagerScreen(
                        routeLoader = routeLoader,
                        onBack = { showRouteManager = false },
                        onOpenTrain = { trainId ->
                            showRouteManager = false
                            scope.launch {
                                val route = searchRepo.loadRoute(trainId)
                                if (route != null) {
                                    detailsRoute = route
                                    detailsEta = repo.getETA(route)
                                }
                            }
                        },
                        onImport = {
                            showRouteManager = false
                            showRouteImport = true
                        }
                    )
                }
                showLostFound -> {
                    LostFoundScreen(
                        repo = lostFoundRepo,
                        countries = countries,
                        chatRepo = chatRepo,
                        onBack = { showLostFound = false },
                        onSignInRequired = { showAuth = true }
                    )
                }
                showSettings -> {
                    SettingsScreen(
                        onBack = { showSettings = false },
                        onImportRoute = { showRouteImport = true },
                        onManageRoutes = { showRouteManager = true },
                        onLostFound = { showLostFound = true },
                        accountLabel = when (val a = authState) {
                            is AuthState.SignedIn ->
                                (a.displayName ?: a.email ?: a.uid.take(8))
                            is AuthState.Anonymous -> "Using a temporary session"
                            else -> "Sign in for chat and sync"
                        },
                        onAccountTap = {
                            if (authState is AuthState.SignedIn) {
                                scope.launch {
                                    runCatching { authRepo.signOut() }
                                    authState = runCatching { authRepo.ensureAnonymous() }
                                        .getOrDefault(AuthState.SignedOut)
                                }
                            } else {
                                showAuth = true
                            }
                        }
                    )
                }
                showSearch -> {
                    SearchScreen(
                        searchRepo = searchRepo,
                        countryIso = selectedCountry?.iso,
                        onClose = { showSearch = false },
                        onTrainSelected = { result ->
                            showSearch = false
                            scope.launch {
                                val route = searchRepo.loadRoute(result.trainId)
                                if (route != null) {
                                    detailsRoute = route
                                    detailsEta = repo.getETA(route)
                                }
                            }
                        },
                        onStationSelected = { lat, lon, name ->
                            showSearch = false
                            panToStation = LatLng(lat, lon)
                        }
                    )
                }
                else -> {
                    MapScreen(
                        trains = visibleTrains,
                        countries = countries,
                        selectedCountryIso = selectedCountry?.iso,
                        onCountrySelect = { selectedCountry = it },
                        onSearchTap = { showSearch = true },
                        onAlarmsTap = { showAlarms = true },
                        onSettingsTap = { showSettings = true },
                        loadEta = { trainId -> repo.getETA(trainId) },
                        onTrainClick = { },
                        panToStation = panToStation,
                        onPanComplete = { panToStation = null }
                    )
                }
            }
        }
        sourceError?.let {
            Text(
                "Some sources unavailable",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}
