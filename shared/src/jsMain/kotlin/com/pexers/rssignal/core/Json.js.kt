package com.pexers.rssignal.core

internal actual fun parseJson(text: String): Any? = fromJs(JSON.parse(text))

internal actual fun writeJson(value: Any?): String = JSON.stringify(toJs(value))

internal fun fromJs(value: dynamic): Any? = when {
    value == null -> null
    js("Array.isArray(value)") as Boolean -> (value as Array<dynamic>).map { fromJs(it) }
    jsTypeOf(value) == "object" -> {
        val map = LinkedHashMap<String, Any?>()
        for (key in js("Object.keys(value)") as Array<String>) map[key] = fromJs(value[key])
        map
    }
    else -> value
}

internal fun toJs(value: Any?): dynamic = when (value) {
    is Map<*, *> -> {
        val obj: dynamic = js("({})")
        value.forEach { (k, v) -> obj[k as String] = toJs(v) }
        obj
    }
    is List<*> -> value.map { toJs(it) }.toTypedArray()
    else -> value
}
