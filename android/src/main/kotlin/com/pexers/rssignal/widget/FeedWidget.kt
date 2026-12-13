package com.pexers.rssignal.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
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
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(20.dp)
            .background(GlanceTheme.colors.background).padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(GlanceModifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (canStep) Icon(R.drawable.ic_prev, "Previous feed", actionRunCallback<StepAction>(actionParametersOf(STEP to -1)))
            Row(
                GlanceModifier.defaultWeight().padding(horizontal = 6.dp, vertical = 6.dp)
                    .clickable(actionStartActivity<PickerActivity>(actionParametersOf(WIDGET_ID to widgetId))),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(GlanceModifier.size(7.dp).cornerRadius(4.dp).background(GlanceTheme.colors.primary)) {}
                Spacer(GlanceModifier.width(7.dp))
                Text(
                    feed?.name ?: "RSSignal",
                    style = TextStyle(GlanceTheme.colors.onBackground, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
            if (canStep) Icon(R.drawable.ic_next, "Next feed", actionRunCallback<StepAction>(actionParametersOf(STEP to 1)))
            if (refreshing) {
                Box(GlanceModifier.size(34.dp).padding(8.dp)) {
                    CircularProgressIndicator(GlanceModifier.fillMaxSize(), color = GlanceTheme.colors.primary)
                }
            } else {
                Icon(R.drawable.ic_refresh, "Refresh", actionRunCallback<RefreshAction>())
            }
        }
        Box(GlanceModifier.fillMaxWidth().height(1.dp).background(GlanceTheme.colors.outline)) {}
        val items = headlines?.items.orEmpty()
        when {
            feed == null -> Message("Open RSSignal to add a topic or feed.", actionStartActivity<MainActivity>())
            items.isEmpty() -> Message(headlines?.error ?: "Loading headlines…", actionRunCallback<RefreshAction>())
            else -> LazyColumn(GlanceModifier.fillMaxSize().padding(top = 4.dp)) {
                items(items, itemId = { it.link.hashCode().toLong() }) { Headline(it) }
            }
        }
    }
}

@Composable
private fun Icon(icon: Int, description: String, onClick: Action) {
    Image(
        ImageProvider(icon),
        description,
        GlanceModifier.size(34.dp).cornerRadius(17.dp).clickable(onClick).padding(7.dp),
        colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
    )
}

@Composable
private fun Message(text: String, onClick: Action) {
    Box(GlanceModifier.fillMaxSize().clickable(onClick).padding(12.dp), contentAlignment = Alignment.Center) {
        Text(text, style = TextStyle(GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp))
    }
}

@Composable
private fun Headline(item: Item) {
    val meta = listOfNotNull(
        item.source.ifEmpty { null },
        item.time.takeIf { it > 0 }?.let {
            DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)
        },
    ).joinToString(" · ")
    Column(
        GlanceModifier.fillMaxWidth().cornerRadius(10.dp)
            .clickable(actionStartActivity(Intent(Intent.ACTION_VIEW, item.link.toUri())))
            .padding(horizontal = 8.dp, vertical = 7.dp),
    ) {
        Text(item.title, style = TextStyle(GlanceTheme.colors.onBackground, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 3)
        if (meta.isNotEmpty()) {
            Spacer(GlanceModifier.height(2.dp))
            Text(meta, style = TextStyle(GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp), maxLines = 1)
        }
    }
}
