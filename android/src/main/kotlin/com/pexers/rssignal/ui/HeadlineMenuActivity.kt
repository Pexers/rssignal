package com.pexers.rssignal.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.updateAll
import com.pexers.rssignal.R
import com.pexers.rssignal.app
import com.pexers.rssignal.core.hide
import com.pexers.rssignal.data.RefreshWorker
import com.pexers.rssignal.data.Sync
import com.pexers.rssignal.widget.FeedWidget
import kotlinx.coroutines.launch

/** Opened from a headline's ⋮ on the widget: share, copy link, toggle read, or hide its source. */
class HeadlineMenuActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.getStringExtra(EXTRA_SOURCE).orEmpty()
        val link = intent.getStringExtra(EXTRA_LINK).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val feed = app.store.config.value.feeds.firstOrNull { it.id == intent.getStringExtra(EXTRA_FEED) }
        if (feed == null || (link.isEmpty() && source.isEmpty())) return finish()
        val isRead = link.isNotEmpty() && link in app.store.read.value

        fun share() {
            val text = if (title.isNotEmpty()) "$title\n$link" else link
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, title)
                .putExtra(Intent.EXTRA_TEXT, text)
            startActivity(Intent.createChooser(send, null))
            finish()
        }

        fun copyLink() {
            getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText(title.ifEmpty { "Link" }, link))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
            }
            finish()
        }

        fun toggleRead() {
            if (isRead) app.store.markUnread(link) else app.store.markRead(link)
            app.scope.launch { FeedWidget().updateAll(app) }
            finish()
        }

        fun hide(everywhere: Boolean) {
            app.store.edit { it.hide(source, if (everywhere) null else feed.id) }
            // Redraw right away so the headline disappears, then debounce the Drive push.
            app.scope.launch { FeedWidget().updateAll(app) }
            if (app.store.driveConnected) {
                app.sync.schedulePush()
                RefreshWorker.pushPending(app, Sync.EDIT_DEBOUNCE)
            }
            finish()
        }

        setContent {
            RSSignalTheme {
                HeadlineMenuDialog(
                    title = title,
                    source = source,
                    feedName = feed.name,
                    hasLink = link.isNotEmpty(),
                    isRead = isRead,
                    onShare = ::share,
                    onCopy = ::copyLink,
                    onToggleRead = ::toggleRead,
                    onHide = ::hide,
                    onDismiss = ::finish,
                )
            }
        }
    }

    companion object {
        const val EXTRA_FEED = "feed"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_LINK = "link"
        const val EXTRA_TITLE = "title"
    }
}

@Composable
internal fun HeadlineMenuDialog(
    title: String,
    source: String,
    feedName: String,
    hasLink: Boolean,
    isRead: Boolean,
    initialChoosingHide: Boolean = !hasLink,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    onToggleRead: () -> Unit,
    onHide: (everywhere: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var choosingHide by rememberSaveable { mutableStateOf(initialChoosingHide) }

    if (choosingHide && source.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Hide news from $source", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    ScopeRow("In $feedName") { onHide(false) }
                    ScopeRow("In all feeds") { onHide(true) }
                }
            },
            dismissButton = if (hasLink) {
                { TextButton(onClick = { choosingHide = false }) { Text("Back") } }
            } else {
                null
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (source.isNotEmpty()) {
                        Text(
                            source,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        title.ifEmpty { "Options" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            text = {
                Column {
                    if (hasLink) {
                        MenuRow(R.drawable.ic_share, "Share", onClick = onShare)
                        MenuRow(R.drawable.ic_copy, "Copy link", onClick = onCopy)
                        MenuRow(R.drawable.ic_check, if (isRead) "Mark as unread" else "Mark as read", onClick = onToggleRead)
                    }
                    if (source.isNotEmpty()) {
                        if (hasLink) {
                            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        MenuRow(R.drawable.ic_eye_off, "Hide $source", trailing = R.drawable.ic_next) {
                            choosingHide = true
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MenuRow(icon: Int, text: String, trailing: Int? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) {
            Icon(
                painterResource(trailing),
                contentDescription = null,
                Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ScopeRow(text: String, onClick: () -> Unit) {
    Text(
        text,
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Preview(name = "Options Light", widthDp = 390, heightDp = 640, showBackground = true)
@Preview(name = "Options Dark", widthDp = 390, heightDp = 640, showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HeadlineMenuPreview() {
    RSSignalTheme {
        HeadlineMenuDialog(
            title = "Solar generation sets new seasonal record across Europe",
            source = "Energy Desk",
            feedName = "Climate Change",
            hasLink = true,
            isRead = false,
            onShare = {},
            onCopy = {},
            onToggleRead = {},
            onHide = {},
            onDismiss = {},
        )
    }
}

@Preview(name = "Hide Light", widthDp = 390, heightDp = 640, showBackground = true)
@Preview(name = "Hide Dark", widthDp = 390, heightDp = 640, showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HeadlineMenuHidePreview() {
    RSSignalTheme {
        HeadlineMenuDialog(
            title = "Solar generation sets new seasonal record across Europe",
            source = "Energy Desk",
            feedName = "Climate Change",
            hasLink = true,
            isRead = false,
            initialChoosingHide = true,
            onShare = {},
            onCopy = {},
            onToggleRead = {},
            onHide = {},
            onDismiss = {},
        )
    }
}
