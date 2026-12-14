package com.pexers.rssignal.core

import kotlin.time.Clock
import kotlin.time.Instant

fun isoTime(millis: Long): String =
    Instant.fromEpochMilliseconds(millis).toString().let { if ('.' in it) it else it.dropLast(1) + ".000Z" }

fun parseTime(text: String?): Long =
    text?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() } ?: 0

fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
