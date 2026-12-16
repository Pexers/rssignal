package com.pexers.rssignal.widget

import androidx.annotation.ColorRes
import androidx.annotation.LayoutRes
import com.pexers.rssignal.R

/**
 * Accent color for the home screen widget's signal elements (live dot, source pill, active page indicator).
 * Stored per device in [com.pexers.rssignal.data.Store].
 */
enum class WidgetAccent(
    val id: String,
    val label: String,
    @ColorRes val colorRes: Int,
    @ColorRes val textColorRes: Int,
    @LayoutRes val liveDotLayout: Int,
) {
    ORANGE("orange", "Orange", R.color.widget_accent_orange, R.color.widget_accent_orange_text, R.layout.widget_live_dot),
    ROSE("rose", "Rose", R.color.widget_accent_rose, R.color.widget_accent_rose_text, R.layout.widget_live_dot_rose),
    PURPLE("purple", "Violet", R.color.widget_accent_purple, R.color.widget_accent_purple_text, R.layout.widget_live_dot_purple),
    BLUE("blue", "Blue", R.color.widget_accent_blue, R.color.widget_accent_blue_text, R.layout.widget_live_dot_blue),
    TEAL("teal", "Teal", R.color.widget_accent_teal, R.color.widget_accent_teal_text, R.layout.widget_live_dot_teal),
    GREEN("green", "Green", R.color.widget_accent_green, R.color.widget_accent_green_text, R.layout.widget_live_dot_green),
    AMBER("amber", "Gold", R.color.widget_accent_amber, R.color.widget_accent_amber_text, R.layout.widget_live_dot_amber),
    MONO("mono", "Graphite", R.color.widget_accent_mono, R.color.widget_accent_mono_text, R.layout.widget_live_dot_mono);

    companion object {
        fun fromId(id: String?): WidgetAccent = entries.firstOrNull { it.id == id } ?: ORANGE
    }
}
