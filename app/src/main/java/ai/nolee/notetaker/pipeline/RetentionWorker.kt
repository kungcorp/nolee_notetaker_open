package ai.nolee.notetaker.pipeline

import android.content.Context
import androidx.work.*
import ai.nolee.notetaker.ProviderConfig
import java.util.concurrent.TimeUnit

object Retention {
    fun due(now: Long, uploaded: Long, days: Int, pending: Boolean): Boolean =
        !pending && days in 1..9999 && uploaded > 0 && now >= uploaded &&
            now - uploaded >= TimeUnit.DAYS.toMillis(days.toLong())

    fun schedule(context: Context) {
        if (!ProviderConfig.sync || ProviderConfig.retentionDays == 0) return
        val request = PeriodicWorkRequestBuilder<RetentionWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "expire-synced-notes", ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

class RetentionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!ProviderConfig.sync || ProviderConfig.retentionDays == 0) return Result.success()
        return try {
            SessionProcessor(applicationContext).expireSynced()
            Result.success()
        } catch (e: java.io.IOException) {
            Result.retry()
        }
    }
}
