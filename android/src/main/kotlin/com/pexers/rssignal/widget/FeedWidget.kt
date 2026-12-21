package com.pexers.rssignal.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.itemsIndexed
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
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
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.pexers.rssignal.R
import com.pexers.rssignal.app
import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.Feed
import com.pexers.rssignal.core.SORT_DATE
import com.pexers.rssignal.core.Topic
import com.pexers.rssignal.core.visible
import com.pexers.rssignal.data.Headlines
import com.pexers.rssignal.data.Item
import com.pexers.rssignal.data.RefreshWorker
import com.pexers.rssignal.ui.DarkColors
import com.pexers.rssignal.ui.HeadlineMenuActivity
import com.pexers.rssignal.ui.LightColors
import com.pexers.rssignal.ui.MainActivity
import com.pexers.rssignal.ui.ReadActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private val MENU_FEED = ActionParameters.Key<String>(HeadlineMenuActivity.EXTRA_FEED)
private val MENU_SOURCE = ActionParameters.Key<String>(HeadlineMenuActivity.EXTRA_SOURCE)
private val MENU_LINK = ActionParameters.Key<String>(HeadlineMenuActivity.EXTRA_LINK)
private val MENU_TITLE = ActionParameters.Key<String>(HeadlineMenuActivity.EXTRA_TITLE)
private val COLORS = ColorProviders(light = LightColors, dark = DarkColors)

/** One feed's headlines. Each widget remembers its own feed. */
class FeedWidget : GlanceAppWidget() {
    // Selection lives in Store (in-memory map + async SharedPreferences) to avoid DataStore disk I/O on every tap.
    override val stateDefinition: GlanceStateDefinition<*>? = null

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = context.app.store
        val sync = context.app.sync
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val selected = store.selectedFeed(widgetId)
        val feeds = store.config.value.feeds
        val current = feeds.firstOrNull { it.id == selected } ?: feeds.firstOrNull()
        if (current != null && !store.isHeadlinesCached(current.id)) {
            withContext(Dispatchers.IO) { store.headlines(current.id) }
        }
        if (!store.allHeadlinesCached()) {
            context.app.scope.launch(Dispatchers.IO) { store.preloadHeadlines() }
        }
        provideContent {
            val config by store.config.collectAsState()
            val version by store.version.collectAsState()
            val pending by sync.pending.collectAsState()
            val read by store.read.collectAsState()
            val widgetAccent by store.widgetAccent.collectAsState()
            val refreshing = pending > 0
            // Freeze displayed data during a refresh so mid-sync updates don't re-inflate and reset the spinner.
            var snapshot by remember { mutableStateOf(Triple(config, version, read)) }
            if (!refreshing) snapshot = Triple(config, version, read)
            val (shownConfig, shownVersion, shownRead) = snapshot
            val activeId = store.selectedFeed(widgetId)
            val index = shownConfig.feeds.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
            val feed = shownConfig.feeds.getOrNull(index)
            val headlines = remember(feed?.id, shownVersion) { feed?.let { store.headlines(it.id) } }
            val readSet = remember(shownRead) { shownRead.toSet() }
            GlanceTheme(colors = COLORS) {
                Content(shownConfig, feed, index, headlines, readSet, refreshing, widgetAccent)
            }
        }
    }

    /** What the widget picker shows on Android 15+. Older versions show @drawable/widget_preview, a render of [Sample]. */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { Sample() }
    }

    companion object {
        fun hasWidgets(context: Context): Boolean =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, FeedWidgetReceiver::class.java)).isNotEmpty()

        /** Skips Glance DataStore lookup when no widgets are pinned. */
        suspend fun updateAllIfPresent(context: Context) {
            if (hasWidgets(context)) FeedWidget().updateAll(context)
        }
    }
}

/**
 * Short-lived RemoteViews cache per widget for instant feed switching on Android 12L+ (API > 31).
 * On API > 31, Glance embeds LazyColumn items directly inside RemoteViews rather than GlanceRemoteViewsService's
 * shared per-widget InMemoryStore, making composed RemoteViews self-contained and safe to push again directly.
 */
internal object WidgetRenderCache {
    internal const val TTL_MS = 60_000L

    data class Snapshot(
        val config: Config,
        val version: Int,
        val read: List<String>,
        val accent: WidgetAccent,
        val nightMode: Int,
        val is24Hour: Boolean,
        val localeTag: String,
        val minW: Int,
        val minH: Int,
        val maxW: Int,
        val maxH: Int,
    )

    private data class WidgetBucket(
        val snapshot: Snapshot,
        val views: ConcurrentHashMap<String, Entry>,
    )

    private data class Entry(val views: RemoteViews, val createdAt: Long)

    private val buckets = ConcurrentHashMap<Int, WidgetBucket>()

    fun snapshot(context: Context, options: Bundle): Snapshot {
        val store = context.app.store
        return Snapshot(
            config = store.config.value,
            version = store.version.value,
            read = store.read.value,
            accent = store.widgetAccent.value,
            nightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK,
            is24Hour = DateFormat.is24HourFormat(context),
            localeTag = Locale.getDefault().toLanguageTag(),
            minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
            minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
            maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH),
            maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
        )
    }

    fun get(widgetId: Int, feedId: String, snapshot: Snapshot, now: Long = System.currentTimeMillis()): RemoteViews? {
        val bucket = buckets[widgetId] ?: return null
        if (bucket.snapshot != snapshot) {
            buckets.remove(widgetId, bucket)
            return null
        }
        val entry = bucket.views[feedId] ?: return null
        if (now - entry.createdAt >= TTL_MS) {
            bucket.views.remove(feedId, entry)
            return null
        }
        return entry.views
    }

    fun put(widgetId: Int, feedId: String, snapshot: Snapshot, views: RemoteViews, now: Long = System.currentTimeMillis()) {
        val bucket = buckets.compute(widgetId) { _, existing ->
            if (existing != null && existing.snapshot == snapshot) existing
            else WidgetBucket(snapshot, ConcurrentHashMap())
        }!!
        bucket.views[feedId] = Entry(views, now)
    }

    fun clear(widgetId: Int) {
        buckets.remove(widgetId)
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
        RefreshWorker.ensureScheduled(context)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        RefreshWorker.ensureScheduled(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        RefreshWorker.cancel(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val store = context.app.store
        for (id in appWidgetIds) {
            store.removeWidgetSelection(id)
            WidgetRenderCache.clear(id)
        }
    }
}

class PrevFeedAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        stepFeed(context, glanceId, -1)
}

class NextFeedAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        stepFeed(context, glanceId, 1)
}

private suspend fun stepFeed(context: Context, glanceId: GlanceId, delta: Int) {
    val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
    val store = context.app.store
    if (!store.stepSelectedFeed(widgetId, delta)) return
    val targetFeedId = store.selectedFeed(widgetId) ?: return
    val manager = AppWidgetManager.getInstance(context)
    val options = manager.getAppWidgetOptions(widgetId)
    val pendingBefore = context.app.sync.pending.value
    val snapshot = WidgetRenderCache.snapshot(context, options)
    val canCache = Build.VERSION.SDK_INT > Build.VERSION_CODES.S && pendingBefore == 0

    if (canCache) {
        WidgetRenderCache.get(widgetId, targetFeedId, snapshot)?.let { cached ->
            manager.updateAppWidget(widgetId, cached)
            return
        }
    }

    // Compose directly in-process to skip WorkManager SessionWorker cold-start latency and warm double-recomposition.
    val views = runCatching { FeedWidget().compose(context, glanceId, options = options) }.getOrNull()
    if (views != null) {
        val currentSnapshot = WidgetRenderCache.snapshot(context, options)
        val pendingNow = context.app.sync.pending.value
        val stillFresh = currentSnapshot == snapshot && pendingNow == pendingBefore
        if (canCache && stillFresh) {
            WidgetRenderCache.put(widgetId, targetFeedId, snapshot, views)
        }
        // Drop stale frames if the user tapped again or a sync finished while compose() was running.
        if (store.selectedFeed(widgetId) == targetFeedId) {
            if (stillFresh) manager.updateAppWidget(widgetId, views) else FeedWidget().update(context, glanceId)
        }
    } else {
        FeedWidget().update(context, glanceId)
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        RefreshWorker.now(context)
    }
}

@Composable
internal fun Content(
    config: Config,
    feed: Feed?,
    activeIndex: Int,
    headlines: Headlines?,
    read: Set<String>,
    refreshing: Boolean,
    accent: WidgetAccent = WidgetAccent.ORANGE,
) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val updated = headlines?.fetched?.takeIf { it > 0 }?.let { formatUpdatedTime(context, it, now) }
    val all = headlines?.items.orEmpty()
    val items = remember(config, feed?.id, headlines) {
        if (feed != null && all.isNotEmpty()) config.visible(feed.id, all, Item::source, Item::link, Item::time) else emptyList()
    }
    val showPager = config.feeds.size > 1
    val accentTint = ColorFilter.tint(ColorProvider(accent.colorRes))
    val accentText = ColorProvider(accent.textColorRes)
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(26.dp)
            .background(ImageProvider(R.drawable.widget_glass)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            GlanceModifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 2.dp),
        ) {
            // Editorial header: full-width feed title + updated time on left, refresh pill alone on right.
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    GlanceModifier.defaultWeight().cornerRadius(14.dp)
                        .clickable(actionStartActivity<MainActivity>())
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(GlanceModifier.padding(top = 1.dp), contentAlignment = Alignment.Center) {
                            LiveDot(accent)
                        }
                        Spacer(GlanceModifier.width(8.dp))
                        Text(
                            feed?.name ?: "RSSignal",
                            style = TextStyle(GlanceTheme.colors.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                    }
                    if (updated != null) {
                        Text(
                            updated,
                            GlanceModifier.padding(start = 24.dp, top = 2.dp),
                            style = TextStyle(GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                            maxLines = 1,
                        )
                    }
                }
                if (feed != null) {
                    Spacer(GlanceModifier.width(8.dp))
                    Box(
                        GlanceModifier.size(48.dp).background(ImageProvider(R.drawable.glass_pill)).cornerRadius(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (refreshing) {
                            AndroidRemoteViews(RemoteViews(LocalContext.current.packageName, R.layout.widget_refreshing))
                        } else {
                            IconButton(R.drawable.ic_refresh, "Refresh", actionRunCallback<RefreshAction>(), width = 48.dp)
                        }
                    }
                }
            }
            Spacer(GlanceModifier.height(8.dp))
            Box(GlanceModifier.fillMaxWidth().height(1.dp).background(ImageProvider(R.drawable.glass_hairline))) {}
            Spacer(GlanceModifier.height(8.dp))
            Box(GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(16.dp)) {
                when {
                    feed == null -> Message("Open RSSignal to add a topic or feed.", actionStartActivity<MainActivity>(), showPager)
                    all.isEmpty() && headlines?.error != null -> Message(headlines.error, actionRunCallback<RefreshAction>(), showPager)
                    all.isEmpty() && (headlines == null || headlines.fetched == 0L) -> Message("Loading headlines…", actionRunCallback<RefreshAction>(), showPager)
                    all.isEmpty() -> Message("No headlines right now.", actionRunCallback<RefreshAction>(), showPager)
                    items.isEmpty() -> Message("Every headline here is from a source you hid.", actionStartActivity<MainActivity>(), showPager)
                    else -> LazyColumn(GlanceModifier.fillMaxSize()) {
                        itemsIndexed(items, itemId = { idx, pair -> stableItemId(pair.first.link, idx) }) { _, (item, source) ->
                            Box(GlanceModifier.fillMaxWidth().padding(bottom = 8.dp)) {
                                Headline(item, source, feed.id, item.link in read, now, accentTint, accentText)
                            }
                        }
                        item { Spacer(GlanceModifier.height(if (showPager) 80.dp else 12.dp)) }
                    }
                }
            }
        }
        if (showPager) {
            FeedPager(config.feeds.size, activeIndex, accentTint, accentText)
        }
    }
}

/** Centered thumb-friendly feed switcher capsule overlaid in a translucent bottom bar over the feed. */
@Composable
private fun FeedPager(feedCount: Int, activeIndex: Int, accentTint: ColorFilter, accentText: ColorProvider) {
    Row(
        GlanceModifier.fillMaxWidth()
            .background(ImageProvider(R.drawable.widget_pager_bar))
            .padding(top = 18.dp, bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            GlanceModifier.background(ImageProvider(R.drawable.pager_pill)).cornerRadius(26.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(R.drawable.ic_prev, "Previous feed", actionRunCallback<PrevFeedAction>(), width = 62.dp, height = 52.dp, iconSize = 28.dp)
            PageDots(feedCount, activeIndex, accentTint, accentText)
            IconButton(R.drawable.ic_next, "Next feed", actionRunCallback<NextFeedAction>(), width = 62.dp, height = 52.dp, iconSize = 28.dp)
        }
    }
}

@Composable
private fun PageDots(feedCount: Int, activeIndex: Int, accentTint: ColorFilter, accentText: ColorProvider) {
    val inactiveTint = ColorFilter.tint(ColorProvider(R.color.widget_dot_inactive))
    Row(GlanceModifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (feedCount <= 6) {
            for (i in 0 until feedCount) {
                if (i > 0) Spacer(GlanceModifier.width(5.dp))
                val active = i == activeIndex
                // Always apply a tint so RemoteViews.reapply() overwrites any previous active dot's ColorFilter.
                Box(
                    GlanceModifier
                        .width(if (active) 18.dp else 6.dp)
                        .height(6.dp)
                        .background(
                            ImageProvider(if (active) R.drawable.dot_active else R.drawable.dot_inactive),
                            colorFilter = if (active) accentTint else inactiveTint,
                        ),
                ) {}
            }
        } else {
            Text(
                "${activeIndex + 1}/$feedCount",
                GlanceModifier.padding(horizontal = 4.dp),
                style = TextStyle(accentText, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LiveDot(accent: WidgetAccent) {
    val context = LocalContext.current
    AndroidRemoteViews(RemoteViews(context.packageName, accent.liveDotLayout))
}

@Composable
private fun IconButton(
    icon: Int,
    description: String,
    onClick: Action,
    width: Dp = 48.dp,
    height: Dp = 48.dp,
    iconSize: Dp = 24.dp,
) {
    Box(
        GlanceModifier.width(width).height(height).cornerRadius(height / 2).clickable(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            ImageProvider(icon),
            description,
            GlanceModifier.size(iconSize),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onBackground),
        )
    }
}

@Composable
private fun Message(text: String, onClick: Action, showPager: Boolean) {
    Box(
        GlanceModifier.fillMaxSize().padding(bottom = if (showPager) 76.dp else 12.dp),
    ) {
        Box(
            GlanceModifier.fillMaxSize().background(ImageProvider(R.drawable.glass_chip)).cornerRadius(16.dp).clickable(onClick).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = TextStyle(GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp, textAlign = TextAlign.Center))
        }
    }
}

/**
 * A headline opens its article through [ReadActivity], which marks it read: a small check at the bottom right.
 * Its ⋮ button opens [HeadlineMenuActivity] with share, copy, read-state and hide-source actions.
 */
@Composable
private fun Headline(item: Item, source: String, feedId: String, read: Boolean, now: Long, accentTint: ColorFilter, accentText: ColorProvider) {
    val context = LocalContext.current
    val time = item.time.takeIf { it > 0 }?.let { relativeTime(it, now) }
    val menu = actionStartActivity<HeadlineMenuActivity>(
        actionParametersOf(
            MENU_FEED to feedId,
            MENU_SOURCE to source,
            MENU_LINK to item.link,
            MENU_TITLE to item.title,
        ),
    )
    // Two rows sharing a 48dp right column so ⋮ stays a full touch target aligned above the read check.
    Column(
        GlanceModifier.fillMaxWidth().background(ImageProvider(R.drawable.glass_chip)).cornerRadius(16.dp)
            .clickable(actionStartActivity(Intent(context, ReadActivity::class.java).setData(item.link.toUri())))
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.title,
                GlanceModifier.defaultWeight(),
                style = TextStyle(GlanceTheme.colors.onBackground, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                maxLines = 3,
            )
            Slot(height = 48.dp, modifier = GlanceModifier.cornerRadius(24.dp).clickable(menu)) {
                Image(
                    ImageProvider(R.drawable.ic_more),
                    "More options",
                    GlanceModifier.size(22.dp),
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
                )
            }
        }
        if (source.isNotEmpty() || time != null || read) {
            Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                    if (source.isNotEmpty()) {
                        Box(
                            GlanceModifier.background(ImageProvider(R.drawable.glass_source_pill), colorFilter = accentTint)
                                .cornerRadius(100.dp)
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(
                                source,
                                style = TextStyle(accentText, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                                maxLines = 1,
                            )
                        }
                    } else if (time != null) {
                        Box(GlanceModifier.size(6.dp).background(ImageProvider(R.drawable.dot_active), colorFilter = accentTint)) {}
                    }
                    if (time != null) {
                        Text(
                            time,
                            GlanceModifier.padding(start = 8.dp),
                            style = TextStyle(GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                            maxLines = 1,
                        )
                    }
                }
                Slot(height = 24.dp) {
                    if (read) Image(ImageProvider(R.drawable.ic_read), "Read", GlanceModifier.size(18.dp))
                }
            }
        }
    }
}

/** Shared right-hand column so ⋮ (48dp touch target) aligns directly above the read checkmark. */
@Composable
private fun Slot(height: Dp, modifier: GlanceModifier = GlanceModifier, content: @Composable () -> Unit) {
    Spacer(GlanceModifier.width(4.dp))
    Box(modifier.width(48.dp).height(height), contentAlignment = Alignment.Center) { content() }
}

// Glance reserves negative itemIds in [Long.MIN_VALUE, ReservedItemIdRangeEnd]; keep IDs non-negative.
private fun stableItemId(link: String, index: Int): Long =
    ((link.hashCode().toLong() and 0x7FFF_FFFFL) shl 16) or (index.toLong() and 0xFFFFL)

/** Formats the widget header timestamp as an absolute time so it never freezes on "Just now". */
internal fun formatUpdatedTime(context: Context, fetched: Long, now: Long = System.currentTimeMillis()): String {
    val time = DateFormat.getTimeFormat(context).format(Date(fetched))
    val calFetched = Calendar.getInstance().apply { timeInMillis = fetched }
    val calNow = Calendar.getInstance().apply { timeInMillis = now }
    val sameYear = calFetched.get(Calendar.YEAR) == calNow.get(Calendar.YEAR)
    val sameDay = sameYear && calFetched.get(Calendar.DAY_OF_YEAR) == calNow.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return "Updated $time"
    val calYesterday = (calNow.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val isYesterday = calFetched.get(Calendar.YEAR) == calYesterday.get(Calendar.YEAR) &&
        calFetched.get(Calendar.DAY_OF_YEAR) == calYesterday.get(Calendar.DAY_OF_YEAR)
    if (isYesterday) return "Updated Yesterday, $time"
    val date = DateUtils.formatDateTime(context, fetched, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    return "Updated $date"
}

private fun relativeTime(time: Long, now: Long): String {
    if (now - time < DateUtils.MINUTE_IN_MILLIS) return "Just now"
    return DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
}

/** Made-up headlines for the widget picker and the README screenshots (WidgetScreenshotTest). */
@Composable
internal fun Sample(accent: WidgetAccent = WidgetAccent.ORANGE) {
    val now = System.currentTimeMillis()
    val minute = DateUtils.MINUTE_IN_MILLIS
    val items = listOf(
        Item("Solar generation sets new seasonal record across Europe", "https://example.com/1", "Energy Desk", now - 12 * minute),
        Item("Grid-scale battery storage costs drop to record low", "https://example.com/2", "The Daily Planet", now - 47 * minute),
        Item("Cities expand urban tree cover to cool summer streets", "https://example.com/3", "Metro Wire", now - 2 * 60 * minute),
        Item("Offshore wind projects add capacity along Atlantic coast", "https://example.com/4", "Ocean Journal", now - 5 * 60 * minute),
        Item("Heat pumps overtake gas boilers in home heating sales", "https://example.com/5", "Climate Wire", now - 8 * 60 * minute),
    )
    val feed = Topic("sample", "Climate Change", "climate change", sort = SORT_DATE)
    GlanceTheme(colors = COLORS) {
        val config = Config(feeds = listOf(feed, feed.copy(id = "two"), feed.copy(id = "three")))
        Content(config, feed, activeIndex = 0, Headlines(items, now - 2 * minute), read = setOf(items[1].link), refreshing = false, accent = accent)
    }
}
