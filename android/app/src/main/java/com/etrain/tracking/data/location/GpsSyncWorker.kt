package com.etrain.tracking.data.location

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.tasks.await

class GpsSyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val db = GpsDatabase.get(applicationContext)
        val pending = db.gpsDao().readPending(100)
        if (pending.isEmpty()) return Result.success()

        val callable = FirebaseFunctions.getInstance()
            .getHttpsCallable("submitGpsReport")

        var sent = 0
        var failed = 0

        for (row in pending) {
            try {
                val res = callable.call(
                    mapOf(
                        "trainId" to row.trainId,
                        "lat" to row.latitude,
                        "lon" to row.longitude,
                        "speedMps" to row.speedMps,
                        "accuracyM" to row.accuracyMeters
                    )
                ).await()

                val accepted = (res.data as? Map<*, *>)?.get("accepted") == true
                if (accepted) {
                    db.gpsDao().markSubmitted(row.reportId)
                    sent++
                } else {
                    db.gpsDao().recordError(row.reportId, "rejected by server")
                    failed++
                }
            } catch (e: Exception) {
                db.gpsDao().recordError(row.reportId, e.message)
                failed++
            }
        }

        db.gpsDao().cleanupOld(System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000)

        return when {
            sent > 0 -> Result.success()
            failed > 0 -> Result.retry()
            else -> Result.success()
        }
    }
}
