package com.pexers.rssignal.widget

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import kotlinx.coroutines.runBlocking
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
