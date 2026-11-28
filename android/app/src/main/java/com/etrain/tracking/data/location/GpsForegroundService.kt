package com.etrain.tracking.data.location

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.etrain.tracking.MainActivity

class GpsForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "etrain_gps_tracking"
        private const val NOTIFICATION_ID = 1001
        const val EXTRA_TRAIN_ID = "trainId"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val trainId = intent?.getStringExtra(EXTRA_TRAIN_ID)
            ?: return START_NOT_STICKY

        createChannel(this)

        val content = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sharing GPS for $trainId")
            .setContentText("Community location reporting is active")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(content)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0

        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)

        LocationUpdateHandler.start(applicationContext, trainId)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        LocationUpdateHandler.stop()
        super.onDestroy()
    }

    private fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "E-Train Community GPS",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Shares your position while you opt in to community tracking" }
        )
    }
}
