package com.pexers.rssignal.core

/** A news source the user hid: from every feed, or only from the feed with id [feed]. */
data class Hidden(val source: String, val feed: String? = null)

const val MAX_HIDDEN = 500
private const val MAX_SOURCE = 100

/** Links of opened headlines each device remembers, to mark them read. */
const val MAX_READ = 300

/** [read] with [link] first, as one entry, capped at [MAX_READ]. */
fun addRead(read: List<String>, link: String): List<String> = (listOf(link) + read.filter { it != link }).take(MAX_READ)

/** [read] without [link]. */
fun removeRead(read: List<String>, link: String): List<String> = read.filter { it != link }

/** Headlines fetched and kept per feed before filtering/sorting (Google News RSS returns up to 100 in relevance order). */
const val FETCH_ITEMS: Int = 100

/**
 * The source of each headline, as shown and hidden: the publisher a news search names (Reuters),
 * else the article's site (github.com) when the feed links to several sites.
 * Empty when there's nothing to hide, like the posts of a single blog.
 */
fun sourceNames(sources: List<String>, links: List<String>): List<String> {
    val sites = links.map { Url.parse(it)?.host?.removePrefix("www.").orEmpty() }
    val mixed = sites.filter { it.isNotEmpty() }.toSet().size > 1
    return sources.mapIndexed { i, s -> s.trim().take(MAX_SOURCE).ifEmpty { if (mixed) sites[i] else "" } }
}

fun Config.isHidden(feedId: String, source: String): Boolean =
    source.isNotEmpty() && hidden.any { it.source.equals(source, ignoreCase = true) && (it.feed == null || it.feed == feedId) }

/**
 * What a feed shows: its headlines paired with their source names, hidden sources dropped,
 * ordered by date (or kept in feed order for relevance topics), up to the max setting.
 */
fun <T> Config.visible(
    feedId: String,
    items: List<T>,
    source: (T) -> String,
    link: (T) -> String,
    time: (T) -> Long = { 0L },
): List<Pair<T, String>> {
    val feed = feeds.firstOrNull { it.id == feedId }
    val names = sourceNames(items.map(source), items.map(link))
    val kept = items.indices.mapNotNull { i -> if (isHidden(feedId, names[i])) null else items[i] to names[i] }
    val ordered = if (feed is Topic && feed.sort == SORT_RELEVANCE) kept else kept.sortedByDescending { time(it.first) }
    return ordered.take(settings.maxItems)
}

/** Hides [source] in the feed with id [feedId], or in all feeds when null. */
fun Config.hide(source: String, feedId: String? = null): Config = copy(hidden = cleanHidden(hidden + Hidden(source, feedId), feeds))

fun Config.unhide(entry: Hidden): Config = copy(hidden = hidden - entry)

/** Valid names of feeds that exist, without duplicates or entries a hide-in-all-feeds already covers; newest kept. */
internal fun cleanHidden(entries: List<Hidden>, feeds: List<Feed>): List<Hidden> {
    val ids = feeds.mapTo(HashSet()) { it.id }
    val valid = entries.mapNotNull { h ->
        val name = h.source.trim().take(MAX_SOURCE)
        if (name.isEmpty() || (h.feed != null && h.feed !in ids)) null else Hidden(name, h.feed)
    }
    val everywhere = valid.filter { it.feed == null }.mapTo(HashSet()) { it.source.lowercase() }
    val seen = HashSet<Pair<String, String?>>()
    return valid.filter { (it.feed == null || it.source.lowercase() !in everywhere) && seen.add(it.source.lowercase() to it.feed) }
        .takeLast(MAX_HIDDEN)
}

internal fun hiddenFrom(raw: Any?): List<Hidden> = (raw as? List<*>).orEmpty().mapNotNull { e ->
    val o = e as? Map<*, *> ?: return@mapNotNull null
    Hidden(o["source"] as? String ?: return@mapNotNull null, o["feed"] as? String)
}

internal fun Hidden.toMap(): Map<String, Any?> = buildMap {
    put("source", source)
    feed?.let { put("feed", it) }
}
