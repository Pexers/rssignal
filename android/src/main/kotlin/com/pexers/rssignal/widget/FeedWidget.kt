package com.pexers.rssignal.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.CircularProgressIndicator
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.pexers.rssignal.R
import com.pexers.rssignal.app
import com.pexers.rssignal.core.Feed
import com.pexers.rssignal.core.Topic
import com.pexers.rssignal.data.Headlines
import com.pexers.rssignal.data.Item
import com.pexers.rssignal.data.RefreshWorker
import com.pexers.rssignal.ui.DarkColors
import com.pexers.rssignal.ui.LightColors
import com.pexers.rssignal.ui.MainActivity
import com.pexers.rssignal.ui.PickerActivity

private val SELECTED = stringPreferencesKey("feed")
private val STEP = ActionParameters.Key<Int>("step")
private val WIDGET_ID = ActionParameters.Key<Int>(AppWidgetManager.EXTRA_APPWIDGET_ID)
private val COLORS = ColorProviders(light = LightColors, dark = DarkColors)

/** One feed's headlines. Each widget remembers its own feed. */
class FeedWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = context.app.store
        val sync = context.app.sync
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        provideContent {
            val config by store.config.collectAsState()
            val version by store.version.collectAsState()
            val pending by sync.pending.collectAsState()
            val selected = currentState(SELECTED)
            val feed = config.feeds.firstOrNull { it.id == selected } ?: config.feeds.firstOrNull()
            val headlines = remember(feed?.id, version) { feed?.let { store.headlines(it.id) } }
            GlanceTheme(colors = COLORS) {
                Content(feed, headlines, config.feeds.size > 1, pending > 0, widgetId)
            }
        }
    }

    /** What the widget picker shows on Android 15+. Older versions show @drawable/widget_preview, a render of [Sample]. */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { Sample() }
    }
}

/** Publishes the picker preview. Android rate-limits this, so it runs once per app version. */
suspend fun publishWidgetPreview(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
    val store = context.app.store
    val version = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    if (store.widgetPreviewVersion == version) return
    val result = runCatching { GlanceAppWidgetManager(context).setWidgetPreviews(FeedWidgetReceiver::class) }.getOrNull()
    if (result == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS) store.widgetPreviewVersion = version
}

class FeedWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FeedWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshWorker.schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        RefreshWorker.cancel(context)
    }
}

/** Shows [feedId] on the widget [appWidgetId]. */
suspend fun showFeed(context: Context, appWidgetId: Int, feedId: String) {
    val id = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
    updateAppWidgetState(context, id) { it[SELECTED] = feedId }
    FeedWidget().update(context, id)
}

class StepAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val feeds = context.app.store.config.value.feeds
        if (feeds.isEmpty()) return
        updateAppWidgetState(context, glanceId) { prefs ->
            val i = feeds.indexOfFirst { it.id == prefs[SELECTED] }.coerceAtLeast(0)
            prefs[SELECTED] = feeds[(i + (parameters[STEP] ?: 1)).mod(feeds.size)].id
        }
        FeedWidget().update(context, glanceId)
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        RefreshWorker.now(context)
    }
}

@Composable
private fun Content(feed: Feed?, headlines: Headlines?, canStep: Boolean, refreshing: Boolean, widgetId: Int) {
    Column(
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(26.dp)
            .background(ImageProvider(R.drawable.widget_glass)).padding(10.dp),
    ) {
        Row(GlanceModifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                GlanceModifier.defaultWeight().height(36.dp).cornerRadius(18.dp).padding(horizontal = 6.dp)
                    .clickable(actionStartActivity<PickerActivity>(actionParametersOf(WIDGET_ID to widgetId))),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(ImageProvider(R.drawable.ic_signal), null, GlanceModifier.size(13.dp), colorFilter = ColorFilter.tint(GlanceTheme.colors.primary))
                Spacer(GlanceModifier.width(8.dp))
                Text(
                    feed?.name ?: "RSSignal",
                    style = TextStyle(GlanceTheme.colors.onBackground, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
            if (canStep) {
                Row(GlanceModifier.background(ImageProvider(R.drawable.glass_pill)).cornerRadius(18.dp)) {
                    Icon(R.drawable.ic_prev, "Previous feed", actionRunCallback<StepAction>(actionParametersOf(STEP to -1)))
                    Icon(R.drawable.ic_next, "Next feed", actionRunCallback<StepAction>(actionParametersOf(STEP to 1)))
                }
                Spacer(GlanceModifier.width(6.dp))
            }
            Box(GlanceModifier.background(ImageProvider(R.drawable.glass_pill)).cornerRadius(18.dp)) {
                if (refreshing) {
                    Box(GlanceModifier.size(36.dp).padding(9.dp)) {
                        CircularProgressIndicator(GlanceModifier.fillMaxSize(), color = GlanceTheme.colors.primary)
                    }
                } else {
                    Icon(R.drawable.ic_refresh, "Refresh", actionRunCallback<RefreshAction>())
                }
            }
        }
        val items = headlines?.items.orEmpty()
        when {
            feed == null -> Message("Open RSSignal to add a topic or feed.", actionStartActivity<MainActivity>())
            items.isEmpty() -> Message(headlines?.error ?: "Loading headlines…", actionRunCallback<RefreshAction>())
            else -> LazyColumn(GlanceModifier.fillMaxSize()) {
                items(items, itemId = { it.link.hashCode().toLong() }) {
                    Box(GlanceModifier.fillMaxWidth().padding(bottom = 6.dp)) { Headline(it) }
                }
            }
        }
    }
}

@Composable
private fun Icon(icon: Int, description: String, onClick: Action) {
    Image(
        ImageProvider(icon),
        description,
        GlanceModifier.size(36.dp).cornerRadius(18.dp).clickable(onClick).padding(8.dp),
        colorFilter = ColorFilter.tint(GlanceTheme.colors.onBackground),
    )
}

@Composable
private fun Message(text: String, onClick: Action) {
    Box(
        GlanceModifier.fillMaxSize().background(ImageProvider(R.drawable.glass_chip)).cornerRadius(18.dp).clickable(onClick).padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TextStyle(GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp))
    }
}

@Composable
private fun Headline(item: Item) {
    val time = item.time.takeIf { it > 0 }?.let {
        DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
    }
    Column(
        GlanceModifier.fillMaxWidth().background(ImageProvider(R.drawable.glass_chip)).cornerRadius(18.dp)
            .clickable(actionStartActivity(Intent(Intent.ACTION_VIEW, item.link.toUri())))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(item.title, style = TextStyle(GlanceTheme.colors.onBackground, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 3)
        if (item.source.isNotEmpty() || time != null) {
            Spacer(GlanceModifier.height(3.dp))
            Row {
                if (item.source.isNotEmpty()) {
                    Text(item.source, style = TextStyle(GlanceTheme.colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Medium), maxLines = 1)
                }
                if (time != null) {
                    Text(
                        if (item.source.isNotEmpty()) " · $time" else time,
                        style = TextStyle(GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Made-up headlines for the widget picker and the README screenshots (WidgetScreenshotTest). */
@Composable
internal fun Sample() {
    val now = System.currentTimeMillis()
    val minute = DateUtils.MINUTE_IN_MILLIS
    val items = listOf(
        Item("Open-source model tops new reasoning benchmark", "https://example.com/1", "Tech Ledger", now - 12 * minute),
        Item("Regulators publish first draft of AI safety rules", "https://example.com/2", "The Daily Planet", now - 47 * minute),
        Item("Chipmakers race to meet demand for AI accelerators", "https://example.com/3", "Market Wire", now - 2 * 60 * minute),
        Item("How hospitals are testing AI to read scans faster", "https://example.com/4", "Health Desk", now - 5 * 60 * minute),
    )
    val feed = Topic("sample", "Artificial Intelligence", "artificial intelligence", "en-US", "1d")
    GlanceTheme(colors = COLORS) {
        Content(feed, Headlines(items, now), canStep = true, refreshing = false, widgetId = AppWidgetManager.INVALID_APPWIDGET_ID)
    }
}
