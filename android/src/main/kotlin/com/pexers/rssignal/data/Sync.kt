package com.pexers.rssignal.data

import androidx.glance.appwidget.updateAll
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.pexers.rssignal.App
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

/**
 * The one way data moves: Drive ⇄ local config (newest change wins, see core merge), then headlines, then widgets.
 * Runs are queued, so an edit made during a sync is pushed right after it.
 */
class Sync(private val app: App) {
    private val store get() = app.store
    private val mutex = Mutex()
    private val network = Dispatchers.IO.limitedParallelism(6)
    private val _pending = MutableStateFlow(0)
    @Volatile
    private var spinStarted = 0L

    /** Syncs started or queued. The widget shows a spinner while this is above zero. */
    val pending: StateFlow<Int> = _pending.asStateFlow()

    fun launch(force: Boolean = false, initialToken: String? = null): Job =
        app.scope.launch { run(force, initialToken) }

    /** Syncs Drive when connected, then reloads headlines older than [STALE] (all of them with [force]). */
    suspend fun run(force: Boolean = false, initialToken: String? = null) {
        val first = _pending.getAndUpdate { it + 1 } == 0
        if (first) {
            spinStarted = System.currentTimeMillis()
            FeedWidget().updateAll(app)
        }
        try {
            mutex.withLock {
                syncDrive(initialToken)
                if (refresh(force)) syncDrive(null)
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
    }

    private suspend fun syncDrive(initialToken: String?) {
        if (!store.driveConnected) return
        var token: String? = null
        store.syncError = try {
            token = initialToken ?: Drive.token(app, store.driveAccount) ?: throw DriveAuthException()
            val drive = Drive(app.http, token, store)
            val local = store.config.value
            val (config, push) = merge(local, drive.read(), firstSync = !store.synced)
            if (push) drive.write(config)
            store.replace(local, config)
            if (config.settings.refreshMinutes != local.settings.refreshMinutes) RefreshWorker.reschedule(app)
            store.synced = true
            store.lastSync = System.currentTimeMillis()
            null
        } catch (e: DriveAuthException) {
            if (token != null) {
                try {
                    Identity.getAuthorizationClient(app).clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
                } catch (_: Exception) {
                }
            }
            e.message
        } catch (e: ApiException) {
            Drive.authError(e)
        } catch (e: ConfigException) {
            e.message
        } catch (_: IOException) {
            "Couldn’t reach Google Drive."
        }
        store.changed()
    }

    /** Returns true if links were renamed after their feed titles (an edit that Drive needs). */
    private suspend fun refresh(force: Boolean): Boolean {
        val config = store.config.value
        val staleMs = minOf(STALE, maxOf(60_000L, config.settings.refreshMinutes * 60_000L - 60_000L))
        val now = System.currentTimeMillis()
        val titles = ConcurrentHashMap<String, String>()
        coroutineScope {
            for (feed in config.feeds) {
                val previous = store.headlines(feed.id)
                if (!force && now - previous.fetched < staleMs) continue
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
        /** Matches the 800ms loop duration in res/drawable/refresh_spin.xml and web/app.js. */
        private const val SPIN_MS = 800L
    }
}
