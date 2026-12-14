package com.pexers.rssignal.data

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.pexers.rssignal.app
import com.pexers.rssignal.widget.FeedWidgetReceiver
import java.util.concurrent.TimeUnit

/** Runs [Sync] in the background while widgets are on the home screen, and for the widget's refresh button. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try {
            applicationContext.app.sync.run(force = inputData.getBoolean(FORCE, false))
        } finally {
            if (!isStopped && inputData.getBoolean(CHAIN, false) && hasWidgets(applicationContext)) {
                val minutes = applicationContext.app.store.config.value.settings.refreshMinutes.toLong()
                if (minutes < MIN_PERIODIC_MINUTES) enqueueChained(applicationContext, minutes)
            }
        }
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "refresh"
        private const val PERIODIC_FAST = "refresh-fast"
        private const val NOW = "refresh-now"
        private const val FORCE = "force"
        private const val CHAIN = "chain"
        // WorkManager clamps PeriodicWorkRequest to 15 minutes; shorter intervals self-chain a delayed OneTimeWorkRequest.
        private const val MIN_PERIODIC_MINUTES = 15L
        private val ONLINE = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            val minutes = context.app.store.config.value.settings.refreshMinutes.toLong()
            val wm = WorkManager.getInstance(context)
            if (minutes < MIN_PERIODIC_MINUTES) {
                wm.cancelUniqueWork(PERIODIC)
                enqueueChained(context, minutes)
            } else {
                wm.cancelUniqueWork(PERIODIC_FAST)
                val request = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES).setConstraints(ONLINE).build()
                wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
            }
        }

        private fun enqueueChained(context: Context, minutes: Long) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInitialDelay(minutes, TimeUnit.MINUTES)
                .setConstraints(ONLINE)
                .setInputData(workDataOf(CHAIN to true))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(PERIODIC_FAST, ExistingWorkPolicy.REPLACE, request)
        }

        private fun hasWidgets(context: Context): Boolean =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, FeedWidgetReceiver::class.java)).isNotEmpty()

        /** Applies a new refresh interval, if any widget is on the home screen. */
        fun reschedule(context: Context) {
            if (hasWidgets(context)) schedule(context)
        }

        fun cancel(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(PERIODIC)
            wm.cancelUniqueWork(PERIODIC_FAST)
        }

        fun now(context: Context) {
            val builder = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInputData(workDataOf(FORCE to true))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, builder.build())
        }
    }
}
