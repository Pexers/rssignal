package com.pexers.rssignal.data

import androidx.glance.appwidget.updateAll
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.pexers.rssignal.App
import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.ConfigException
import com.pexers.rssignal.core.FETCH_ITEMS
import com.pexers.rssignal.core.Feed
import com.pexers.rssignal.core.merge
import com.pexers.rssignal.core.titled
import com.pexers.rssignal.widget.FeedWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Decides when [Sync] should talk to Google Drive. */
enum class DrivePolicy {
    /** Always sync Drive now (app open, pull-to-refresh, first sign-in, manual Sync/Refresh). */
    NOW,
    /** Sync Drive when local edits are pending or [Sync.BACKGROUND_PULL_INTERVAL] has elapsed (widget background). */
    BACKGROUND,
    /** Sync Drive only when local edits are pending (debounced push / offline retry). */
    IF_DIRTY,
    /** Skip Drive and only refresh RSS headlines / widgets. */
    NEVER,
}

/**
 * The one way data moves: Drive ⇄ local config (newest change wins, see core merge), then headlines, then widgets.
 * Local edits refresh headlines immediately and push to Drive after [EDIT_DEBOUNCE] so rapid edits coalesce into one call.
 */
class Sync(private val app: App) {
    private val store get() = app.store
    private val mutex = Mutex()
    private val network = Dispatchers.IO.limitedParallelism(6)
    private val _pending = MutableStateFlow(0)
    private val _driveSyncing = MutableStateFlow(false)
    private val pushLock = Any()
    private var pushJob: Job? = null
    @Volatile
    private var spinStarted = 0L

    /** Headline refreshes started or queued. The widget shows a spinner while this is above zero. */
    val pending: StateFlow<Int> = _pending.asStateFlow()

    /** True while talking to Google Drive. */
    val driveSyncing: StateFlow<Boolean> = _driveSyncing.asStateFlow()

    fun launch(
        force: Boolean = false,
        drive: DrivePolicy = DrivePolicy.NOW,
        initialToken: String? = null,
    ): Job = app.scope.launch { run(force, drive, initialToken) }

    /** Refreshes newly added/stale headlines right away (or quietly updates widgets) and debounces Drive push. */
    fun onLocalEdit() {
        app.scope.launch {
            if (!run(force = false, drive = DrivePolicy.NEVER)) FeedWidget().updateAll(app)
        }
        schedulePush()
    }

    /** Schedules a single Google Drive push after [EDIT_DEBOUNCE], resetting any earlier timer. */
    fun schedulePush() {
        if (!store.driveConnected) return
        synchronized(pushLock) {
            pushJob?.cancel()
            pushJob = app.scope.launch {
                delay(EDIT_DEBOUNCE)
                pushPending()
            }
        }
    }

    fun cancelPendingPush() {
        synchronized(pushLock) {
            pushJob?.cancel()
            pushJob = null
        }
    }

    /** Immediately pushes any debounced local edits when leaving the app so other devices see them right away. */
    fun flushPending() {
        if (!store.driveConnected || !store.driveDirty) return
        cancelPendingPush()
        app.scope.launch { pushPending() }
    }

    /** Pushes unsynced local edits to Drive; only refreshes headlines/widgets if Drive returned newer remote changes. */
    suspend fun pushPending() {
        val changed = mutex.withLock {
            if (!shouldSyncDrive(DrivePolicy.IF_DIRTY)) return
            syncDrive(null)
        }
        if (changed && !run(force = false, drive = DrivePolicy.NEVER)) FeedWidget().updateAll(app)
    }

    /**
     * Syncs Drive per [drive], then reloads headlines older than [STALE] (all of them with [force]).
     * Returns false without touching widgets when there is nothing to sync or refresh.
     */
    suspend fun run(
        force: Boolean = false,
        drive: DrivePolicy = DrivePolicy.BACKGROUND,
        initialToken: String? = null,
    ): Boolean {
        if (!force && !shouldSyncDrive(drive) && !hasStaleFeeds(store.config.value)) return false
        val first = _pending.getAndUpdate { it + 1 } == 0
        if (first) {
            spinStarted = System.currentTimeMillis()
            FeedWidget().updateAll(app)
        }
        try {
            mutex.withLock {
                if (shouldSyncDrive(drive)) syncDrive(initialToken)
                if (refresh(force)) schedulePush()
            }
            if (force) {
                val elapsed = (System.currentTimeMillis() - spinStarted).coerceAtLeast(0L)
                val turns = maxOf(1L, (elapsed + SPIN_MS - 1) / SPIN_MS)
                val remaining = turns * SPIN_MS - elapsed
                if (remaining > 0) delay(remaining)
            }
        } finally {
            val last = _pending.updateAndGet { it - 1 } == 0
            if (last) FeedWidget().updateAll(app)
        }
        return true
    }

    private fun staleMs(config: Config): Long =
        minOf(STALE, maxOf(60_000L, config.settings.refreshMinutes * 60_000L - 60_000L))

    private fun hasStaleFeeds(config: Config, now: Long = System.currentTimeMillis()): Boolean {
        val threshold = staleMs(config)
        return config.feeds.any { now - store.headlines(it.id).fetched >= threshold }
    }

    private fun shouldSyncDrive(policy: DrivePolicy, now: Long = System.currentTimeMillis()): Boolean =
        shouldSyncDrive(
            connected = store.driveConnected,
            synced = store.synced,
            dirty = store.driveDirty,
            lastSync = store.lastSync,
            now = now,
            policy = policy,
        )

    /** Returns true when Drive returned a newer remote config that replaced the local one. */
    private suspend fun syncDrive(initialToken: String?): Boolean {
        if (!store.driveConnected) return false
        _driveSyncing.value = true
        var token: String? = null
        var remoteChanged = false
        try {
            store.syncError = try {
                token = initialToken ?: Drive.token(app, store.driveAccount) ?: throw DriveAuthException()
                val drive = Drive(app.http, token, store)
                val local = store.config.value
                val (config, push) = merge(local, drive.read(), firstSync = !store.synced)
                if (push) drive.write(config)
                val clean = store.replace(local, config)
                remoteChanged = clean && config != local
                if (clean) store.driveDirty = false
                if (config.settings.refreshMinutes != local.settings.refreshMinutes) RefreshWorker.reschedule(app)
                store.synced = true
                store.driveNeedsAuth = false
                store.lastSync = System.currentTimeMillis()
                RefreshWorker.cancelPendingPush(app)
                null
            } catch (e: DriveAuthException) {
                store.driveNeedsAuth = true
                if (token != null) {
                    try {
                        Identity.getAuthorizationClient(app).clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
                    } catch (_: Exception) {
                    }
                }
                e.message
            } catch (e: ApiException) {
                store.driveNeedsAuth = true
                Drive.authError(e)
            } catch (e: ConfigException) {
                store.driveNeedsAuth = false
                e.message
            } catch (_: IOException) {
                store.driveNeedsAuth = false
                if (store.driveDirty) RefreshWorker.pushPending(app)
                "Couldn’t reach Google Drive."
            }
            store.changed()
        } finally {
            _driveSyncing.value = false
        }
        return remoteChanged
    }

    /** Returns true if links were renamed after their feed titles (an edit that Drive needs). */
    private suspend fun refresh(force: Boolean): Boolean {
        val config = store.config.value
        val threshold = staleMs(config)
        val now = System.currentTimeMillis()
        val stale = config.feeds.filter { force || now - store.headlines(it.id).fetched >= threshold }
        if (stale.isEmpty()) return false
        val titles = ConcurrentHashMap<String, String>()
        coroutineScope {
            for (feed in stale) {
                val previous = store.headlines(feed.id)
                launch(network) {
                    val fresh = fetch(feed)
                    titles[feed.id] = fresh.title
                    store.saveHeadlines(feed.id, if (fresh.error == null) fresh else previous.copy(error = fresh.error))
                }
            }
        }
        store.changed()
        if (config.feeds.all { it.titled(titles[it.id]) == it }) return false
        store.edit { c -> c.copy(feeds = c.feeds.map { it.titled(titles[it.id]) }) }
        return true
    }

    private fun fetch(feed: Feed): Headlines = try {
        app.http.newCall(Request.Builder().url(feed.source).build()).execute().use { res ->
            val parsed = if (res.isSuccessful) FeedParser.parse(res.body.byteStream(), res.body.contentType()?.charset()?.name()) else null
            when {
                !res.isSuccessful -> Headlines(error = "Couldn’t load this site.")
                parsed == null -> Headlines(error = "Not a valid RSS or Atom feed.")
                else -> Headlines(parsed.items.take(FETCH_ITEMS), System.currentTimeMillis(), title = parsed.title)
            }
        }
    } catch (_: IOException) {
        Headlines(error = "Couldn’t load this feed.")
    }

    companion object {
        const val STALE = 10 * 60 * 1000L
        const val EDIT_DEBOUNCE = 5 * 1000L
        const val BACKGROUND_PULL_INTERVAL = 24 * 60 * 60 * 1000L
        /** Matches the 800ms loop duration in res/drawable/refresh_spin.xml and web/app.js. */
        private const val SPIN_MS = 800L

        internal fun shouldSyncDrive(
            connected: Boolean,
            synced: Boolean,
            dirty: Boolean,
            lastSync: Long,
            now: Long,
            policy: DrivePolicy,
        ): Boolean {
            if (!connected || policy == DrivePolicy.NEVER) return false
            if (!synced) return true
            return when (policy) {
                DrivePolicy.NOW -> true
                DrivePolicy.IF_DIRTY -> dirty
                DrivePolicy.BACKGROUND -> dirty || now - lastSync >= BACKGROUND_PULL_INTERVAL
                DrivePolicy.NEVER -> false
            }
        }
    }
}
