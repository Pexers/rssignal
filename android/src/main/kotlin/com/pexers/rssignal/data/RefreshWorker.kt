package com.pexers.rssignal.data

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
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
        applicationContext.app.sync.run(force = inputData.getBoolean(FORCE, false))
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "refresh"
        private const val NOW = "refresh-now"
        private const val FORCE = "force"
        private val ONLINE = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            val minutes = context.app.store.config.value.settings.refreshMinutes.toLong()
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES).setConstraints(ONLINE).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** Applies a new refresh interval, if any widget is on the home screen. */
        fun reschedule(context: Context) {
            val widgets = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, FeedWidgetReceiver::class.java))
            if (widgets.isNotEmpty()) schedule(context)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        }

        fun now(context: Context) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(ONLINE).setInputData(workDataOf(FORCE to true)).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
        }
    }
}
