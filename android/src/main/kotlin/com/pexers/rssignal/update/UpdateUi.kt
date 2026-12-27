package com.pexers.rssignal.update

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.mapNotNull

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

@Composable
fun UpdateEffect(updates: UpdateManager) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by updates.state.collectAsState()

    val installPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        updates.onInstallPermissionResult(AppUpdater.canInstallPackages(context))
    }

    DisposableEffect(lifecycleOwner, updates) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> updates.onAppForeground()
                Lifecycle.Event.ON_RESUME -> updates.onActivityResumed()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.needsInstallPermission) {
        if (state.needsInstallPermission) {
            updates.consumeInstallPermissionRequest()
            installPermLauncher.launch(AppUpdater.unknownSourcesIntent(context))
        }
    }

    // Launch system PackageInstaller confirmation only while RESUMED to satisfy Android 15+ BAL rules.
    LaunchedEffect(lifecycleOwner, updates, activity) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            updates.state.mapNotNull { it.pendingConfirmation }.collect {
                val confirmIntent = updates.consumePendingConfirmation() ?: return@collect
                val host = activity ?: return@collect
                runCatching { host.startActivity(confirmIntent) }
                    .onFailure { updates.onConfirmationLaunchFailed() }
            }
        }
    }

    val available = state.available
    if (state.dialogOpen && available != null) {
        UpdateDialog(
            appName = updates.updater.appName,
            update = available,
            state = state,
            onInstall = updates::startUpdate,
            onDismiss = updates::dismissDialog,
        )
    }
}

@Composable
fun UpdateBanner(
    appName: String,
    tag: String,
    onUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onUpdate,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$appName $tag available",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onUpdate) {
                Text("Update")
            }
        }
    }
}

@Composable
fun UpdateDialog(
    appName: String,
    update: ReleaseUpdate,
    state: UpdateUiState,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sizeLabel = remember(update.apkSize) {
        if (update.apkSize > 0L) Formatter.formatShortFileSize(context, update.apkSize) else null
    }
    val notes = remember(update.notes, appName) {
        AppUpdater.formatReleaseNotes(update.notes, appName)
    }

    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Update available (${update.tag})")
                if (sizeLabel != null) {
                    Text(
                        text = "Download size · $sizeLabel",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = notes,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                )
                if (state.busy) {
                    Spacer(Modifier.height(2.dp))
                    when (state.phase) {
                        UpdatePhase.DOWNLOADING -> {
                            if (state.progress > 0f) {
                                LinearProgressIndicator(
                                    progress = { state.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text(
                                    text = "Downloading update… ${(state.progress * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = "Downloading update…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        UpdatePhase.VERIFYING -> {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "Verifying integrity…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        UpdatePhase.INSTALLING -> {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "Installing update…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        UpdatePhase.IDLE -> Unit
                    }
                }
                if (!state.error.isNullOrBlank()) {
                    Text(
                        text = state.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.busy) {
                Text("Later")
            }
        },
        confirmButton = {
            Button(onClick = onInstall, enabled = !state.busy) {
                Text(if (state.error != null) "Retry" else "Download & install")
            }
        },
    )
}
