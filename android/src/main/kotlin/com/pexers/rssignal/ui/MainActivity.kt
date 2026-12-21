package com.pexers.rssignal.ui

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.pexers.rssignal.BuildConfig
import com.pexers.rssignal.R
import com.pexers.rssignal.app
import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.DEFAULT_LANGUAGE
import com.pexers.rssignal.core.Feed
import com.pexers.rssignal.core.Hidden
import com.pexers.rssignal.core.Link
import com.pexers.rssignal.core.MAX_ITEMS
import com.pexers.rssignal.core.REFRESH_MINUTES
import com.pexers.rssignal.core.SORT_DATE
import com.pexers.rssignal.core.SORT_RELEVANCE
import com.pexers.rssignal.core.Settings
import com.pexers.rssignal.core.Topic
import com.pexers.rssignal.core.language
import com.pexers.rssignal.core.sort
import com.pexers.rssignal.core.unhide
import com.pexers.rssignal.data.Drive
import com.pexers.rssignal.data.DrivePolicy
import com.pexers.rssignal.data.RefreshWorker
import com.pexers.rssignal.data.Sync
import com.pexers.rssignal.update.AppUpdater
import com.pexers.rssignal.update.ReleaseUpdate
import com.pexers.rssignal.widget.FeedWidget
import com.pexers.rssignal.widget.FeedWidgetReceiver
import com.pexers.rssignal.widget.WidgetAccent
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableColumn
import java.io.File

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf<String?>(null)
    private var restored = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        restored = savedInstanceState != null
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

    /** Picks up changes made on other devices whenever the app is opened, skipping configuration changes. */
    override fun onStart() {
        super.onStart()
        if (restored) {
            restored = false
            return
        }
        app.sync.launch(drive = DrivePolicy.NOW)
    }

    /** Flushes pending debounced edits right away when leaving the app (offline failures retry via WorkManager). */
    override fun onStop() {
        super.onStop()
        app.sync.flushPending()
    }

    private fun sharedLink(intent: Intent): String? =
        intent.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT)
            ?.let { URL.find(it)?.value ?: it.trim() }

    private companion object {
        val URL = Regex("""https?://\S+""")
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The feed being edited: null when closed, a null feed when adding. */
private class Editing(val feed: Feed?, val text: String)

@Composable
private fun Editor(shared: String?, onSharedHandled: () -> Unit) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val app = context.app
    val store = app.store
    val updater = app.updater
    val config by store.config.collectAsState()
    val widgetAccent by store.widgetAccent.collectAsState()
    val driveSyncing by app.sync.driveSyncing.collectAsState()
    store.version.collectAsState().value
    val scope = rememberCoroutineScope()

    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf<String?>(null) }
    var showDrive by rememberSaveable { mutableStateOf(false) }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showWidgetHelp by rememberSaveable { mutableStateOf(false) }
    var driveError by rememberSaveable { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    var availableUpdate by remember { mutableStateOf<ReleaseUpdate?>(null) }
    var updateDialogOpen by remember { mutableStateOf(false) }
    var updateChecking by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var updateStatusError by remember { mutableStateOf(false) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableFloatStateOf(0f) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var pendingApkInstall by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(Unit) {
        val now = System.currentTimeMillis()
        if (now - store.lastUpdateCheck >= AppUpdater.AUTO_CHECK_INTERVAL_MS) {
            store.lastUpdateCheck = now
            runCatching { updater.checkForUpdate() }.getOrNull()?.let { release ->
                availableUpdate = release
            }
        }
    }

    val installPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val apk = pendingApkInstall
        if (apk != null && AppUpdater.canInstallPackages(context)) {
            pendingApkInstall = null
            context.startActivity(AppUpdater.installIntent(context, apk))
        }
    }

    fun triggerApkInstall(apkFile: File) {
        if (AppUpdater.canInstallPackages(context)) {
            context.startActivity(AppUpdater.installIntent(context, apkFile))
        } else {
            pendingApkInstall = apkFile
            installPermLauncher.launch(AppUpdater.unknownSourcesIntent(context))
        }
    }

    val widgetManager = remember(context) { AppWidgetManager.getInstance(context) }
    val widgetProvider = remember(context) { ComponentName(context, FeedWidgetReceiver::class.java) }
    var hasWidget by remember { mutableStateOf(widgetManager.getAppWidgetIds(widgetProvider).isNotEmpty()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasWidget = widgetManager.getAppWidgetIds(widgetProvider).isNotEmpty()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun addWidget() {
        val pinned = widgetManager.isRequestPinAppWidgetSupported &&
            widgetManager.requestPinAppWidget(widgetProvider, null, null)
        if (!pinned) showWidgetHelp = true
    }

    fun edit(change: (Config) -> Config) {
        store.edit(change)
        app.sync.onLocalEdit()
    }

    fun finishAuth(authResult: AuthorizationResult, launchResolution: ((IntentSenderRequest) -> Unit)?) {
        // AuthorizationResult has no non-deprecated replacement to read the chosen Google account.
        @Suppress("DEPRECATION")
        val account = authResult.toGoogleSignInAccount()?.account?.name
        if (!account.isNullOrBlank()) store.driveAccount = account
        val pending = authResult.pendingIntent
        if (authResult.hasResolution() && pending != null && launchResolution != null) {
            launchResolution(IntentSenderRequest.Builder(pending.intentSender).build())
        } else {
            val token = authResult.accessToken
            if (token != null) {
                driveError = null
                store.driveConnected = true
                store.driveNeedsAuth = false
                store.syncError = null
                store.changed()
                app.sync.launch(force = true, drive = DrivePolicy.NOW, initialToken = token)
            } else {
                driveError = "Couldn’t finish signing in to Google Drive. Please try again."
            }
        }
    }

    val approve = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val client = activity?.let(Identity::getAuthorizationClient) ?: Identity.getAuthorizationClient(context)
        if (r.data != null) {
            runCatching { client.getAuthorizationResultFromIntent(r.data) }
                .onSuccess { finishAuth(it, launchResolution = null) }
                .onFailure { driveError = Drive.authError(it) }
        } else {
            driveError = if (r.resultCode == Activity.RESULT_CANCELED) {
                "Google Drive sign-in was canceled."
            } else {
                "Couldn’t sign in to Google Drive. Please try again."
            }
        }
    }

    val driveDialogError = driveError ?: store.syncError.takeIf { store.driveConnected }
    val hasDriveError = driveDialogError != null

    EditorScreen(
        config = config,
        hasWidget = hasWidget,
        refreshing = refreshing,
        driveConnected = store.driveConnected,
        driveSyncing = store.driveConnected && (driveSyncing || refreshing),
        driveHasError = hasDriveError,
        availableUpdate = availableUpdate,
        onRefresh = {
            if (!refreshing) {
                refreshing = true
                driveError = null
                scope.launch {
                    try {
                        app.sync.run(force = true, drive = DrivePolicy.NOW)
                    } finally {
                        refreshing = false
                    }
                }
            }
        },
        onAdd = { adding = "" },
        onAddWidget = ::addWidget,
        onOpenUpdate = {
            updateError = null
            updateDialogOpen = true
        },
        onSelectFeed = { editing = it.id },
        onMoveFeed = { from, to -> edit { c -> c.copy(feeds = c.feeds.toMutableList().apply { add(to, removeAt(from)) }) } },
        onOpenDrive = { showDrive = true },
        onOpenHidden = { showHidden = true },
        onOpenSettings = {
            updateStatus = null
            updateStatusError = false
            showSettings = true
        },
    )

    if (showDrive) {
        DriveDialog(
            connected = store.driveConnected,
            syncing = store.driveConnected && driveSyncing,
            dirty = store.driveDirty,
            needsAuth = store.driveConnected && store.driveNeedsAuth,
            error = driveDialogError,
            lastSync = store.lastSync,
            onConnect = {
                scope.launch {
                    driveError = null
                    val act = activity ?: run {
                        driveError = "Couldn’t start Google sign-in."
                        return@launch
                    }
                    runCatching { Drive.authorize(act) }
                        .onSuccess { finishAuth(it, launchResolution = approve::launch) }
                        .onFailure { driveError = Drive.authError(it) }
                }
            },
            onDisconnect = {
                driveError = null
                app.sync.cancelPendingPush()
                RefreshWorker.cancelPendingPush(app)
                store.driveConnected = false
                store.driveAccount = null
                store.driveDirty = false
                store.driveNeedsAuth = false
                store.synced = false
                store.driveFileId = null
                store.syncError = null
                store.lastSync = 0
                store.changed()
            },
            onDismiss = {
                if (!store.driveConnected) driveError = null
                showDrive = false
            },
        )
    }

    if (showWidgetHelp) {
        AlertDialog(
            onDismissRequest = { showWidgetHelp = false },
            title = { Text("Add widget to home screen") },
            text = {
                Text(
                    "Long-press an empty space on your home screen, open Widgets, then select RSSignal.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = { TextButton(onClick = { showWidgetHelp = false }) { Text("Got it") } },
        )
    }

    if (showHidden) {
        HiddenSourcesDialog(
            config = config,
            onUnhide = { h -> edit { it.unhide(h) } },
            onDismiss = { showHidden = false },
        )
    }

    if (showSettings) {
        SettingsDialog(
            settings = config.settings,
            widgetAccent = widgetAccent,
            appVersion = BuildConfig.VERSION_NAME,
            checkingUpdates = updateChecking,
            updateStatus = updateStatus,
            updateStatusError = updateStatusError,
            onChange = { s ->
                val intervalChanged = s.refreshMinutes != config.settings.refreshMinutes
                edit { it.copy(settings = s) }
                if (intervalChanged) RefreshWorker.reschedule(app)
            },
            onWidgetAccentChange = { accent ->
                store.setWidgetAccent(accent)
                app.scope.launch { FeedWidget.updateAllIfPresent(app) }
            },
            onCheckUpdates = {
                if (!updateChecking) {
                    updateChecking = true
                    updateStatus = null
                    updateStatusError = false
                    scope.launch {
                        runCatching { updater.checkForUpdate() }
                            .onSuccess { release ->
                                updateChecking = false
                                store.lastUpdateCheck = System.currentTimeMillis()
                                if (release != null) {
                                    availableUpdate = release
                                    updateError = null
                                    showSettings = false
                                    updateDialogOpen = true
                                } else {
                                    updateStatus = "RSSignal is up to date (${BuildConfig.VERSION_NAME})."
                                }
                            }
                            .onFailure { e ->
                                updateChecking = false
                                updateStatus = e.message ?: "Could not check for updates."
                                updateStatusError = true
                            }
                    }
                }
            },
            onDismiss = {
                updateStatus = null
                updateStatusError = false
                showSettings = false
            },
        )
    }

    val upd = availableUpdate
    if (updateDialogOpen && upd != null) {
        UpdateDialog(
            update = upd,
            downloading = updateDownloading,
            progress = updateProgress,
            error = updateError,
            onInstall = {
                updateDownloading = true
                updateProgress = 0f
                updateError = null
                scope.launch {
                    runCatching {
                        updater.downloadAndVerify(upd, File(context.cacheDir, "updates")) { frac -> updateProgress = frac }
                    }.onSuccess { file ->
                        updateDownloading = false
                        updateDialogOpen = false
                        triggerApkInstall(file)
                    }.onFailure { e ->
                        updateDownloading = false
                        updateError = e.message ?: "Update download failed."
                    }
                }
            },
            onDismiss = { updateDialogOpen = false },
        )
    }

    val current = config.feeds.firstOrNull { it.id == editing }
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
                onSave = { saved ->
                    val previous = dialog.feed
                    if (previous != null && previous.source != saved.source) {
                        store.clearHeadlines(saved.id)
                    }
                    edit { c -> c.copy(feeds = if (previous == null) c.feeds + saved else c.feeds.map { if (it.id == saved.id) saved else it }) }
                    close()
                },
                onDelete = dialog.feed?.let { f -> { edit { c -> c.copy(feeds = c.feeds.filter { it.id != f.id }) }; close() } },
                onDismiss = close,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorScreen(
    config: Config,
    hasWidget: Boolean,
    refreshing: Boolean,
    driveConnected: Boolean,
    driveSyncing: Boolean,
    driveHasError: Boolean,
    availableUpdate: ReleaseUpdate?,
    onRefresh: () -> Unit,
    onAdd: () -> Unit,
    onAddWidget: () -> Unit,
    onOpenUpdate: () -> Unit,
    onSelectFeed: (Feed) -> Unit,
    onMoveFeed: (Int, Int) -> Unit,
    onOpenDrive: () -> Unit,
    onOpenHidden: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val pullState = rememberPullToRefreshState()

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Header() },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    actions = {
                        DrivePill(
                            connected = driveConnected,
                            syncing = driveSyncing,
                            hasError = driveHasError,
                            onClick = onOpenDrive,
                        )
                        Spacer(Modifier.width(10.dp))
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(painterResource(R.drawable.ic_more), contentDescription = "More options")
                            }
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false },
                                offset = DpOffset(0.dp, 6.dp),
                                shape = RoundedCornerShape(16.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                tonalElevation = 4.dp,
                                shadowElevation = 6.dp,
                                modifier = Modifier.widthIn(min = 228.dp),
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Add widget", style = MaterialTheme.typography.bodyLarge) },
                                    leadingIcon = {
                                        Icon(
                                            painterResource(R.drawable.ic_widgets),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                                    onClick = { menuOpen = false; onAddWidget() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Settings", style = MaterialTheme.typography.bodyLarge) },
                                    leadingIcon = {
                                        Icon(
                                            painterResource(R.drawable.ic_tune),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                                    onClick = { menuOpen = false; onOpenSettings() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Hidden sources", style = MaterialTheme.typography.bodyLarge) },
                                    leadingIcon = {
                                        Icon(
                                            painterResource(R.drawable.ic_eye_off),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    trailingIcon = if (config.hidden.isNotEmpty()) {
                                        {
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = MaterialTheme.colorScheme.secondaryContainer,
                                            ) {
                                                Text(
                                                    "${config.hidden.size}",
                                                    Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                )
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                                    onClick = { menuOpen = false; onOpenHidden() },
                                )
                            }
                        }
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(painterResource(R.drawable.ic_add), null) },
                text = { Text("Add feed") },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            state = pullState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding()),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (availableUpdate != null) {
                    item {
                        UpdateBanner(tag = availableUpdate.tag, onUpdate = onOpenUpdate)
                        if (hasWidget && config.feeds.isNotEmpty()) Spacer(Modifier.height(4.dp))
                    }
                }
                if (!hasWidget) {
                    item {
                        WidgetPromptCard(onAddWidget)
                        if (config.feeds.isNotEmpty()) Spacer(Modifier.height(8.dp))
                    }
                }
                if (config.feeds.isEmpty()) {
                    item { Hint("Add a topic to follow the latest news, or paste a news feed link.") }
                } else {
                    item {
                        Text(
                            "FEEDS",
                            Modifier.padding(start = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                            letterSpacing = 0.8.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    item { FeedsList(config.feeds, onSelectFeed, onMoveFeed) }
                }
            }
        }
    }
}

@Composable
private fun UpdateBanner(tag: String, onUpdate: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "RSSignal $tag available",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            TextButton(onClick = onUpdate) { Text("Update") }
        }
    }
}

@Composable
private fun WidgetPromptCard(onAddWidget: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_widgets),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f)) {
                Text("Home screen widget", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Read your feeds right from your home screen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(
                onClick = onAddWidget,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text("Add")
            }
        }
    }
}

@Composable
private fun DrivePill(connected: Boolean, syncing: Boolean, hasError: Boolean, onClick: () -> Unit) {
    val okColor = colorResource(R.color.read)
    val iconTint = when {
        syncing -> MaterialTheme.colorScheme.primary
        hasError -> MaterialTheme.colorScheme.error
        connected -> okColor
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when {
        syncing -> "Syncing…"
        hasError -> "Sync error"
        connected -> "Synced"
        else -> "Sync"
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (hasError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (hasError) MaterialTheme.colorScheme.error.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(painterResource(R.drawable.ic_cloud), contentDescription = "Google Drive sync", Modifier.size(16.dp), tint = iconTint)
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_mark), null, Modifier.size(32.dp))
        Spacer(Modifier.width(10.dp))
        Text("RS", style = MaterialTheme.typography.headlineSmall)
        Text("Signal", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    }
}

/** Feeds in widget order. Each feed sits in its own card; drag by its left handle to reorder. */
@Composable
private fun FeedsList(feeds: List<Feed>, onSelect: (Feed) -> Unit, onMove: (Int, Int) -> Unit) {
    val view = LocalView.current
    ReorderableColumn(
        list = feeds,
        onSettle = onMove,
        onMove = { ViewCompat.performHapticFeedback(view, HapticFeedbackConstantsCompat.SEGMENT_FREQUENT_TICK) },
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) { _, feed, dragging ->
        key(feed.id) {
            ReorderableItem {
                val elevation by animateDpAsState(if (dragging) 6.dp else 0.dp, label = "drag")
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = elevation,
                ) {
                    FeedRow(
                        feed = feed,
                        handle = Modifier.draggableHandle(onDragStarted = { ViewCompat.performHapticFeedback(view, HapticFeedbackConstantsCompat.DRAG_START) }),
                        onClick = { onSelect(feed) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DriveDialog(
    connected: Boolean,
    syncing: Boolean,
    dirty: Boolean,
    needsAuth: Boolean,
    error: String?,
    lastSync: Long,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hasError = error != null
    val isSynced = connected && !hasError && !syncing && !dirty && lastSync > 0L
    val okColor = colorResource(R.color.read)
    val statusColor = when {
        hasError -> MaterialTheme.colorScheme.error
        syncing -> MaterialTheme.colorScheme.primary
        isSynced -> okColor
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusLabel = when {
        hasError -> "Sync error"
        syncing -> "Syncing…"
        isSynced -> "Synced"
        connected -> "Not synced"
        else -> "Not connected"
    }
    val detailLabel = if (connected) "Last sync" else "Storage"
    val detailValue = if (connected) formatSyncTime(lastSync) else "This device only"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Google Drive sync") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Sync your feeds across devices. RSSignal only saves one private file in your Drive.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Status", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(8.dp).background(statusColor, CircleShape))
                                Text(
                                    statusLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = statusColor,
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(detailLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                detailValue,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (connected && lastSync > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (error != null) {
                    Text(
                        error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        dismissButton = {
            if (connected && needsAuth) {
                TextButton(onClick = onDisconnect) { Text("Disconnect", color = MaterialTheme.colorScheme.error) }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        confirmButton = {
            when {
                !connected -> TextButton(onClick = onConnect) { Text("Connect") }
                needsAuth -> TextButton(onClick = onConnect) { Text("Sign in") }
                else -> TextButton(onClick = onDisconnect) { Text("Disconnect", color = MaterialTheme.colorScheme.error) }
            }
        },
    )
}

private fun formatSyncTime(lastSync: Long): String {
    if (lastSync <= 0L) return "Not synced yet"
    val now = System.currentTimeMillis()
    if (now - lastSync < DateUtils.MINUTE_IN_MILLIS) return "Just now"
    return DateUtils.getRelativeTimeSpanString(
        lastSync,
        now,
        DateUtils.MINUTE_IN_MILLIS,
        DateUtils.FORMAT_ABBREV_RELATIVE,
    ).toString()
}

@Composable
private fun FeedRow(feed: Feed, handle: Modifier, onClick: () -> Unit) {
    val detail = when (feed) {
        is Topic -> listOf("Google News", language(feed.lang).label, sort(feed.sort).label).joinToString(" · ")
        is Link -> feed.url.substringAfter("://")
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_drag),
            contentDescription = "Drag to reorder",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = handle.size(24.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(feed.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun HiddenSourcesDialog(config: Config, onUnhide: (Hidden) -> Unit, onDismiss: () -> Unit) {
    val names = config.feeds.associate { it.id to it.name }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hidden sources") },
        text = {
            if (config.hidden.isEmpty()) {
                Text(
                    "Nothing hidden. Tap ⋮ on a headline to hide its source.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(config.hidden, key = { "${it.source}|${it.feed.orEmpty()}" }) { h ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(h.source, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    h.feed?.let { "In ${names[it]}" } ?: "In all feeds",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(onClick = { onUnhide(h) }) { Text("Unhide") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun SettingsDialog(
    settings: Settings,
    widgetAccent: WidgetAccent,
    appVersion: String,
    checkingUpdates: Boolean,
    updateStatus: String?,
    updateStatusError: Boolean,
    onChange: (Settings) -> Unit,
    onWidgetAccentChange: (WidgetAccent) -> Unit,
    onCheckUpdates: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Choice("Headlines per feed", MAX_ITEMS, settings.maxItems, { "$it" }) { onChange(settings.copy(maxItems = it)) }
                Choice("Update every", REFRESH_MINUTES, settings.refreshMinutes, { if (it < 60) "$it min" else "${it / 60} h" }) {
                    onChange(settings.copy(refreshMinutes = it))
                }
                WidgetColorPicker(selected = widgetAccent, onSelect = onWidgetAccentChange)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !checkingUpdates, onClick = onCheckUpdates)
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            if (checkingUpdates) "Checking for updates…" else "Check for updates",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "Installed version $appVersion",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_next),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (!updateStatus.isNullOrBlank()) {
                    Text(
                        text = updateStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateStatusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun UpdateDialog(
    update: ReleaseUpdate,
    downloading: Boolean,
    progress: Float,
    error: String?,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = { Text("Update available (${update.tag})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = update.notes.ifBlank { "A newer version of RSSignal is ready to download and install from GitHub Releases." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (downloading) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "Downloading & verifying SHA-256… ${(progress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!error.isNullOrBlank()) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !downloading) { Text("Later") }
        },
        confirmButton = {
            Button(onClick = onInstall, enabled = !downloading) {
                Text("Download & install")
            }
        },
    )
}

private val ORB_RIM_BRUSH = Brush.verticalGradient(
    listOf(Color.White.copy(alpha = 0.50f), Color.White.copy(alpha = 0.08f)),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WidgetColorPicker(selected: WidgetAccent, onSelect: (WidgetAccent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Widget color", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                selected.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colorResource(selected.textColorRes),
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                maxItemsInEachRow = 4,
            ) {
                for (accent in WidgetAccent.entries) {
                    ColorOrb(
                        color = colorResource(accent.colorRes),
                        label = accent.label,
                        selected = selected == accent,
                        onClick = { onSelect(accent) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorOrb(color: Color, label: String, selected: Boolean, onClick: () -> Unit) {
    val brush = remember(color) { orbBrush(color) }
    Box(
        Modifier
            .size(42.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.border(2.dp, color, CircleShape) else Modifier)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics { contentDescription = label }
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .then(if (selected) Modifier.shadow(6.dp, CircleShape, ambientColor = color, spotColor = color) else Modifier)
                .clip(CircleShape)
                .background(brush)
                .border(1.dp, ORB_RIM_BRUSH, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (color.luminance() > 0.50f) Color(0xFF14161C) else Color.White,
                )
            }
        }
    }
}

private fun orbBrush(color: Color): Brush {
    val bright = color.luminance() > 0.50f
    val highlight = lerp(color, Color.White, if (bright) 0.32f else 0.26f)
    val shade = lerp(color, Color.Black, if (bright) 0.10f else 0.14f)
    return Brush.linearGradient(
        colorStops = arrayOf(0f to highlight, 0.52f to color, 1f to shade),
        start = Offset.Zero,
        end = Offset.Infinite,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choice(title: String, options: List<Int>, selected: Int, label: (Int) -> String, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (o in options) FilterChip(selected = selected == o, onClick = { onSelect(o) }, label = { Text(label(o)) })
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Preview(name = "Settings Light", widthDp = 390, heightDp = 640, showBackground = true)
@Preview(name = "Settings Dark", widthDp = 390, heightDp = 640, showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SettingsDialogPreview() {
    RSSignalTheme {
        SettingsDialog(
            settings = Settings(maxItems = 20, refreshMinutes = 60),
            widgetAccent = WidgetAccent.ORANGE,
            appVersion = "1.0.0",
            checkingUpdates = false,
            updateStatus = null,
            updateStatusError = false,
            onChange = {},
            onWidgetAccentChange = {},
            onCheckUpdates = {},
            onDismiss = {},
        )
    }
}

@Preview(name = "Main Light", widthDp = 390, heightDp = 780, showBackground = true)
@Preview(name = "Main Dark", widthDp = 390, heightDp = 780, showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun EditorScreenPreview() {
    val sample = Config(
        feeds = listOf(
            Topic("1", "Climate Change", "climate change", DEFAULT_LANGUAGE, SORT_DATE),
            Topic("2", "World Economy", "world economy", "pt-PT", SORT_RELEVANCE),
            Link("3", "Hacker News", "https://hnrss.org/frontpage"),
        ),
        settings = Settings(maxItems = 20, refreshMinutes = 60),
        hidden = listOf(Hidden("Market Wire"), Hidden("github.com", "3")),
    )
    RSSignalTheme {
        EditorScreen(
            config = sample,
            hasWidget = true,
            refreshing = false,
            driveConnected = true,
            driveSyncing = false,
            driveHasError = false,
            availableUpdate = null,
            onRefresh = {},
            onAdd = {},
            onAddWidget = {},
            onOpenUpdate = {},
            onSelectFeed = {},
            onMoveFeed = { _, _ -> },
            onOpenDrive = {},
            onOpenHidden = {},
            onOpenSettings = {},
        )
    }
}
