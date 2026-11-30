package com.etrain.tracking.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LocationUpdateHandler private constructor(
    private val appContext: Context,
    private val trainId: String
) {
    companion object {
        private const val TAG = "GpsUpdateHandler"
        @Volatile private var active: LocationUpdateHandler? = null

        fun start(context: Context, trainId: String) {
            stop()
            LocationUpdateHandler(context.applicationContext, trainId).also {
                active = it
                it.begin()
            }
        }

        fun stop() {
            active?.stopInternal()
            active = null
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val locMgr = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var pushJob: Job? = null

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            pushJob?.cancel()
            pushJob = scope.launch { submit(location) }
        }
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    @SuppressLint("MissingPermission")
    private fun begin() {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Location permission missing; service will idle")
            return
        }
        val provider = when {
            locMgr.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            locMgr.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return
        }
        runCatching {
            locMgr.requestLocationUpdates(provider, 3_000L, 5f, listener, Looper.getMainLooper())
        }.onFailure { Log.e(TAG, "requestLocationUpdates failed", it) }
    }

    private fun stopInternal() {
        runCatching { locMgr.removeUpdates(listener) }
        pushJob?.cancel()
        scope.launch { scope.coroutineContext[Job]?.cancel() }
    }

    private suspend fun submit(location: Location) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        if (uid.isBlank()) return

        val report = GpsReport(
            uid = uid,
            trainId = trainId,
            latitude = location.latitude,
            longitude = location.longitude,
            speedMps = location.speed.takeIf { it >= 0f }?.toDouble(),
            accuracyMeters = location.accuracy.takeIf { it > 0f }?.toDouble(),
            bearingDegrees = location.bearing.takeIf { it >= 0f }?.toDouble(),
            altitudeMeters = location.altitude.takeIf { location.hasAltitude() }?.toDouble()
        )

        GpsDatabase.get(appContext).gpsDao().insert(PendingGpsReportEntity.from(report))

        // Build #24: the submitGpsReport callable does not exist (Cloud
        // Functions cannot deploy on Spark) — reports go to the free
        // Cloudflare Worker instead (WorkerApi, same validation/trust).
        runCatching {
            WorkerApi.submitGpsReport(
                trainId = report.trainId,
                lat = report.latitude,
                lon = report.longitude,
                speedMps = report.speedMps,
                accuracyM = report.accuracyMeters
            )
        }.onSuccess { result ->
            if (result.stored) {
                // Stored whether accepted or pending (trust is server-side)
                // — a stored report must not be re-sent, or it duplicates.
                GpsDatabase.get(appContext).gpsDao().markSubmitted(report.reportId)
            } else {
                GpsDatabase.get(appContext).gpsDao()
                    .recordError(report.reportId, result.error ?: "rejected by server")
            }
        }.onFailure { e ->
            Log.e(TAG, "GPS submit failed", e)
            GpsDatabase.get(appContext).gpsDao()
                .recordError(report.reportId, e.message)
        }
    }
}
