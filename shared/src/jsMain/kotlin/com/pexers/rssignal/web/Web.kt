package com.pexers.rssignal.web

import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.REGIONS
import com.pexers.rssignal.core.WINDOWS
import com.pexers.rssignal.core.fromJs
import com.pexers.rssignal.core.fromLink
import com.pexers.rssignal.core.isProxyUrl
import com.pexers.rssignal.core.merge
import com.pexers.rssignal.core.newKey
import com.pexers.rssignal.core.normalize
import com.pexers.rssignal.core.normalizeFeed
import com.pexers.rssignal.core.region
import com.pexers.rssignal.core.titled
import com.pexers.rssignal.core.toJs
import com.pexers.rssignal.core.toMap
import com.pexers.rssignal.core.window

// The API of web/core/rssignal.mjs. The web app passes plain objects shaped like rssignal.json.

@JsExport
fun regions(): dynamic = toJs(REGIONS.map { mapOf("id" to it.id, "label" to it.label) })

@JsExport
fun windows(): dynamic = toJs(WINDOWS.map { mapOf("id" to it.id, "label" to it.label) })

@JsExport
fun regionLabel(id: String?): String = region(id).label

@JsExport
fun windowLabel(id: String?): String = window(id).label

@JsExport
fun regionForLanguage(language: String): String = com.pexers.rssignal.core.regionForLanguage(language).id

@JsExport
fun feedUrl(feed: dynamic): String = normalizeFeed(fromJs(feed))?.source.orEmpty()

@JsExport
fun feedPage(feed: dynamic): String = normalizeFeed(fromJs(feed))?.page.orEmpty()

/** Feed fields for pasted text, or null. */
@JsExport
fun feedFromLink(text: String): dynamic = fromLink(text)?.let { toJs(it.toMap()) }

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
