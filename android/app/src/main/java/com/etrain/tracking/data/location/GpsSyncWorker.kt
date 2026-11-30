package com.etrain.tracking.data.location

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class GpsSyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val db = GpsDatabase.get(applicationContext)
        val pending = db.gpsDao().readPending(100)
        if (pending.isEmpty()) return Result.success()

        var sent = 0
        var failed = 0

        for (row in pending) {
            // Build #24: the submitGpsReport callable does not exist (Cloud
            // Functions cannot deploy on Spark) — reports go to the free
            // Cloudflare Worker instead (WorkerApi, same validation/trust).
            val res = WorkerApi.submitGpsReport(
                trainId = row.trainId,
                lat = row.latitude,
                lon = row.longitude,
                speedMps = row.speedMps,
                accuracyM = row.accuracyMeters
            )
            if (res.stored) {
                // Stored whether accepted or pending (trust is server-side)
                // — a stored report must not be re-sent, or it duplicates.
                db.gpsDao().markSubmitted(row.reportId)
                sent++
            } else {
                db.gpsDao().recordError(row.reportId, res.error)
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
