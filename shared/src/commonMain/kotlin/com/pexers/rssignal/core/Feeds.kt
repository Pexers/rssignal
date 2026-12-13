package com.pexers.rssignal.core

sealed interface Feed {
    val id: String
    val name: String

    /** The RSS/Atom URL to fetch. */
    val source: String

    /** The page to open in a browser. */
    val page: String
}

/** Latest news on a topic: a Google News search. */
data class Topic(
    override val id: String,
    override val name: String,
    val query: String,
    val region: String,
    val window: String,
) : Feed {
    override val source: String
        get() {
            val r = region(region)
            val q = if (window.isEmpty()) query else "$query when:$window"
            return "https://news.google.com/rss/search?q=${encodeComponent(q)}&hl=${r.hl}&gl=${r.gl}&ceid=${encodeComponent(r.ceid)}"
        }

    override val page: String
        get() {
            val r = region(region)
            val tbs = WINDOW_QDR[window]?.let { "sbd:1,qdr:$it" } ?: "sbd:1"
            return "https://www.google.com/search?q=${encodeComponent(query)}&tbm=nws&tbs=$tbs&hl=${r.hl}&gl=${r.gl}"
        }
}

/** An existing RSS or Atom feed. */
data class Link(
    override val id: String,
    override val name: String,
    val url: String,
) : Feed {
    override val source: String get() = url
    override val page: String get() = url
}

private val GOOGLE_HOST = Regex("""(^|\.)google\.[a-z.]+$""")
private val NEWS_PATH = Regex("""^/(rss/)?search""")
private val INLINE_WINDOW = Regex("""\s*\bwhen:(\d+[hdmy])\b\s*""", RegexOption.IGNORE_CASE)
private val QDR = Regex("""(?:^|,)qdr:([hdwmy])""")
private val WINDOW_QDR = mapOf("1h" to "h", "1d" to "d", "7d" to "w", "30d" to "m")
private val QDR_WINDOWS = WINDOW_QDR.entries.associate { (w, q) -> q to w }

/**
 * Turns pasted text into a feed:
 * - a Google search link (any Google domain, e.g. google.com/search?q=…&tbm=nws) or a Google News link → topic;
 * - any other http(s) link → that feed;
 * - anything else → null.
 */
fun fromLink(text: String): Feed? {
    val url = Url.parse(text) ?: return null
    val q = url.param("q")?.trim()
    val isSearch = GOOGLE_HOST.containsMatchIn(url.host) && url.host != "news.google.com" && url.path == "/search"
    val isNews = url.host == "news.google.com" && NEWS_PATH.containsMatchIn(url.path)
    if (q.isNullOrEmpty() || !(isSearch || isNews)) return link(url)

    var query: String = q
    var window = ""
    INLINE_WINDOW.find(query)?.let { m ->
        query = (query.substring(0, m.range.first) + " " + query.substring(m.range.last + 1)).trim()
        window = m.groupValues[1].lowercase().takeIf { id -> WINDOWS.any { it.id == id } }.orEmpty()
    }
    QDR.find(url.param("tbs").orEmpty())?.let { window = QDR_WINDOWS[it.groupValues[1]].orEmpty() }
    if (query.isEmpty()) return null
    return Topic(newId(), feedName(query), query, regionFrom(url.param("hl"), url.param("gl")).id, window)
}

internal fun link(url: Url, id: String = newId(), name: String = ""): Link =
    Link(id, name.ifEmpty { siteName(url) }, url.href)

private fun siteName(url: Url) = url.host.removePrefix("www.")

/** The name a feed gets when none is typed: its topic, or its site's address. */
val Feed.defaultName: String
    get() = when (this) {
        is Topic -> feedName(query)
        is Link -> Url.parse(url)?.let(::siteName).orEmpty()
    }

/** A link still named after its address takes the feed's own title once it loads: hnrss.org → Hacker News: Front Page. */
fun Feed.titled(title: String?): Feed {
    val name = feedName(title.orEmpty())
    return if (this is Link && name.isNotEmpty() && this.name == defaultName) copy(name = name) else this
}

const val MAX_NAME = 80
private val SPACES = Regex("""\s+""")
private val MINOR_WORDS = setOf(
    "a", "an", "and", "as", "at", "by", "for", "in", "of", "on", "or", "the", "to", "vs", "via", "with",
    "da", "das", "de", "del", "der", "des", "di", "do", "dos", "du", "e", "et", "la", "le", "les", "und", "von", "y",
)

/**
 * Feed names in title case, whatever was typed: "banco de portugal" → "Banco de Portugal".
 * Words with capitals after the first letter (BBC, iPhone, OR), addresses and search operators keep their case.
 */
fun feedName(text: String): String = text.trim().split(SPACES).mapIndexed { i, word ->
    val lower = word.lowercase()
    when {
        word.startsWith('-') || word.any { it in ".:/@" } || word.drop(1).any(Char::isUpperCase) -> word
        i > 0 && lower in MINOR_WORDS -> lower
        else -> word.indexOfFirst(Char::isLetter).let { at -> if (at < 0) word else word.take(at) + word[at].uppercase() + word.drop(at + 1) }
    }
}.joinToString(" ").take(MAX_NAME)
