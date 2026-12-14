package com.pexers.rssignal.core

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal actual fun parseJson(text: String): Any? = unwrap(JSONTokener(text).nextValue())

internal actual fun writeJson(value: Any?): String = wrap(value).toString()

private fun unwrap(value: Any?): Any? = when (value) {
    is JSONObject -> value.keys().asSequence().associateWith { unwrap(value.opt(it)) }
    is JSONArray -> List(value.length()) { unwrap(value.opt(it)) }
    JSONObject.NULL -> null
    else -> value
}

private fun wrap(value: Any?): Any = when (value) {
    is Map<*, *> -> JSONObject().apply { value.forEach { (k, v) -> put(k as String, wrap(v)) } }
    is List<*> -> JSONArray().apply { value.forEach { put(wrap(it)) } }
    null -> JSONObject.NULL
    else -> value
}
