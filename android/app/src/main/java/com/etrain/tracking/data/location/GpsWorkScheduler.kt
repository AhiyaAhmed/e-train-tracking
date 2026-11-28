package com.etrain.tracking.data.location

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class GpsWorkScheduler(private val context: Context) {

    companion object {
        private const val UNIQUE_NAME = "gps-sync"
    }

    fun schedulePeriodicSync(intervalMinutes: Long = 15) {
        val req = PeriodicWorkRequestBuilder<GpsSyncWorker>(
            intervalMinutes, TimeUnit.MINUTES
        ).setConstraints(
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
        ).build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            req
        )
    }

    fun cancelPeriodicSync() {
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_NAME)
    }
}
