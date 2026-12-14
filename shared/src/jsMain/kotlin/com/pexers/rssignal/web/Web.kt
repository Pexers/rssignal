package com.pexers.rssignal.web

import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.FETCH_ITEMS
import com.pexers.rssignal.core.Hidden
import com.pexers.rssignal.core.LANGUAGES
import com.pexers.rssignal.core.MAX_ITEMS
import com.pexers.rssignal.core.REFRESH_MINUTES
import com.pexers.rssignal.core.SORTS
import com.pexers.rssignal.core.defaultLanguage
import com.pexers.rssignal.core.feedFromInput
import com.pexers.rssignal.core.fromJs
import com.pexers.rssignal.core.fromLink
import com.pexers.rssignal.core.hide
import com.pexers.rssignal.core.isProxyUrl
import com.pexers.rssignal.core.isUrlInput
import com.pexers.rssignal.core.language
import com.pexers.rssignal.core.merge
import com.pexers.rssignal.core.newKey
import com.pexers.rssignal.core.normalize
import com.pexers.rssignal.core.normalizeFeed
import com.pexers.rssignal.core.sort
import com.pexers.rssignal.core.titled
import com.pexers.rssignal.core.toJs
import com.pexers.rssignal.core.toMap
import com.pexers.rssignal.core.unhide
import com.pexers.rssignal.core.visible

// The API of web/core/rssignal.mjs. The web app passes plain objects shaped like rssignal.json.

@JsExport
fun languages(): dynamic = toJs(LANGUAGES.map { mapOf("id" to it.id, "label" to it.label) })

@JsExport
fun sorts(): dynamic = toJs(SORTS.map { mapOf("id" to it.id, "label" to it.label) })

@JsExport
fun maxItemOptions(): dynamic = MAX_ITEMS.toTypedArray()

@JsExport
fun refreshOptions(): dynamic = REFRESH_MINUTES.toTypedArray()

@JsExport
fun languageLabel(id: String?): String = language(id).label

@JsExport
fun defaultLanguage(locale: String?): String = com.pexers.rssignal.core.defaultLanguage(locale)

@JsExport
fun sortLabel(id: String?): String = sort(id).label

@JsExport
fun feedUrl(feed: dynamic): String = normalizeFeed(fromJs(feed))?.source.orEmpty()

@JsExport
fun feedPage(feed: dynamic): String = normalizeFeed(fromJs(feed))?.page.orEmpty()

/** Feed fields for pasted text, or null. */
@JsExport
fun feedFromLink(text: String): dynamic = fromLink(text)?.let { toJs(it.toMap()) }

/** True when input is being typed as a URL rather than a search topic. */
@JsExport
fun isUrlInput(text: String): Boolean = com.pexers.rssignal.core.isUrlInput(text)

/** Feed fields for Add/Edit dialog input (a topic when google, else a feed URL), or null when empty or an incomplete URL. */
@JsExport
fun feedFromInput(text: String, google: Boolean, lang: String, sort: String, id: String? = null, name: String = ""): dynamic =
    com.pexers.rssignal.core.feedFromInput(text, google, lang, sort, id, name)?.let { toJs(it.toMap()) }

@JsExport
fun cleanFeed(raw: dynamic): dynamic = normalizeFeed(fromJs(raw))?.let { toJs(it.toMap()) }

/** The feed renamed after its loaded title when it's still named after its address, else the same feed. */
@JsExport
fun titledFeed(raw: dynamic, title: String?): dynamic = normalizeFeed(fromJs(raw))?.titled(title)?.let { toJs(it.toMap()) }

/** Throws an Error with a user-facing message if the config can't be read. */
@JsExport
fun cleanConfig(raw: dynamic): dynamic = toJs(normalize(fromJs(raw)).toMap())

@JsExport
fun emptyConfig(): dynamic = toJs(Config().toMap())

@JsExport
fun touch(config: dynamic): dynamic = toJs(normalize(fromJs(config)).touched().toMap())

/** Returns {config, push}. */
@JsExport
fun mergeConfigs(local: dynamic, remote: dynamic, firstSync: Boolean): dynamic {
    val result = merge(normalize(fromJs(local)), if (remote == null) null else normalize(fromJs(remote)), firstSync)
    return toJs(mapOf("config" to result.config.toMap(), "push" to result.push))
}

@JsExport
fun proxyUrlValid(url: String): Boolean = isProxyUrl(url)

@JsExport
fun proxyKey(): String = newKey()

/** [read] links with [link] first, capped. */
@JsExport
fun addRead(read: Array<String>, link: String): Array<String> = com.pexers.rssignal.core.addRead(read.toList(), link).toTypedArray()

/** [read] links without [link]. */
@JsExport
fun removeRead(read: Array<String>, link: String): Array<String> = com.pexers.rssignal.core.removeRead(read.toList(), link).toTypedArray()

/** Headlines to fetch per feed. */
@JsExport
fun fetchLimit(): Int = FETCH_ITEMS

/** The headlines ({t, l, s, d}) a feed shows, with s set to the source name used for hiding ("" when it can't be hidden). */
@JsExport
fun visibleItems(config: dynamic, feedId: String, items: dynamic): dynamic {
    val list = (items as Array<dynamic>).toList()
    val shown = normalize(fromJs(config)).visible(
        feedId,
        list,
        { (it.s as? String).orEmpty() },
        { (it.l as? String).orEmpty() },
        { (it.d as? Number)?.toLong() ?: 0L },
    )
    return shown.map { (item, name) ->
        val copy = js("Object").assign(js("({})"), item)
        copy.s = name
        copy
    }.toTypedArray()
}

/** Hides a source in one feed, or in all feeds when feedId is null. */
@JsExport
fun hideSource(config: dynamic, source: String, feedId: String?): dynamic = toJs(normalize(fromJs(config)).hide(source, feedId).toMap())

@JsExport
fun unhideSource(config: dynamic, source: String, feedId: String?): dynamic = toJs(normalize(fromJs(config)).unhide(Hidden(source, feedId)).toMap())
