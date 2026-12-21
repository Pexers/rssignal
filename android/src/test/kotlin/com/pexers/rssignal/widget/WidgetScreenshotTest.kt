package com.pexers.rssignal.widget

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.material3.ColorProviders
import com.pexers.rssignal.R
import com.pexers.rssignal.core.Config as CoreConfig
import com.pexers.rssignal.core.SORT_DATE
import com.pexers.rssignal.core.Topic
import com.pexers.rssignal.data.Headlines
import com.pexers.rssignal.data.Item
import com.pexers.rssignal.ui.DarkColors
import com.pexers.rssignal.ui.LightColors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the sample widget into build/screenshots/:
 * widget-preview-{light,dark}.webp is the picker preview before Android 15 (res/drawable-nodpi),
 * widget-{light,dark}.png puts it on a wallpaper for the README and store listing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h640dp-xxhdpi")
class WidgetScreenshotTest {
    @Test
    fun light() = render("light", intArrayOf(0xFFFFD9C4.toInt(), 0xFFCAD5FF.toInt()), intArrayOf(0xFFFF7A3D.toInt(), 0xFF8F7BFF.toInt(), 0xFF4CC9B8.toInt()))

    @Test
    @Config(qualifiers = "+night")
    fun dark() = render("dark", intArrayOf(0xFF0B1026.toInt(), 0xFF1C0F2E.toInt()), intArrayOf(0xFFFF5A1F.toInt(), 0xFF3557FF.toInt(), 0xFFB0307A.toInt()))

    @Test
    fun allAccentsRenderLight() {
        for (accent in WidgetAccent.entries) renderWidget(accent)
    }

    @Test
    @Config(qualifiers = "+night")
    fun allAccentsRenderDark() {
        for (accent in WidgetAccent.entries) renderWidget(accent)
    }

    @Test
    @Config(qualifiers = "+night")
    fun switchingFeedsClearsAccentTintFromInactivePageDotsOnReapplyDark() = assertPageDotsReapply(expectedAlphaRange = 0x30..0x4A)

    @Test
    fun switchingFeedsClearsAccentTintFromInactivePageDotsOnReapplyLight() = assertPageDotsReapply(expectedAlphaRange = 0x28..0x40)

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private fun assertPageDotsReapply(expectedAlphaRange: IntRange) {
        val context: Context = RuntimeEnvironment.getApplication()
        val size = DpSize(360.dp, 560.dp)
        val feeds = List(4) { i -> Topic("f$i", "Feed ${i + 1}", "topic $i", sort = SORT_DATE) }
        val config = CoreConfig(feeds = feeds)
        val headlines = Headlines(
            listOf(Item("Headline", "https://example.com/1", "Wire", System.currentTimeMillis() - 60_000L)),
            fetched = System.currentTimeMillis() - 60_000L,
        )
        val colors = ColorProviders(light = LightColors, dark = DarkColors)
        val composer = GlanceRemoteViews()

        fun composeAt(activeIndex: Int) = runBlocking {
            composer.compose(context, size) {
                GlanceTheme(colors = colors) {
                    Content(config, feeds[activeIndex], activeIndex, headlines, emptySet(), refreshing = false, accent = WidgetAccent.ORANGE)
                }
            }.remoteViews
        }

        val density = context.resources.displayMetrics.density
        val width = (size.width.value * density).toInt()
        val height = (size.height.value * density).toInt()
        val host = AppWidgetHostView(context)
        val root = composeAt(0).apply(context, host)
        host.addView(root)
        // Step across every feed reusing the inflated view hierarchy via reapply(), mirroring AppWidgetHostView.
        for (step in listOf(1, 2, 3)) composeAt(step).reapply(context, root)

        host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, width, height)

        val dotHeight = (6 * density).toInt()
        val inactiveWidth = (6 * density).toInt()
        val activeWidth = (18 * density).toInt()
        val allImages = mutableListOf<ImageView>()
        fun collect(v: View) {
            if (v is ImageView) allImages.add(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
        }
        collect(root)
        val dotViews = allImages.filter { iv ->
            iv.height in (dotHeight - 1)..(dotHeight + 1) &&
                (iv.width in (inactiveWidth - 1)..(inactiveWidth + 1) || iv.width in (activeWidth - 1)..(activeWidth + 1)) &&
                iv.drawable != null
        }
        assertEquals("Expected 4 pager dots, found ${dotViews.size}", 4, dotViews.size)

        val expectedAccent = ContextCompat.getColor(context, WidgetAccent.ORANGE.colorRes)
        val expectedInactive = ContextCompat.getColor(context, R.color.widget_dot_inactive)
        for ((index, iv) in dotViews.withIndex()) {
            val bmp = Bitmap.createBitmap(iv.width, iv.height, Bitmap.Config.ARGB_8888)
            iv.draw(Canvas(bmp))
            val center = bmp.getPixel(iv.width / 2, iv.height / 2)
            val alpha = Color.alpha(center)
            if (index == 3) {
                assertEquals("Active dot should have accent color", expectedAccent, center)
            } else {
                assertTrue("Inactive dot $index should keep expected translucency (alpha=$alpha)", alpha in expectedAlphaRange)
                // Premultiplied alpha rounding at ~20% alpha can shift unpremultiplied channels by up to ±5; orange leak shifts R by >200.
                assertTrue(
                    "Inactive dot $index leaked accent tint (rgb=#${(center and 0x00FFFFFF).toString(16)})",
                    kotlin.math.abs(Color.red(center) - Color.red(expectedInactive)) <= 6 &&
                        kotlin.math.abs(Color.green(center) - Color.green(expectedInactive)) <= 6 &&
                        kotlin.math.abs(Color.blue(center) - Color.blue(expectedInactive)) <= 6,
                )
            }
            bmp.recycle()
        }
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private fun renderWidget(accent: WidgetAccent): Bitmap {
        val context: Context = RuntimeEnvironment.getApplication()
        val size = DpSize(360.dp, 560.dp)
        val views = runBlocking { GlanceRemoteViews().compose(context, size) { Sample(accent) }.remoteViews }

        val density = context.resources.displayMetrics.density
        val width = (size.width.value * density).toInt()
        val height = (size.height.value * density).toInt()
        // Lists only get their adapter inside a launcher's AppWidgetHostView.
        val host = AppWidgetHostView(context)
        host.addView(views.apply(context, host))
        host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, width, height)
        val widget = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        host.draw(Canvas(widget))
        assertTrue("widget rendered nothing for $accent", (0 until width step 8).any { widget.getPixel(it, height / 2) != 0 })
        return widget
    }

    private fun render(name: String, base: IntArray, glow: IntArray) {
        val context: Context = RuntimeEnvironment.getApplication()
        val density = context.resources.displayMetrics.density
        val widget = renderWidget(WidgetAccent.ORANGE)
        saveWebp(widget, "widget-preview-$name")

        val margin = (28 * density).toInt()
        val shot = Bitmap.createBitmap(widget.width + 2 * margin, widget.height + 2 * margin, Bitmap.Config.ARGB_8888)
        Canvas(shot).apply {
            wallpaper(this, shot.width.toFloat(), shot.height.toFloat(), base, glow)
            drawBitmap(widget, margin.toFloat(), margin.toFloat(), null)
        }
        save(shot, "widget-$name")
    }

    /** Soft colour blobs, so the glass has something to show through. */
    private fun wallpaper(canvas: Canvas, w: Float, h: Float, base: IntArray, glow: IntArray) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, w, h, base[0], base[1], Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        listOf(Triple(0.15f, 0.2f, glow[0]), Triple(0.9f, 0.85f, glow[1]), Triple(0.75f, 0.15f, glow[2])).forEach { (x, y, color) ->
            paint.shader = RadialGradient(x * w, y * h, 0.6f * w, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, paint)
        }
    }

    private fun save(bitmap: Bitmap, name: String) {
        val out = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Suppress("DEPRECATION")
    private fun saveWebp(bitmap: Bitmap, name: String) {
        val out = File("build/screenshots/$name.webp").apply { parentFile!!.mkdirs() }
        // Picker thumbnails render at ~180dp (Android <= 14 only); 540x840 stays crisp at a fraction of the APK size.
        val scaled = Bitmap.createScaledBitmap(bitmap, bitmap.width / 2, bitmap.height / 2, true)
        val format = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        out.outputStream().use { scaled.compress(format, 85, it) }
        scaled.recycle()
    }
}
