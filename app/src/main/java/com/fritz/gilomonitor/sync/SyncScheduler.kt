package com.fritz.gilomonitor.sync

import android.content.Context
import androidx.work.*

object SyncScheduler {
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, java.util.concurrent.TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, java.time.Duration.ofSeconds(30)).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "gitmon-periodic-sync", ExistingPeriodicWorkPolicy.KEEP, request)
    }
    fun refresh(context: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, java.time.Duration.ofSeconds(30)).build()
        // A refresh button should request the latest state, not create a
        // backlog of identical API jobs when tapped repeatedly.
        WorkManager.getInstance(context).enqueueUniqueWork("gitmon-manual-sync", ExistingWorkPolicy.REPLACE, request)
    }
}
