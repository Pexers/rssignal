package com.pexers.rssignal.data

import android.content.Context
import androidx.core.content.edit
import androidx.core.util.AtomicFile
import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.ConfigException
import com.pexers.rssignal.core.parseConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The latest headlines of a feed. On a failed refresh the previous items stay, with the [error]. [title] isn't stored. */
data class Headlines(val items: List<Item> = emptyList(), val fetched: Long = 0, val error: String? = null, val title: String = "")

/** Device-local state: the config (same file format as Drive), cached headlines and sync status. */
class Store(context: Context) {
    private val configFile = AtomicFile(File(context.filesDir, "rssignal.json"))
    private val itemsDir = File(context.noBackupFilesDir, "items")
    private val prefs = context.getSharedPreferences("rssignal", Context.MODE_PRIVATE)
    private val headlines = ConcurrentHashMap<String, Headlines>()

    private val _config = MutableStateFlow(readConfig())
    val config: StateFlow<Config> = _config.asStateFlow()

    /** Bumped whenever headlines or the sync status change. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Applies a local edit. The caller then syncs, so the edit reaches Drive. */
    fun edit(change: (Config) -> Config) = synchronized(this) {
        write(change(_config.value).touched())
    }

    /** Stores what a sync decided, unless the user edited meanwhile (that edit syncs next). */
    fun replace(expected: Config, next: Config): Boolean = synchronized(this) {
        if (_config.value != expected) return false
        if (next != expected) write(next)
        true
    }

    private fun write(config: Config) {
        val out = configFile.startWrite()
        try {
            out.write(config.encode().toByteArray())
            configFile.finishWrite(out)
        } catch (e: Exception) {
            configFile.failWrite(out)
            throw e
        }
        _config.value = config
        val ids = config.feeds.mapTo(HashSet()) { it.id }
        headlines.keys.retainAll(ids)
        itemsDir.listFiles()?.forEach { if (it.name !in ids) it.delete() }
    }

    private fun readConfig(): Config = try {
        parseConfig(configFile.readFully().decodeToString())
    } catch (_: java.io.FileNotFoundException) {
        Config()
    } catch (_: ConfigException) {
        Config()
    }

    fun headlines(id: String): Headlines = headlines.getOrPut(id) { readHeadlines(id) }

    fun saveHeadlines(id: String, value: Headlines) {
        if (_config.value.feeds.none { it.id == id }) return
        headlines[id] = value
        itemsDir.mkdirs()
        File(itemsDir, id).writeText(value.toJson().toString())
    }

    private fun readHeadlines(id: String): Headlines = try {
        File(itemsDir, id).takeIf { it.exists() }?.readText()?.let { headlinesFrom(JSONObject(it)) } ?: Headlines()
    } catch (_: JSONException) {
        Headlines()
    }

    fun changed() = _version.update { it + 1 }

    var driveConnected: Boolean
        get() = prefs.getBoolean("driveConnected", false)
        set(value) = prefs.edit { putBoolean("driveConnected", value) }

    /** False until this device synced once; the first sync keeps feeds from both sides. */
    var synced: Boolean
        get() = prefs.getBoolean("synced", false)
        set(value) = prefs.edit { putBoolean("synced", value) }

    var lastSync: Long
        get() = prefs.getLong("lastSync", 0)
        set(value) = prefs.edit { putLong("lastSync", value) }

    var syncError: String?
        get() = prefs.getString("syncError", null)
        set(value) = prefs.edit { putString("syncError", value) }

    var driveFileId: String?
        get() = prefs.getString("driveFileId", null)
        set(value) = prefs.edit { putString("driveFileId", value) }

    /** The app version whose widget picker preview was published (Android 15+). */
    var widgetPreviewVersion: Long
        get() = prefs.getLong("widgetPreviewVersion", -1)
        set(value) = prefs.edit { putLong("widgetPreviewVersion", value) }
}

private fun Headlines.toJson() = JSONObject()
    .put("fetched", fetched)
    .putOpt("error", error)
    .put("items", JSONArray(items.map { JSONObject().put("t", it.title).put("l", it.link).put("s", it.source).put("d", it.time) }))

private fun headlinesFrom(o: JSONObject): Headlines {
    val a = o.optJSONArray("items") ?: JSONArray()
    val items = List(a.length()) { i ->
        val it = a.getJSONObject(i)
        Item(it.getString("t"), it.getString("l"), it.optString("s"), it.optLong("d"))
    }
    return Headlines(items, o.optLong("fetched"), o.optString("error").ifEmpty { null })
}
