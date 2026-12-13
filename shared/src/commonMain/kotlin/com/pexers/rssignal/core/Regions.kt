package com.pexers.rssignal.core

/** A Google News edition. hl/gl/ceid must match what news.google.com uses, or results fall back to US English. */
class Region(val id: String, val label: String, val hl: String, val gl: String, val ceid: String)

class Window(val id: String, val label: String)

val REGIONS = listOf(
    Region("en-US", "English · United States", "en-US", "US", "US:en"),
    Region("en-GB", "English · United Kingdom", "en-GB", "GB", "GB:en"),
    Region("pt-PT", "Português · Portugal", "pt-PT", "PT", "PT:pt-150"),
    Region("pt-BR", "Português · Brasil", "pt-BR", "BR", "BR:pt-419"),
    Region("es-ES", "Español · España", "es", "ES", "ES:es"),
    Region("es-419", "Español · Latinoamérica", "es-419", "MX", "MX:es-419"),
    Region("fr-FR", "Français · France", "fr", "FR", "FR:fr"),
    Region("de-DE", "Deutsch · Deutschland", "de", "DE", "DE:de"),
    Region("it-IT", "Italiano · Italia", "it", "IT", "IT:it"),
    Region("nl-NL", "Nederlands · Nederland", "nl", "NL", "NL:nl"),
)

val WINDOWS = listOf(
    Window("", "Any time"),
    Window("1h", "Past hour"),
    Window("1d", "Past day"),
    Window("7d", "Past week"),
    Window("30d", "Past month"),
)

fun region(id: String?): Region = REGIONS.firstOrNull { it.id == id } ?: REGIONS[0]

fun window(id: String?): Window = WINDOWS.firstOrNull { it.id == id } ?: WINDOWS[0]

/** The best edition for a device language such as "pt-PT" or "fr". */
fun regionForLanguage(language: String): Region {
    val lang = language.lowercase()
    val base = lang.substringBefore('-')
    return REGIONS.firstOrNull { it.id.lowercase() == lang }
        ?: REGIONS.firstOrNull { it.id.startsWith(base) }
        ?: REGIONS[0]
}

internal fun regionFrom(hl: String?, gl: String?): Region {
    val lang = hl.orEmpty().lowercase()
    val country = gl.orEmpty().uppercase()
    return REGIONS.firstOrNull { it.hl.lowercase() == lang && (country.isEmpty() || it.gl == country) }
        ?: REGIONS.firstOrNull { it.id.lowercase() == lang }
        ?: REGIONS.firstOrNull { country.isNotEmpty() && it.gl == country }
        ?: REGIONS.firstOrNull { lang.isNotEmpty() && it.hl.substringBefore('-') == lang.substringBefore('-') }
        ?: REGIONS[0]
}
