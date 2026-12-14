package com.pexers.rssignal.core

/** An absolute http(s) URL, parsed just enough for feed links and Google search links. */
internal class Url private constructor(
    private val scheme: String,
    private val authority: String,
    val path: String,
    private val query: String,
    private val fragment: String,
) {
    val host: String = authority.substringAfterLast('@').substringBefore(':')

    val href: String
        get() = buildString {
            append(scheme).append("://").append(authority).append(path)
            if (query.isNotEmpty()) append('?').append(query)
            if (fragment.isNotEmpty()) append('#').append(fragment)
        }

    fun param(name: String): String? = query.split('&').firstNotNullOfOrNull { pair ->
        if (decodeComponent(pair.substringBefore('=')) == name) decodeComponent(pair.substringAfter('=', "")) else null
    }

    companion object {
        private val PATTERN = Regex("""^(https?)://([^/?#\s]+)([^?#\s]*)(?:\?([^#\s]*))?(?:#(\S*))?$""", RegexOption.IGNORE_CASE)

        fun parse(text: String): Url? {
            val m = PATTERN.find(text.trim()) ?: return null
            val (scheme, authority, path, query, fragment) = m.destructured
            val url = Url(scheme.lowercase(), authority.lowercase(), path.ifEmpty { "/" }, query, fragment)
            return if (url.host.isEmpty()) null else url
        }
    }
}

private const val HEX = "0123456789ABCDEF"

/** Same output as JavaScript's encodeURIComponent. */
internal fun encodeComponent(text: String): String = buildString {
    for (byte in text.encodeToByteArray()) {
        val b = byte.toInt() and 0xFF
        val c = b.toChar()
        if (b < 0x80 && (c.isLetterOrDigit() || c in "-_.!~*'()")) append(c)
        else append('%').append(HEX[b shr 4]).append(HEX[b and 15])
    }
}

/** Decodes a query string component the way URLSearchParams does: '+' is a space, bad escapes stay as they are. */
internal fun decodeComponent(text: String): String {
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        if (isEscape(text, i)) {
            val bytes = ArrayList<Byte>()
            while (isEscape(text, i)) {
                bytes += text.substring(i + 1, i + 3).toInt(16).toByte()
                i += 3
            }
            out.append(bytes.toByteArray().decodeToString())
        } else {
            out.append(if (text[i] == '+') ' ' else text[i])
            i++
        }
    }
    return out.toString()
}

private fun isEscape(text: String, i: Int): Boolean =
    i + 2 < text.length && text[i] == '%' && text[i + 1].isHex() && text[i + 2].isHex()

private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
