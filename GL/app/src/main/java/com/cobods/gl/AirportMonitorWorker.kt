package com.cobods.gl

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * Compatibility tombstone for WorkManager jobs persisted by pre-migration GL builds.
 * All new airport collection is handled by AirportCollectionCoordinator; this worker
 * intentionally performs no network requests and simply drains any stale queued job.
 */
class AirportMonitorWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = Result.success()
}
