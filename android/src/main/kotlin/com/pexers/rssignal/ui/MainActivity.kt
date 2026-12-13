package com.pexers.rssignal.ui

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.Identity
import com.pexers.rssignal.R
import com.pexers.rssignal.app
import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.Feed
import com.pexers.rssignal.core.Link
import com.pexers.rssignal.core.MAX_ITEMS
import com.pexers.rssignal.core.REFRESH_MINUTES
import com.pexers.rssignal.core.Settings
import com.pexers.rssignal.core.Topic
import com.pexers.rssignal.core.region
import com.pexers.rssignal.core.window
import com.pexers.rssignal.data.Drive
import com.pexers.rssignal.data.RefreshWorker
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) shared = sharedLink(intent)
        setContent {
            RSSignalTheme {
                Editor(shared) { shared = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shared = sharedLink(intent)
    }

    /** Picks up changes made on other devices. */
    override fun onStart() {
        super.onStart()
        app.sync.launch()
    }

    private fun sharedLink(intent: Intent): String? =
        intent.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT)
            ?.let { URL.find(it)?.value ?: it.trim() }

    private companion object {
        val URL = Regex("""https?://\S+""")
    }
}

/** The feed being edited: null when closed, a null feed when adding. */
private class Editing(val feed: Feed?, val text: String)

@Composable
private fun Editor(shared: String?, onSharedHandled: () -> Unit) {
    val app = LocalContext.current.app
    val config by app.store.config.collectAsState()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf<String?>(null) }

    fun edit(change: (Config) -> Config) {
        app.store.edit(change)
        app.sync.launch()
    }

    EditorScreen(
        config = config,
        onAdd = { adding = "" },
        onSelectFeed = { editing = it.id },
        onSettingsChange = { s -> edit { it.copy(settings = s) }; RefreshWorker.reschedule(app) },
        driveCard = { DriveCard() },
    )

    val currentIndex = editing?.let { id -> config.feeds.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
    val current = currentIndex?.let { config.feeds[it] }
    val dialog = when {
        current != null -> Editing(current, if (current is Topic) current.query else (current as Link).url)
        adding != null -> Editing(null, adding.orEmpty())
        shared != null -> Editing(null, shared)
        else -> null
    }
    if (dialog != null) {
        val close = { editing = null; adding = null; onSharedHandled() }
        key(dialog.feed?.id, dialog.text) {
        FeedDialog(
            feed = dialog.feed,
            initialText = dialog.text,
            canMoveUp = (currentIndex ?: 0) > 0,
            canMoveDown = currentIndex != null && currentIndex < config.feeds.lastIndex,
            onSave = { saved ->
                edit { c -> c.copy(feeds = if (dialog.feed == null) c.feeds + saved else c.feeds.map { if (it.id == saved.id) saved else it }) }
                close()
            },
            onDelete = dialog.feed?.let { f -> { edit { c -> c.copy(feeds = c.feeds.filter { it.id != f.id }) }; close() } },
            onMove = dialog.feed?.let { f ->
                { delta: Int ->
                    edit { c ->
                        val i = c.feeds.indexOfFirst { it.id == f.id }
                        val j = i + delta
                        if (i < 0 || j !in c.feeds.indices) c else c.copy(feeds = c.feeds.toMutableList().apply { add(j, removeAt(i)) })
                    }
                }
            },
            onDismiss = close,
        )
        }
    }
}

@Composable
private fun EditorScreen(
    config: Config,
    onAdd: () -> Unit,
    onSelectFeed: (Feed) -> Unit,
    onSettingsChange: (Settings) -> Unit,
    driveCard: @Composable () -> Unit,
) {
    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(painterResource(R.drawable.ic_add), null) },
                text = { Text("Add feed") },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Header() }
            if (config.feeds.isEmpty()) {
                item { Hint("Add a topic to follow the latest news, or paste a news feed link. Then add the RSSignal widget to your home screen.") }
            } else {
                item { FeedsCard(config.feeds, onSelectFeed) }
            }
            item { driveCard() }
            item { SettingsCard(config, onSettingsChange) }
        }
    }
}

@Composable
private fun Header() {
    Row(Modifier.padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_mark), null, Modifier.size(34.dp))
        Spacer(Modifier.width(10.dp))
        Text("RS", style = MaterialTheme.typography.headlineSmall)
        Text("Signal", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun FeedsCard(feeds: List<Feed>, onSelect: (Feed) -> Unit) {
    Card(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.fillMaxWidth()) {
            feeds.forEachIndexed { index, feed ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FeedRow(feed) { onSelect(feed) }
            }
        }
    }
}

@Composable
private fun DriveCard() {
    val context = LocalContext.current
    val app = context.app
    val store = app.store
    store.version.collectAsState().value
    val scope = rememberCoroutineScope()
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    fun connected() {
        error = null
        store.driveConnected = true
        app.sync.launch(force = true)
    }

    val approve = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val granted = runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(r.data) }.isSuccess
        if (granted) connected() else error = "Google Drive permission was not allowed."
    }

    val status = when {
        !store.driveConnected -> "Keep the same feeds on all your devices. RSSignal only saves one private file in your Drive and can’t see your other files."
        store.syncError != null -> store.syncError!!
        store.lastSync > 0 -> "Synced ${DateUtils.getRelativeTimeSpanString(store.lastSync)}."
        else -> "Syncing…"
    }
    DriveSection(
        connected = store.driveConnected,
        hasError = store.syncError != null,
        message = error ?: status,
        onConnect = {
            scope.launch {
                val result = runCatching { Drive.authorize(context) }.getOrElse { error = "Couldn’t reach Google. Try again."; return@launch }
                val pending = result.pendingIntent
                if (result.hasResolution() && pending != null) approve.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                else connected()
            }
        },
        onSyncNow = { app.sync.launch(force = true) },
        onDisconnect = {
            store.driveConnected = false
            store.synced = false
            store.driveFileId = null
            store.syncError = null
            store.changed()
        },
    )
}

@Composable
private fun DriveSection(
    connected: Boolean,
    hasError: Boolean,
    message: String,
    onConnect: () -> Unit,
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Section {
        Text("Google Drive sync", style = MaterialTheme.typography.titleMedium)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!connected || hasError) {
                Button(onClick = onConnect) { Text(if (connected) "Sign in again" else "Connect") }
            }
            if (connected) {
                OutlinedButton(onClick = onSyncNow) { Text("Sync now") }
                TextButton(onClick = onDisconnect) { Text("Disconnect") }
            }
        }
    }
}

@Composable
private fun FeedRow(feed: Feed, onClick: () -> Unit) {
    val detail = when (feed) {
        is Topic -> listOf("Google News", region(feed.region).label, window(feed.window).label).joinToString(" · ")
        is Link -> feed.url.substringAfter("://")
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp)) {
        Text(feed.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SettingsCard(config: Config, onChange: (Settings) -> Unit) {
    val settings = config.settings
    Section {
        Text("Widget", style = MaterialTheme.typography.titleMedium)
        Choice("Headlines per feed", MAX_ITEMS, settings.maxItems, { "$it" }) { onChange(settings.copy(maxItems = it)) }
        Choice("Update every", REFRESH_MINUTES, settings.refreshMinutes, { if (it < 60) "$it min" else "${it / 60} h" }) {
            onChange(settings.copy(refreshMinutes = it))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choice(title: String, options: List<Int>, selected: Int, label: (Int) -> String, onSelect: (Int) -> Unit) {
    Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (o in options) FilterChip(selected = selected == o, onClick = { onSelect(o) }, label = { Text(label(o)) })
    }
}

@Composable
private fun Section(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Preview(name = "Main Light", showSystemUi = true)
@Preview(name = "Main Dark", showSystemUi = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun EditorScreenPreview() {
    val sample = Config(
        feeds = listOf(
            Topic("1", "Artificial Intelligence", "artificial intelligence", "us", "1d"),
            Link("2", "Hacker News", "https://hnrss.org/frontpage"),
        ),
        settings = Settings(maxItems = 20, refreshMinutes = 60),
    )
    RSSignalTheme {
        EditorScreen(
            config = sample,
            onAdd = {},
            onSelectFeed = {},
            onSettingsChange = {},
            driveCard = {
                DriveSection(
                    connected = true,
                    hasError = false,
                    message = "Synced 5 minutes ago.",
                    onConnect = {},
                    onSyncNow = {},
                    onDisconnect = {},
                )
            },
        )
    }
}
