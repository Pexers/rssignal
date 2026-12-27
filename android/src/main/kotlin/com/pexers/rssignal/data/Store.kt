package com.pexers.rssignal.data

import android.content.Context
import androidx.core.content.edit
import androidx.core.util.AtomicFile
import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.ConfigException
import com.pexers.rssignal.core.addRead
import com.pexers.rssignal.core.parseConfig
import com.pexers.rssignal.core.removeRead
import com.pexers.rssignal.update.UpdateCache
import com.pexers.rssignal.widget.WidgetAccent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** The latest headlines of a feed. On a failed refresh the previous items stay, with the [error]. [title] isn't stored. */
data class Headlines(
    val items: List<Item> = emptyList(),
    val fetched: Long = 0,
    val error: String? = null,
    val title: String = "",
    val attempted: Long = 0,
)

/** Device-local state: the config (same file format as Drive), cached headlines and sync status. */
class Store(context: Context) : UpdateCache {
    private val configFile = AtomicFile(File(context.filesDir, "rssignal.json"))
    private val itemsDir = File(context.noBackupFilesDir, "items")
    private val prefs = context.getSharedPreferences("rssignal", Context.MODE_PRIVATE)
    private val headlines = ConcurrentHashMap<String, Headlines>()
    private val headlineLocks = ConcurrentHashMap<String, Any>()

    private fun headlineLock(id: String): Any = headlineLocks.computeIfAbsent(id) { Any() }

    private val _config = MutableStateFlow(readConfig())
    val config: StateFlow<Config> = _config.asStateFlow()

    /** Bumped whenever headlines or the sync status change. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private val _read = MutableStateFlow(
        runCatching { JSONArray(prefs.getString("read", "[]")).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList()),
    )

    /** Links of headlines opened on this device, newest first. */
    val read: StateFlow<List<String>> = _read.asStateFlow()

    /** Selected feed id per widget instance. Kept in memory for instant switching and persisted asynchronously. */
    private val selectedFeeds = ConcurrentHashMap(readSelectedFeeds())

    private val _widgetAccent = MutableStateFlow(WidgetAccent.fromId(prefs.getString("widgetAccent", null)))
    val widgetAccent: StateFlow<WidgetAccent> = _widgetAccent.asStateFlow()

    fun setWidgetAccent(accent: WidgetAccent) {
        prefs.edit { putString("widgetAccent", accent.id) }
        _widgetAccent.value = accent
    }

    fun selectedFeed(appWidgetId: Int): String? = selectedFeeds[appWidgetId]

    /** Advances a widget's selected feed by [delta] and returns true when the selection changed. */
    fun stepSelectedFeed(appWidgetId: Int, delta: Int): Boolean = synchronized(this) {
        val feeds = _config.value.feeds
        if (feeds.size < 2) return false
        val current = selectedFeeds[appWidgetId]
        val index = feeds.indexOfFirst { it.id == current }.coerceAtLeast(0)
        val next = feeds[(index + delta).mod(feeds.size)].id
        selectedFeeds[appWidgetId] = next
        prefs.edit { putString("$WIDGET_FEED_PREFIX$appWidgetId", next) }
        true
    }

    fun removeWidgetSelection(appWidgetId: Int) = synchronized(this) {
        selectedFeeds.remove(appWidgetId)
        prefs.edit { remove("$WIDGET_FEED_PREFIX$appWidgetId") }
    }

    private fun readSelectedFeeds(): Map<Int, String> = buildMap {
        for ((key, value) in prefs.all) {
            if (key.startsWith(WIDGET_FEED_PREFIX) && value is String) {
                key.removePrefix(WIDGET_FEED_PREFIX).toIntOrNull()?.let { put(it, value) }
            }
        }
    }

    fun markRead(link: String) = synchronized(this) {
        val next = addRead(_read.value, link)
        prefs.edit { putString("read", JSONArray(next).toString()) }
        _read.value = next
    }

    fun markUnread(link: String) = synchronized(this) {
        val next = removeRead(_read.value, link)
        prefs.edit { putString("read", JSONArray(next).toString()) }
        _read.value = next
    }

    /** Applies a local edit. The caller schedules a debounced Drive push. */
    fun edit(change: (Config) -> Config) = synchronized(this) {
        write(change(_config.value).touched())
        if (driveConnected) driveDirty = true
    }

    /** Stores what a sync decided, unless the user edited meanwhile (that edit syncs next). */
    fun replace(expected: Config, next: Config): Boolean = synchronized(this) {
        if (_config.value != expected) return false
        if (next != expected) write(next)
        true
    }

    private fun write(config: Config) {
        val previous = _config.value.feeds.associate { it.id to it.source }
        val out = configFile.startWrite()
        try {
            out.write(config.encode().toByteArray())
            configFile.finishWrite(out)
        } catch (e: Exception) {
            configFile.failWrite(out)
            throw e
        }
        _config.value = config
        val current = config.feeds.associate { it.id to it.source }
        for ((id, oldSource) in previous) {
            if (current[id] != oldSource) {
                synchronized(headlineLock(id)) {
                    headlines.remove(id)
                    AtomicFile(File(itemsDir, id)).delete()
                }
            }
        }
    }

    private fun readConfig(): Config = try {
        parseConfig(configFile.readFully().decodeToString())
    } catch (_: java.io.FileNotFoundException) {
        Config()
    } catch (_: ConfigException) {
        Config()
    }

    fun headlines(id: String): Headlines = headlines.getOrPut(id) { readHeadlines(id) }

    fun isHeadlinesCached(id: String): Boolean = headlines.containsKey(id)

    fun allHeadlinesCached(): Boolean = _config.value.feeds.all { headlines.containsKey(it.id) }

    /** Warms the in-memory cache for every configured feed off the UI thread so switching feeds never hits disk. */
    fun preloadHeadlines() {
        for (feed in _config.value.feeds) {
            if (!headlines.containsKey(feed.id)) headlines[feed.id] = readHeadlines(feed.id)
        }
    }

    fun saveHeadlines(id: String, value: Headlines, expectedSource: String? = null) {
        synchronized(headlineLock(id)) {
            val current = _config.value.feeds.firstOrNull { it.id == id } ?: return
            if (expectedSource != null && current.source != expectedSource) return
            headlines[id] = value
            itemsDir.mkdirs()
            val atomic = AtomicFile(File(itemsDir, id))
            val out = atomic.startWrite()
            try {
                out.write(value.toJson().toString().toByteArray())
                atomic.finishWrite(out)
            } catch (e: Exception) {
                atomic.failWrite(out)
                throw e
            }
        }
    }

    /** Clears cached headlines for a feed whose source URL/query changed so it refetches immediately. */
    fun clearHeadlines(id: String) = synchronized(headlineLock(id)) {
        headlines.remove(id)
        AtomicFile(File(itemsDir, id)).delete()
    }

    private fun readHeadlines(id: String): Headlines = try {
        val file = File(itemsDir, id)
        val atomic = AtomicFile(file)
        if (!file.exists() && !File(itemsDir, "$id.bak").exists()) {
            Headlines()
        } else {
            headlinesFrom(JSONObject(atomic.readFully().decodeToString()))
        }
    } catch (_: IOException) {
        Headlines()
    } catch (_: JSONException) {
        Headlines()
    }

    fun changed() = _version.update { it + 1 }

    var driveConnected: Boolean
        get() = prefs.getBoolean("driveConnected", false)
        set(value) = prefs.edit { putBoolean("driveConnected", value) }

    var driveAccount: String?
        get() = prefs.getString("driveAccount", null)
        set(value) = prefs.edit { putString("driveAccount", value) }

    /** False until this device synced once; the first sync keeps feeds from both sides. */
    var synced: Boolean
        get() = prefs.getBoolean("synced", false)
        set(value) = prefs.edit { putBoolean("synced", value) }

    /** True when local config edits haven't been pushed to Drive yet. */
    var driveDirty: Boolean
        get() = prefs.getBoolean("driveDirty", false)
        set(value) = prefs.edit { putBoolean("driveDirty", value) }

    var lastSync: Long
        get() = prefs.getLong("lastSync", 0)
        set(value) = prefs.edit { putLong("lastSync", value) }

    var syncError: String?
        get() = prefs.getString("syncError", null)
        set(value) = prefs.edit { putString("syncError", value) }

    var driveNeedsAuth: Boolean
        get() = prefs.getBoolean("driveNeedsAuth", false)
        set(value) = prefs.edit { putBoolean("driveNeedsAuth", value) }

    var driveFileId: String?
        get() = prefs.getString("driveFileId", null)
        set(value) = prefs.edit { putString("driveFileId", value) }

    /** The app version whose widget picker preview was published (Android 15+). */
    var widgetPreviewVersion: Long
        get() = prefs.getLong("widgetPreviewVersion", -1)
        set(value) = prefs.edit { putLong("widgetPreviewVersion", value) }

    override var lastUpdateCheck: Long
        get() = prefs.getLong("lastUpdateCheck", 0L)
        set(value) = prefs.edit { putLong("lastUpdateCheck", value) }

    override var updateReleaseEtag: String?
        get() = prefs.getString("updateReleaseEtag", null)
        set(value) = prefs.edit {
            if (value == null) remove("updateReleaseEtag") else putString("updateReleaseEtag", value)
        }

    override var cachedUpdateJson: String?
        get() = prefs.getString("cachedUpdateJson", null)
        set(value) = prefs.edit {
            if (value == null) remove("cachedUpdateJson") else putString("cachedUpdateJson", value)
        }

    private companion object {
        const val WIDGET_FEED_PREFIX = "widget_feed_"
    }
}

private fun Headlines.toJson() = JSONObject()
    .put("fetched", fetched)
    .put("attempted", attempted)
    .putOpt("error", error)
    .put("items", JSONArray(items.map { JSONObject().put("t", it.title).put("l", it.link).put("s", it.source).put("d", it.time) }))

private fun headlinesFrom(o: JSONObject): Headlines {
    val a = o.optJSONArray("items") ?: JSONArray()
    val items = List(a.length()) { i ->
        val it = a.getJSONObject(i)
        Item(it.getString("t"), it.getString("l"), it.optString("s"), it.optLong("d"))
    }
    return Headlines(items, o.optLong("fetched"), o.optString("error").ifEmpty { null }, attempted = o.optLong("attempted"))
}
