package com.pexers.rssignal.data

import android.util.Xml
import androidx.core.text.HtmlCompat
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException
import java.io.InputStream
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class Item(val title: String, val link: String, val source: String, val time: Long)

data class Parsed(val title: String, val items: List<Item>)

/** Streams RSS 2.0, RSS 1.0 (RDF) and Atom into the same shape as the web app and the proxy, newest first. */
object FeedParser {
    private val ROOTS = setOf("rss", "feed", "RDF")
    private val DATES = listOf("pubDate", "published", "updated", "date")
    private val HTTP = Regex("^https?://", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("\\s+")

    fun parse(input: InputStream, encoding: String? = null): Parsed? = try {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(input, encoding)
        read(p)
    } catch (_: XmlPullParserException) {
        null
    } catch (_: IOException) {
        null
    }

    private fun read(p: XmlPullParser): Parsed? {
        if (p.nextTag() != XmlPullParser.START_TAG || p.name !in ROOTS) return null
        var title = ""
        val items = ArrayList<Item>()
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType != XmlPullParser.START_TAG) continue
            when (p.name) {
                "item", "entry" -> readItem(p)?.let(items::add)
                // rss > channel > title, feed > title; deeper titles belong to images and the like.
                "title" -> if (title.isEmpty() && p.depth <= 3) title = text(p)
            }
        }
        items.sortByDescending { it.time }
        return Parsed(title, items)
    }

    private fun readItem(p: XmlPullParser): Item? {
        val depth = p.depth
        var title = ""
        var source = ""
        var linkText = ""
        var guid = ""
        var alternate = ""
        var anyHref = ""
        val dates = HashMap<String, String>()
        while (!(p.next() == XmlPullParser.END_TAG && p.depth == depth)) {
            if (p.eventType != XmlPullParser.START_TAG || p.depth != depth + 1) continue
            when (val name = p.name) {
                "title" -> title = text(p)
                "source" -> source = text(p)
                "guid" -> guid = text(p)
                "link" -> {
                    val href = p.getAttributeValue(null, "href")
                    if (href.isNullOrEmpty()) {
                        linkText = text(p)
                    } else {
                        val rel = p.getAttributeValue(null, "rel")
                        if (alternate.isEmpty() && (rel == null || rel == "alternate")) alternate = href
                        if (anyHref.isEmpty()) anyHref = href
                    }
                }
                in DATES -> dates.putIfAbsent(name, text(p))
            }
        }
        if (source.isNotEmpty() && title.endsWith(" - $source")) title = title.dropLast(source.length + 3)
        val link = alternate.ifEmpty { anyHref }.ifEmpty { linkText }.ifEmpty { guid }.trim()
        if (title.isEmpty() || !HTTP.containsMatchIn(link)) return null
        return Item(title, link, source, parseDate(DATES.firstNotNullOfOrNull(dates::get)))
    }

    /** The element's text, with any escaped HTML (common in titles) reduced to plain text. */
    private fun text(p: XmlPullParser): String {
        val depth = p.depth
        val raw = StringBuilder()
        while (!(p.next() == XmlPullParser.END_TAG && p.depth == depth)) {
            if (p.eventType == XmlPullParser.TEXT) raw.append(p.text)
        }
        val plain = if (raw.contains('<') || raw.contains('&')) {
            HtmlCompat.fromHtml(raw.toString(), HtmlCompat.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "")
        } else {
            raw
        }
        return plain.replace(SPACES, " ").trim()
    }

    /** RFC 822 (RSS) or ISO 8601 (Atom) to epoch millis, or 0. */
    internal fun parseDate(text: String?): Long {
        val s = text?.trim().orEmpty()
        if (s.isEmpty()) return 0
        return runCatching { ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }
            .getOrDefault(0)
    }
}
