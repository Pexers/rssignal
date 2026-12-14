package com.pexers.rssignal.core

sealed interface Feed {
    val id: String
    val name: String

    /** The RSS/Atom URL to fetch. */
    val source: String

    /** The page to open in a browser. */
    val page: String
}

class Language(val id: String, val label: String, val hl: String, val gl: String, val ceid: String)

class Sort(val id: String, val label: String)

const val DEFAULT_LANGUAGE = "en-US"
const val SORT_DATE = "date"
const val SORT_RELEVANCE = "relevance"

/** Official Google News RSS editions, sorted alphabetically by English name. Each maps directly to a verified hl/gl/ceid tuple so fetches never depend on IP. */
val LANGUAGES = listOf(
    Language("ar", "Arabic", "ar", "EG", "EG:ar"),
    Language("zh-Hans", "Chinese", "zh-CN", "CN", "CN:zh-Hans"),
    Language("nl", "Dutch", "nl", "NL", "NL:nl"),
    Language("en-GB", "English (UK)", "en-GB", "GB", "GB:en"),
    Language("en-US", "English (US)", "en-US", "US", "US:en"),
    Language("fr", "French", "fr", "FR", "FR:fr"),
    Language("de", "German", "de", "DE", "DE:de"),
    Language("hi", "Hindi", "hi", "IN", "IN:hi"),
    Language("it", "Italian", "it", "IT", "IT:it"),
    Language("ja", "Japanese", "ja", "JP", "JP:ja"),
    Language("pl", "Polish", "pl", "PL", "PL:pl"),
    Language("pt-BR", "Portuguese (Brazil)", "pt-BR", "BR", "BR:pt-419"),
    Language("pt-PT", "Portuguese (Portugal)", "pt-PT", "PT", "PT:pt-150"),
    Language("ru", "Russian", "ru", "RU", "RU:ru"),
    Language("es-419", "Spanish (Latin America)", "es-419", "MX", "MX:es-419"),
    Language("es-ES", "Spanish (Spain)", "es", "ES", "ES:es"),
    Language("sv", "Swedish", "sv", "SE", "SE:sv"),
    Language("tr", "Turkish", "tr", "TR", "TR:tr"),
    Language("uk", "Ukrainian", "uk", "UA", "UA:uk"),
)

private val DEFAULT_LANG = LANGUAGES.first { it.id == DEFAULT_LANGUAGE }

val SORTS = listOf(
    Sort(SORT_DATE, "Newest"),
    Sort(SORT_RELEVANCE, "Relevance"),
)

fun language(id: String?): Language = LANGUAGES.firstOrNull { it.id == id } ?: DEFAULT_LANG

fun sort(id: String?): Sort = SORTS.firstOrNull { it.id == id } ?: SORTS[0]

/** Maps a device BCP-47 locale tag (e.g. "pt-PT", "en-GB", "es-MX") to a supported [LANGUAGES] id, or [DEFAULT_LANGUAGE]. */
fun defaultLanguage(locale: String?): String = resolveLanguage(locale, region = null, fallbackToRegion = false)

/** Resolves a language id, URL hl/gl params, or legacy v1–v3 region/language fields into a supported [LANGUAGES] id. */
internal fun resolveLanguage(lang: String?, region: String? = null, fallbackToRegion: Boolean = true): String {
    val l = lang?.trim().orEmpty().replace('_', '-')
    val parts = if (l.isNotEmpty()) l.split('-') else emptyList()
    val tagRegion = parts.drop(1).firstOrNull { (it.length == 2 && it.all(Char::isLetter)) || it == "419" || it == "150" }?.uppercase()
    val r = region?.trim()?.uppercase().orEmpty().ifEmpty { tagRegion.orEmpty() }
    if (l.isNotEmpty()) {
        LANGUAGES.firstOrNull { it.id.equals(l, ignoreCase = true) }?.let { return it.id }
        val lower = l.lowercase()
        when (lower) {
            "pt-150" -> return "pt-PT"
            "pt-419" -> return "pt-BR"
            "zh-cn", "zh-sg", "zh-tw", "zh-hk", "zh-hant" -> return "zh-Hans"
        }
        val base = parts[0].lowercase()
        when (base) {
            "en" -> return if (r in setOf("GB", "IE", "AU", "NZ")) "en-GB" else "en-US"
            "pt" -> return if (r in setOf("BR", "419")) "pt-BR" else "pt-PT"
            "es" -> return if (r in setOf("MX", "AR", "CO", "CL", "PE", "VE", "US", "419")) "es-419" else "es-ES"
            "zh" -> return "zh-Hans"
            else -> LANGUAGES.firstOrNull { it.id == base }?.let { return it.id }
        }
    }
    if (fallbackToRegion && r.isNotEmpty()) {
        LANGUAGES.firstOrNull { it.gl == r }?.let { return it.id }
    }
    return DEFAULT_LANGUAGE
}

/** Latest news on a topic: a Google News search in [lang], sorted by date ([SORT_DATE]) or Google's default ([SORT_RELEVANCE]). */
data class Topic(
    override val id: String,
    override val name: String,
    val query: String,
    val lang: String = DEFAULT_LANGUAGE,
    val sort: String = SORT_DATE,
) : Feed {
    override val source: String
        get() {
            val l = language(lang)
            return "https://news.google.com/rss/search?q=${encodeComponent(query)}&hl=${l.hl}&gl=${l.gl}&ceid=${l.ceid}"
        }

    override val page: String
        get() {
            val base = "https://www.google.com/search?q=${encodeComponent(query)}&tbm=nws"
            return if (sort == SORT_DATE) "$base&tbs=sbd:1" else base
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
private val SBD = Regex("""(?:^|,)sbd:1(?:$|,)""")
private val URL_SCHEME = Regex("""^(?:https?://|[a-zA-Z][a-zA-Z0-9+.-]*://|https?:$|javascript:|data:)""", RegexOption.IGNORE_CASE)
private val BARE_URL = Regex("""^(?:www\.\S*|[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*\.[a-zA-Z]{2,}/\S*)$""", RegexOption.IGNORE_CASE)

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

    val query = INLINE_WINDOW.replace(q, " ").trim()
    if (query.isEmpty()) return null
    val tbs = url.param("tbs").orEmpty()
    val ceid = url.param("ceid").orEmpty()
    val ceidRegion = ceid.substringBefore(':', "").ifEmpty { null }
    val ceidLang = ceid.substringAfter(':', "").ifEmpty { null }
    val lang = resolveLanguage(url.param("hl") ?: ceidLang, url.param("gl") ?: ceidRegion)
    val order = if (isSearch && !SBD.containsMatchIn(tbs)) SORT_RELEVANCE else SORT_DATE
    return Topic(newId(), feedName(query), query, lang, order)
}

/** True when [text] is being typed as a URL (scheme or bare domain path) rather than a search topic. */
fun isUrlInput(text: String): Boolean {
    val s = text.trim()
    return URL_SCHEME.containsMatchIn(s) || BARE_URL.matches(s)
}

private fun isValidHost(host: String): Boolean {
    if (host == "localhost") return true
    val parts = host.split('.')
    if (parts.size < 2 || parts.any(String::isEmpty)) return false
    return parts.all { it.all(Char::isDigit) } || (parts.last().length >= 2 && parts.last().all(Char::isLetter))
}

/**
 * Turns Add/Edit Feed dialog input into a valid [Feed], or null while empty or an incomplete URL.
 * A Google News search for [google] (the text is the topic), else an RSS/Atom URL, with or without https://.
 */
fun feedFromInput(
    text: String,
    google: Boolean,
    lang: String,
    sort: String,
    id: String? = null,
    name: String = "",
): Feed? {
    val input = text.trim()
    if (input.isEmpty()) return null
    val raw: Feed = if (google) {
        Topic("", "", input, lang, sort)
    } else {
        val url = Url.parse(if (URL_SCHEME.containsMatchIn(input)) input else "https://$input") ?: return null
        if (!isValidHost(url.host)) return null
        link(url)
    }
    return normalizeFeed(raw.toMap() + mapOf("id" to id, "name" to name))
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
 * Feed names in title case, whatever was typed: "tour de france" → "Tour de France".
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
