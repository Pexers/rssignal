package com.pexers.rssignal.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
    fun topicLinksBuildAndParse() {
        val newest = Topic("a", "Stocks", "stocks", "en-US", SORT_DATE)
        assertEquals("https://www.google.com/search?q=stocks&tbm=nws&tbs=sbd:1", newest.page)
        val relevance = Topic("b", "Stock Market", "stock market", "pt-PT", SORT_RELEVANCE)
        assertEquals("https://www.google.com/search?q=stock%20market&tbm=nws", relevance.page)

        fun topic(text: String) = (fromLink(text) as Topic).let { listOf(it.query, it.lang, it.sort) }
        assertEquals(listOf("climate change", "en-US", SORT_RELEVANCE), topic("https://www.google.com/search?&q=climate+change&tbm=nws"))
        assertEquals(listOf("futebol", "pt-PT", SORT_DATE), topic("https://www.google.pt/search?q=futebol&tbm=nws&tbs=sbd:1,qdr:w&hl=pt-PT"))
        assertEquals(listOf("futebol", "pt-BR", SORT_DATE), topic("https://news.google.com/rss/search?q=futebol+when:1d&hl=pt-BR&gl=BR&ceid=BR:pt-419"))
        assertEquals(listOf("stocks", "en-US", SORT_DATE), topic(newest.page))
        val link = fromLink(" https://Feeds.BBCI.co.uk/news/world/rss.xml ") as Link
        assertEquals("https://feeds.bbci.co.uk/news/world/rss.xml", link.url)
        assertEquals("feeds.bbci.co.uk", link.name)
        assertNull(fromLink("climate change"))
        assertNull(fromLink("javascript:alert(1)"))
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
            {"id":"BAD ID","type":"topic","query":"ok","sort":"bogus","when":"2y"}]}""",
        )
        val feed = c.feeds.single() as Topic
        assertTrue(Regex("^[a-z0-9]{8}$").matches(feed.id))
        assertEquals(listOf(DEFAULT_LANGUAGE, SORT_DATE), listOf(feed.lang, feed.sort))
        assertEquals(0, c.updated)
        assertEquals(Settings(50, 60), c.settings)
        assertTrue(assertFailsWith<ConfigException> { parseConfig("""{"version":5,"feeds":[]}""") }.message!!.contains("newer version"))
        assertEquals(4, parseConfig("""{"version":1,"feeds":[]}""").toMap()["version"])
        val v3 = parseConfig("""{"version":3,"feeds":[{"type":"topic","query":"a","region":"PT","language":"pt-150"},{"type":"topic","query":"b","region":"PT","language":"en"}]}""")
        assertEquals(listOf("pt-PT", "en-US"), v3.feeds.map { (it as Topic).lang })
        assertEquals(DEFAULT_LANGUAGE, language("unknown").id)
        assertEquals(listOf("es-419", "zh-Hans", DEFAULT_LANGUAGE, DEFAULT_LANGUAGE), listOf("es-MX", "zh-TW", "ko-KR", null).map(::defaultLanguage))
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

        val sameFeed = Link("mine", "HN", "https://hnrss.org/frontpage")
        val sameTopicDifferentCase = Topic("mine2", "Climate Change", "  CLIMATE   Change ", "en-US", SORT_DATE)
        val local = Config(
            feeds = listOf(sameFeed, sameTopicDifferentCase),
            hidden = listOf(Hidden("nytimes.com", "mine"), Hidden("reuters"), Hidden("bbc.co.uk", "mine2")),
        ).touched()
        val deduped = merge(local, base, true)
        assertEquals(base.feeds.map { it.id }, deduped.config.feeds.map { it.id })
        assertEquals(base.hidden + Hidden("nytimes.com", "hackern3ws") + Hidden("bbc.co.uk", "c1im4te"), deduped.config.hidden)
    }

    @Test
    fun hiddenSourcesAreMatchedByNameOrSiteAndCleaned() {
        val hn = "hackern3ws"
        assertEquals(listOf("Reuters", "github.com", "example.com"),
            sourceNames(listOf(" Reuters ", "", ""), listOf("https://news.google.com/x", "https://github.com/a", "https://www.example.com/b")))
        assertEquals(listOf("", ""), sourceNames(listOf("", ""), listOf("https://blog.dev/a", "https://blog.dev/b")))

        assertTrue(base.isHidden("c1im4te", "REUTERS"))
        assertTrue(base.isHidden(hn, "GitHub.com") && !base.isHidden("c1im4te", "github.com") && !base.isHidden(hn, ""))
        val items = listOf("https://github.com/a", "https://example.com/b", "https://github.com/c")
        assertEquals(listOf("https://example.com/b" to "example.com"), base.visible(hn, items, { "" }, { it }))
        assertEquals(2, base.copy(settings = Settings(maxItems = 2)).visible("c1im4te", items, { "" }, { it }).size)

        val everywhere = base.hide(" GITHUB.com ")
        assertEquals(listOf(Hidden("Reuters"), Hidden("GITHUB.com")), everywhere.hidden)
        assertEquals(everywhere, everywhere.hide("github.com", hn))
        assertEquals(base, base.hide("Reuters", hn).hide(" ").hide("X", "nofeed"))
        assertEquals(listOf(Hidden("github.com", hn)), base.unhide(Hidden("Reuters")).hidden)
        assertEquals(base.hidden.take(1), parseConfig(base.copy(feeds = base.feeds.take(2)).encode()).hidden)
        assertEquals(base.hidden.take(1), base.copy(feeds = base.feeds.take(2)).touched().hidden)
    }

    @Test
    fun sortOrderAndInputParsing() {
        val items = listOf(
            Triple("older", "https://a.com/1", 100L),
            Triple("newest", "https://b.com/2", 200L),
            Triple("undated", "https://d.com/4", 0L),
        )
        // Topic with sort = date (and RSS links) sort newest-first; sort = relevance preserves feed order.
        assertEquals(
            listOf("newest", "older", "undated"),
            base.visible("c1im4te", items, { "" }, { it.second }, { it.third }).map { it.first.first },
        )
        assertEquals(
            listOf("newest", "older", "undated"),
            base.visible("hackern3ws", items, { "" }, { it.second }, { it.third }).map { it.first.first },
        )
        assertEquals(
            listOf("older", "newest", "undated"),
            base.visible("st0ckmkt", items, { "" }, { it.second }, { it.third }).map { it.first.first },
        )

        fun rss(text: String) = feedFromInput(text, false, DEFAULT_LANGUAGE, SORT_DATE) as Link?
        assertNull(feedFromInput("", true, DEFAULT_LANGUAGE, SORT_DATE))
        for (bad in listOf("https://", "https://hnrss", "https://hnrss.", "www.", "ftp://example.com/rss", "climate change")) assertNull(rss(bad), bad)
        assertEquals("Climate Change", feedFromInput("climate change", true, "en-US", SORT_DATE)!!.name)
        val ptTopic = feedFromInput("node.js", true, "pt-PT", SORT_RELEVANCE) as Topic
        assertEquals(listOf("node.js", "pt-PT", SORT_RELEVANCE), listOf(ptTopic.query, ptTopic.lang, ptTopic.sort))
        val bare = rss("hnrss.org/frontpage")!!
        assertEquals(listOf("https://hnrss.org/frontpage", "hnrss.org"), listOf(bare.url, bare.name))
        assertEquals("https://www.google.com/search?q=x&tbm=nws", rss("https://www.google.com/search?q=x&tbm=nws")!!.url)
    }

    @Test
    fun semVerComparesReleaseTagsAndSkipsDevBuilds() {
        assertTrue(isNewerVersion("1.0.0", "v1.0.1"))
        assertTrue(isNewerVersion("1.0.9", "v1.1.0"))
        assertTrue(isNewerVersion("1.9.9", "v2.0.0"))
        assertFalse(isNewerVersion("1.2.0", "v1.2.0"))
        assertFalse(isNewerVersion("1.2.1", "v1.2.0"))
        assertFalse(isNewerVersion("0.0.0-dev", "v1.0.0"))
        assertNull(parseSemVer("invalid"))
    }
}
