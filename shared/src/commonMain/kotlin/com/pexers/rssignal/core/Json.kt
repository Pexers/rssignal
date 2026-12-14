package com.pexers.rssignal.core

/**
 * JSON through each platform's built-in parser (the browser's JSON, Android's org.json), as plain
 * Kotlin values: Map<String, Any?>, List<Any?>, String, Number, Boolean and null.
 */
internal expect fun parseJson(text: String): Any?

internal expect fun writeJson(value: Any?): String
