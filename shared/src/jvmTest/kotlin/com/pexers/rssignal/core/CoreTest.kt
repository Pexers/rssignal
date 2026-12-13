package com.pexers.rssignal.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreTest {
    private fun fixture(name: String) = File(System.getProperty("fixtures"), name).readText()

    private val base = parseConfig(fixture("config.json"))

    @Test
    fun feedUrlsMatchTheSharedFixtures() {
        for (case in parseJson(fixture("topic-urls.json")) as List<*>) {
            val feed = normalizeFeed((case as Map<*, *>)["feed"])!!
            assertEquals(case["url"], feed.source)
        }
    }

    @Test
    fun topicPageSortsByDateAndRoundTrips() {
        val day = Topic("a", "Technology", "Technology", "en-US", "1d")
        assertEquals("https://www.google.com/search?q=Technology&tbm=nws&tbs=sbd:1,qdr:d&hl=en-US&gl=US", day.page)
        val parsed = fromLink(day.page) as Topic
        assertEquals(listOf("Technology", "en-US", "1d"), listOf(parsed.query, parsed.region, parsed.window))

        val any = Topic("b", "banco de portugal", "banco de portugal", "pt-PT", "")
        assertEquals("https://www.google.com/search?q=banco%20de%20portugal&tbm=nws&tbs=sbd:1&hl=pt-PT&gl=PT", any.page)
    }

    @Test
    fun pastedLinksBecomeTopicsOrFeeds() {
        fun topic(text: String) = (fromLink(text) as Topic).let { listOf(it.query, it.region, it.window) }
        assertEquals(listOf("climate change", "en-US", ""), topic("https://www.google.com/search?&q=climate+change&tbm=nws"))
        assertEquals(listOf("futebol", "pt-PT", "7d"), topic("https://www.google.pt/search?q=futebol&tbm=nws&tbs=sbd:1,qdr:w&hl=pt-PT"))
        assertEquals(listOf("futebol", "pt-BR", "1d"), topic("https://news.google.com/rss/search?q=futebol+when:1d&hl=pt-BR&gl=BR&ceid=BR:pt-419"))
        assertEquals(listOf("São Paulo", "en-US", ""), topic("https://www.google.com/search?q=S%C3%A3o%20Paulo&tbm=nws"))
        val link = fromLink(" https://Feeds.BBCI.co.uk/news/world/rss.xml ") as Link
        assertEquals("https://feeds.bbci.co.uk/news/world/rss.xml", link.url)
        assertEquals("feeds.bbci.co.uk", link.name)
        assertEquals(Link(link.id, "example.com", "https://www.example.com/"), (fromLink("https://www.example.com") as Link).copy(id = link.id))
        assertNull(fromLink("climate change"))
        assertNull(fromLink("javascript:alert(1)"))
    }

    @Test
    fun namesUseTitleCaseAndLinksTakeTheirFeedTitle() {
        assertEquals("Banco de Portugal", feedName(" banco  De portugal "))
        assertEquals("The Lord of the Rings", feedName("the lord of the rings"))
        assertEquals("BBC iPhone News", feedName("BBC iPhone news"))
        assertEquals("\"Climate Change\" OR Weather -sport site:bbc.com", feedName("\"climate change\" OR weather -sport site:bbc.com"))
        assertEquals("Futebol", (fromLink("https://www.google.pt/search?q=futebol&tbm=nws") as Topic).name)

        val link = fromLink("https://hnrss.org/frontpage")!!
        assertEquals("hnrss.org", link.name)
        assertEquals("Hacker News: Front Page", link.titled("Hacker News: Front Page").name)
        assertEquals("Mine", (link as Link).copy(name = "Mine").titled("Hacker News").name)
        assertEquals(link, link.titled(" "))
    }

    @Test
    fun configFixtureSurvivesARoundTrip() {
        assertEquals(parseJson(fixture("config.json")), base.toMap())
        assertEquals(base, parseConfig(base.encode()))
    }

    @Test
    fun invalidFeedsAreDroppedAndNewerVersionsRefused() {
        val c = parseConfig(
            """{"version":1,"updated":"x","settings":{"maxItems":500,"refreshMinutes":45},"feeds":[
            {"type":"topic","query":"  "},
            {"type":"url","url":"ftp://example.com/feed"},
            {"type":"url","url":"javascript:alert(1)"},
            {"id":"BAD ID","type":"topic","query":"ok","region":"xx","when":"2y"}]}""",
        )
        val feed = c.feeds.single() as Topic
        assertTrue(Regex("^[a-z0-9]{8}$").matches(feed.id))
        assertEquals("en-US", feed.region)
        assertEquals("", feed.window)
        assertEquals(0, c.updated)
        assertEquals(Settings(50, 60), c.settings)
        assertTrue(assertFailsWith<ConfigException> { parseConfig("""{"version":2,"feeds":[]}""") }.message!!.contains("newer version"))
        assertFailsWith<ConfigException> { parseConfig("not json") }
    }

    @Test
    fun newestWinsAndAFirstSyncNeverDropsFeeds() {
        val older = base.copy(feeds = base.feeds.take(1))
        val newer = base.touched()
        assertEquals(Merge(newer, true), merge(newer, null, false))
        assertEquals(Merge(newer, false), merge(older, newer, false))
        assertEquals(Merge(newer, true), merge(newer, older, false))
        assertEquals(false, merge(base, base.copy(), false).push)

        val fresh = Config(feeds = listOf(Link("local1", "Local", "https://example.com/feed"), base.feeds[0])).touched()
        val (config, push) = merge(fresh, base, true, now = 0)
        assertTrue(push)
        assertEquals(base.feeds.map { it.id } + "local1", config.feeds.map { it.id })
        assertEquals(base.updated + 1, config.updated)
        assertEquals(Merge(base, false), merge(Config(), base, true))
    }

    @Test
    fun proxyKeysAreLongAlphanumericSecrets() {
        val keys = List(50) { newKey() }
        assertTrue(keys.all { Regex("^[A-Za-z0-9]{32}$").matches(it) })
        assertEquals(50, keys.toSet().size)
        assertTrue(isProxyUrl("https://script.google.com/macros/s/AKfy-cb_1/exec"))
        assertTrue(!isProxyUrl("https://script.google.com/macros/s/AKfy/dev"))
    }

    @Test
    fun timesMatchJavaScriptIsoStrings() {
        assertEquals("1970-01-01T00:00:00.000Z", isoTime(0))
        assertEquals("2026-12-13T00:00:00.500Z", isoTime(parseTime("2026-12-13T00:00:00.5Z")))
        assertEquals(0, parseTime("x"))
        assertEquals(0, parseTime(null))
    }
}
