package com.pexers.rssignal.data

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
import com.pexers.rssignal.core.Config
import com.pexers.rssignal.widget.FeedWidget
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Runs [Sync] in the background while widgets are on the home screen, for widget refresh, and for pending offline pushes. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (inputData.getBoolean(PUSH_ONLY, false)) {
            applicationContext.app.sync.pushPending()
            return Result.success()
        }
        val chained = inputData.getBoolean(CHAIN, false)
        try {
            val force = inputData.getBoolean(FORCE, false)
            applicationContext.app.sync.run(force = force, drive = if (force) DrivePolicy.NOW else DrivePolicy.BACKGROUND)
        } catch (e: CancellationException) {
            throw e
        }
        if (chained && !isStopped && FeedWidget.hasWidgets(applicationContext)) {
            val minutes = applicationContext.app.store.config.value.settings.refreshMinutes.toLong()
            if (minutes < MIN_PERIODIC_MINUTES) {
                enqueueChained(applicationContext, minutes * 60_000L, ExistingWorkPolicy.APPEND_OR_REPLACE)
            }
        }
        return Result.success()
    }

    companion object {
        internal const val PERIODIC = "refresh"
        internal const val PERIODIC_FAST = "refresh-fast"
        private const val NOW = "refresh-now"
        private const val PENDING_PUSH = "drive-push"
        private const val FORCE = "force"
        private const val CHAIN = "chain"
        private const val PUSH_ONLY = "push-only"
        // WorkManager clamps PeriodicWorkRequest to 15 minutes; shorter intervals self-chain a delayed OneTimeWorkRequest.
        internal const val MIN_PERIODIC_MINUTES = 15L
        private val ONLINE = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Ensures background refresh is scheduled without disturbing an active timer. */
        fun ensureScheduled(context: Context) {
            if (!FeedWidget.hasWidgets(context)) return
            enqueue(context, replaceExisting = false)
        }

        /** Applies a new refresh interval immediately, if any widget is on the home screen. */
        fun reschedule(context: Context) {
            if (!FeedWidget.hasWidgets(context)) return
            enqueue(context, replaceExisting = true)
        }

        fun schedule(context: Context) = enqueue(context, replaceExisting = true)

        private fun enqueue(context: Context, replaceExisting: Boolean) {
            val store = context.app.store
            val config = store.config.value
            val minutes = config.settings.refreshMinutes.toLong()
            val delayMs = initialDelayMs(config, store::headlines, System.currentTimeMillis())
            val wm = WorkManager.getInstance(context)
            if (minutes < MIN_PERIODIC_MINUTES) {
                wm.cancelUniqueWork(PERIODIC)
                val policy = if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
                enqueueChained(context, delayMs, policy)
            } else {
                wm.cancelUniqueWork(PERIODIC_FAST)
                val request = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES)
                    .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    .setConstraints(ONLINE)
                    .build()
                val policy = if (replaceExisting) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP
                wm.enqueueUniquePeriodicWork(PERIODIC, policy, request)
            }
        }

        /**
         * Delays the first background run until the earliest feed is due so pinning a widget or changing settings
         * never triggers a spurious immediate refresh while feeds are still fresh.
         */
        internal fun initialDelayMs(
            config: Config,
            headlines: (String) -> Headlines,
            now: Long,
        ): Long {
            val intervalMs = config.settings.refreshMinutes.toLong() * 60_000L
            if (config.feeds.isEmpty()) return intervalMs
            val earliest = config.feeds.minOf { feed ->
                val h = headlines(feed.id)
                val last = maxOf(h.fetched, h.attempted)
                if (last <= 0L) 0L else (last + intervalMs - now).coerceAtLeast(0L)
            }
            return earliest.coerceIn(0L, intervalMs)
        }

        private fun enqueueChained(context: Context, delayMs: Long, policy: ExistingWorkPolicy) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(ONLINE)
                .setInputData(workDataOf(CHAIN to true))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(PERIODIC_FAST, policy, request)
        }

        fun cancel(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(PERIODIC)
            wm.cancelUniqueWork(PERIODIC_FAST)
        }

        /** Queues a network-constrained Drive push so offline or closing-app edits still upload once online. */
        fun pushPending(context: Context, delayMs: Long = 0L) {
            val builder = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setConstraints(ONLINE)
                .setInputData(workDataOf(PUSH_ONLY to true))
            if (delayMs > 0L) builder.setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            WorkManager.getInstance(context).enqueueUniqueWork(PENDING_PUSH, ExistingWorkPolicy.REPLACE, builder.build())
        }

        fun cancelPendingPush(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PENDING_PUSH)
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
