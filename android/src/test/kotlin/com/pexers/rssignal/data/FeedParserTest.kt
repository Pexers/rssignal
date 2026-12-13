package com.pexers.rssignal.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Same fixtures and expectations as the web and proxy parser tests (test/core.test.js). */
@RunWith(RobolectricTestRunner::class)
class FeedParserTest {
    private fun parse(name: String) = FeedParser.parse(javaClass.classLoader!!.getResourceAsStream(name))!!

    @Test
    fun googleNews() {
        val feed = parse("google-news.xml")
        assertEquals("\"climate change\" - Google News", feed.title)
        assertEquals(
            listOf("Cities & coasts: \"adapt now\" says report", "Global temperatures hit new record", "Café growers face drier seasons – study"),
            feed.items.map { it.title },
        )
        assertEquals("The Daily Planet", feed.items[1].source)
        assertEquals("https://news.google.com/rss/articles/CBMiAAA?oc=5", feed.items[1].link)
        assertEquals(java.time.Instant.parse("2026-12-12T18:05:00Z").toEpochMilli(), feed.items[0].time)
    }

    @Test
    fun atom() {
        val feed = parse("atom.xml")
        assertEquals("Example Blog", feed.title)
        assertEquals(
            listOf("Newest post" to "https://example.com/newest", "First & older post" to "https://example.com/first"),
            feed.items.map { it.title to it.link },
        )
    }

    @Test
    fun notAFeed() {
        assertNull(FeedParser.parse("<html><body>Not a feed</body></html>".byteInputStream()))
        assertNull(FeedParser.parse("not xml".byteInputStream()))
    }
}