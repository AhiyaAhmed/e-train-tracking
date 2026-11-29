package com.etrain.tracking.data.alarm

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.etrain.tracking.MainActivity
import com.etrain.tracking.R
import com.etrain.tracking.data.model.GeoMath
import com.etrain.tracking.data.model.GeoPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AlarmWatchService : Service() {

    companion object {
        private const val CH_SERVICE = "etrain_alarm_service"
        private const val CH_ALERT = "etrain_station_alerts"
        private const val NOTIF_SERVICE = 2001
        const val ACTION_START = "com.etrain.tracking.action.START_ALARM"
        const val ACTION_STOP = "com.etrain.tracking.action.STOP_ALARM"
        const val EXTRA_TRAIN_ID = "trainId"

        fun start(context: Context, trainId: String) {
            val i = Intent(context, AlarmWatchService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TRAIN_ID, trainId)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AlarmWatchService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var trainId: String? = null
    private lateinit var locMgr: LocationManager
    private lateinit var repo: StationAlarmRepository

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            scope.launch { evaluate(location) }
        }
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    override fun onCreate() {
        super.onCreate()
        repo = StationAlarmRepository(applicationContext)
        locMgr = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                trainId = intent.getStringExtra(EXTRA_TRAIN_ID)
                startForegroundCompat()
                startLocation()
            }
            ACTION_STOP -> stopSelf()
            else -> if (trainId == null) stopSelf()
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val content = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, CH_SERVICE)
            .setContentTitle(getString(R.string.alarm_service_title))
            .setContentText(getString(R.string.alarm_service_body))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(content)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIF_SERVICE, n, type)
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            // Service stays alive but idle — no crash, no phantom alerts
            return
        }
        val provider = when {
            locMgr.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            locMgr.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return
        }
        runCatching {
            locMgr.requestLocationUpdates(provider, 15_000L, 30f, listener, Looper.getMainLooper())
        }
    }

    private suspend fun evaluate(loc: Location) {
        val active = repo.listActive()
        if (active.isEmpty()) return

        val now = System.currentTimeMillis()
        val here = GeoPoint(loc.latitude, loc.longitude)

        for (alarm in active) {
            // 60s grace: an alarm set while standing at the station must not fire instantly
            if (now - alarm.createdAtMs < 60_000L) continue

            // One-shot alarm already fired → nothing left to do
            if (alarm.lastFiredAtMs != null && alarm.repeatEveryMinutes == null) continue

            // Condition A: distance radius (GPS)
            val distM = GeoMath.haversineKm(
                here, GeoPoint(alarm.stationLat, alarm.stationLon)
            ) * 1000.0
            val geoHit = distM <= alarm.triggerRadiusMeters

            // Condition B: wall-clock, independent of speed — fires even when the
            // train is stationary, which the old speed-based logic never did.
            val timeHit = alarm.scheduledArrivalUtc?.let { arr ->
                val msLeft = arr - now
                msLeft in 0..(alarm.triggerMinutesBefore.coerceAtLeast(1) * 60_000L)
            } ?: false

            // Repeat gate
            val repeatDue = alarm.lastFiredAtMs?.let { last ->
                val intervalMin = alarm.repeatEveryMinutes
                intervalMin != null && now - last >= intervalMin * 60_000L
            } ?: true

            if ((geoHit || timeHit) && repeatDue) {
                fire(alarm, distM)
                repo.recordFired(alarm.alarmId, now)
            }
        }
    }

    private fun fire(alarm: StationAlarm, distM: Double) {
        val content = PendingIntent.getActivity(
            this, alarm.alarmId.hashCode(),
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val dismiss = PendingIntent.getBroadcast(
            this,
            alarm.alarmId.hashCode(),
            Intent(this, AlarmActionReceiver::class.java).apply {
                action = AlarmActionReceiver.ACTION_DISMISS
                putExtra(AlarmActionReceiver.EXTRA_ALARM_ID, alarm.alarmId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val note = NotificationCompat.Builder(this, CH_ALERT)
            .setContentTitle(getString(R.string.alarm_approaching, alarm.stationName))
            .setContentText(
                getString(R.string.alarm_approaching_body, distM.toInt(), alarm.trainName)
            )
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(content)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
            .setAutoCancel(true)
            .addAction(0, getString(R.string.alarm_action_dismiss), dismiss)
            .build()
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(alarm.alarmId.hashCode(), note)
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (mgr.getNotificationChannel(CH_SERVICE) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CH_SERVICE, "Alarm watcher", NotificationManager.IMPORTANCE_LOW)
            )
        }
        if (mgr.getNotificationChannel(CH_ALERT) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CH_ALERT, "Station alerts", NotificationManager.IMPORTANCE_HIGH)
                    .apply { enableVibration(true); enableLights(true) }
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { locMgr.removeUpdates(listener) }
        scope.launch { scope.coroutineContext[Job]?.cancel() }
        super.onDestroy()
    }
}
