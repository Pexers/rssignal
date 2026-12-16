package com.pexers.rssignal.core

/** The synced config (rssignal.json in Drive), example in fixtures/config.json. Format changes: see AGENTS.md. */
data class Config(
    val updated: Long = 0,
    val feeds: List<Feed> = emptyList(),
    val settings: Settings = Settings(),
    val proxy: Proxy? = null,
    val hidden: List<Hidden> = emptyList(),
) {
    /** Marks a local change. Always moves [updated] forward, even if the clock went back, and prunes orphaned hidden entries. */
    fun touched(now: Long = nowMillis()): Config = copy(updated = maxOf(now, updated + 1), hidden = cleanHidden(hidden, feeds))

    fun toMap(): Map<String, Any?> = buildMap {
        put("version", CONFIG_VERSION)
        put("updated", isoTime(updated))
        put("feeds", feeds.map { it.toMap() })
        put("settings", mapOf("maxItems" to settings.maxItems, "refreshMinutes" to settings.refreshMinutes))
        proxy?.let { put("proxy", mapOf("url" to it.url, "key" to it.key)) }
        put("hidden", hidden.map { it.toMap() })
    }

    fun encode(): String = writeJson(toMap())
}

data class Settings(val maxItems: Int = 20, val refreshMinutes: Int = 60)

/** The user's own Apps Script proxy, only used by the browser. */
data class Proxy(val url: String, val key: String)

/** What to keep after reading Drive: the config to use, and whether Drive must be updated with it. */
data class Merge(val config: Config, val push: Boolean)

class ConfigException(message: String) : Exception(message)

const val CONFIG_VERSION = 4
const val MAX_FEEDS = 100
val MAX_ITEMS = listOf(10, 20, 30, 50)
val REFRESH_MINUTES = listOf(10, 30, 60, 180)

private val ID = Regex("^[a-z0-9]{1,16}$")
private val MULTI_SPACE = Regex("""\s+""")
private val PROXY_URL = Regex("""^https://script\.google\.com/(?:a/macros/[^/]+|macros)/s/[\w-]+/exec$""")
private val PROXY_KEY = Regex("^[A-Za-z0-9]{24,64}$")
private const val NOT_A_CONFIG = "Not an RSSignal config."

fun isProxyUrl(url: String): Boolean = PROXY_URL.matches(url)

fun parseConfig(text: String): Config {
    val raw = try {
        parseJson(text)
    } catch (_: Throwable) {
        throw ConfigException(NOT_A_CONFIG)
    }
    return normalize(raw)
}

/** A clean config from untrusted JSON values, dropping invalid feeds and hidden sources. Throws if this version can't read it. */
fun normalize(raw: Any?): Config {
    val o = raw as? Map<*, *> ?: throw ConfigException(NOT_A_CONFIG)
    val version = o.number("version") ?: throw ConfigException(NOT_A_CONFIG)
    if (version > CONFIG_VERSION) throw ConfigException("Saved by a newer version of RSSignal. Update the app to sync.")
    if (version < 1.0 || version % 1.0 != 0.0) throw ConfigException(NOT_A_CONFIG)

    val seen = HashSet<String>()
    val feeds = (o["feeds"] as? List<*>).orEmpty().mapNotNull(::normalizeFeed).filter { seen.add(it.id) }.take(MAX_FEEDS)
    val s = o["settings"] as? Map<*, *> ?: emptyMap<String, Any>()
    val maxItems = s.int("maxItems")?.coerceIn(5, 50) ?: 20
    val refresh = s.int("refreshMinutes")?.takeIf { it in REFRESH_MINUTES } ?: 60
    val p = o["proxy"] as? Map<*, *>
    val url = p?.string("url")
    val key = p?.string("key")
    val proxy = if (url != null && key != null && isProxyUrl(url) && PROXY_KEY.matches(key)) Proxy(url, key) else null
    return Config(parseTime(o.string("updated")), feeds, Settings(maxItems, refresh), proxy, cleanHidden(hiddenFrom(o["hidden"]), feeds))
}

/** A clean feed from untrusted JSON values, or null. Missing ids are generated and missing names derived. */
fun normalizeFeed(raw: Any?): Feed? {
    val o = raw as? Map<*, *> ?: return null
    val id = o.string("id")?.takeIf(ID::matches) ?: newId()
    val name = feedName(o.string("name").orEmpty())
    return when (o.string("type")) {
        "topic" -> {
            val query = o.string("query")?.trim()?.take(200).orEmpty()
            if (query.isEmpty()) return null
            val lang = resolveLanguage(o.string("lang") ?: o.string("language"), o.string("region"))
            Topic(id, name.ifEmpty { feedName(query) }, query, lang, sort(o.string("sort")).id)
        }
        "url" -> Url.parse(o.string("url") ?: return null)?.let { link(it, id, name) }
        else -> null
    }
}

fun Feed.toMap(): Map<String, Any?> = when (this) {
    is Topic -> mapOf("id" to id, "name" to name, "type" to "topic", "query" to query, "lang" to lang, "sort" to sort)
    is Link -> mapOf("id" to id, "name" to name, "type" to "url", "url" to url)
}

/** Canonical identity used on first sync so topics differing only by casing or spacing don't duplicate. */
private fun Feed.syncKey(): String = when (this) {
    is Topic -> "topic:${query.trim().replace(MULTI_SPACE, " ").lowercase()}:${language(lang).id}"
    is Link -> source
}

/**
 * Decides what to keep when syncing with Drive.
 * - No file in Drive yet: upload the local config.
 * - First sync on this device: keep both lists (Drive's feeds and hidden sources first, then local ones it
 *   doesn't have), so connecting a new device never wipes the lists in Drive.
 * - Otherwise the newest [Config.updated] wins.
 */
fun merge(local: Config, remote: Config?, firstSync: Boolean, now: Long = nowMillis()): Merge {
    if (remote == null) return Merge(local, push = true)
    if (firstSync) {
        val have = remote.feeds.associateBy { it.syncKey() }
        val extra = local.feeds.filter { it.syncKey() !in have }
        val feeds = (remote.feeds + extra).take(MAX_FEEDS)
        val sameFeed = local.feeds.associate { it.id to (have[it.syncKey()]?.id ?: it.id) }
        val hidden = cleanHidden(remote.hidden + local.hidden.map { h -> h.copy(feed = h.feed?.let { sameFeed[it] ?: it }) }, feeds)
        val proxy = remote.proxy ?: local.proxy
        val push = extra.isNotEmpty() || proxy != remote.proxy || hidden != remote.hidden
        val config = remote.copy(feeds = feeds, proxy = proxy, hidden = hidden)
        return Merge(if (push) config.touched(now) else config, push)
    }
    return when {
        remote.updated > local.updated -> Merge(remote, push = false)
        else -> Merge(local, push = local.updated > remote.updated)
    }
}

fun newId(): String = secureRandomBytes(8).joinToString("") { ((it.toInt() and 0xFF) % 36).toString(36) }

private const val ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

/** A 32-character secret for the proxy. Bytes ≥ 248 (the largest multiple of 62) are skipped, so every character is equally likely. */
fun newKey(): String {
    val key = StringBuilder(32)
    while (key.length < 32) {
        for (byte in secureRandomBytes(64)) {
            val b = byte.toInt() and 0xFF
            if (b < 248 && key.length < 32) key.append(ALPHANUMERIC[b % 62])
        }
    }
    return key.toString()
}

internal expect fun secureRandomBytes(size: Int): ByteArray

private fun Map<*, *>.string(key: String): String? = this[key] as? String

private fun Map<*, *>.number(key: String): Double? = (this[key] as? Number)?.toDouble()

private fun Map<*, *>.int(key: String): Int? = number(key)?.takeIf { it % 1.0 == 0.0 }?.coerceIn(-1e9, 1e9)?.toInt()
