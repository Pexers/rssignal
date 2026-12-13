package com.pexers.rssignal.ui

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pexers.rssignal.core.Feed
import com.pexers.rssignal.core.Link
import com.pexers.rssignal.core.REGIONS
import com.pexers.rssignal.core.Topic
import com.pexers.rssignal.core.WINDOWS
import com.pexers.rssignal.core.defaultName
import com.pexers.rssignal.core.fromLink
import com.pexers.rssignal.core.normalizeFeed
import com.pexers.rssignal.core.region
import com.pexers.rssignal.core.regionForLanguage
import com.pexers.rssignal.core.toMap
import java.util.Locale

/**
 * Adds or edits a feed. One field takes a topic, a Google search/News link (turned into a topic)
 * or the URL of any RSS/Atom feed.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FeedDialog(
    feed: Feed?,
    initialText: String,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onSave: (Feed) -> Unit,
    onDelete: (() -> Unit)?,
    onMove: ((Int) -> Unit)?,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initialText) }
    var name by rememberSaveable { mutableStateOf(if (feed == null || feed.name == feed.defaultName) "" else feed.name) }
    var regionId by rememberSaveable { mutableStateOf((feed as? Topic)?.region ?: regionForLanguage(Locale.getDefault().toLanguageTag()).id) }
    var window by rememberSaveable { mutableStateOf((feed as? Topic)?.window ?: "1d") }

    fun type(value: String) {
        val pasted = fromLink(value.trim())
        if (pasted is Topic) {
            text = pasted.query
            regionId = pasted.region
            window = pasted.window
        } else {
            text = value
        }
    }

    val result = remember(text, name, regionId, window) {
        val input = text.trim()
        val raw = fromLink(input) as? Link
            ?: if (input.isEmpty()) null else Topic("", "", input, regionId, window)
        raw?.let { normalizeFeed(it.toMap() + mapOf("id" to feed?.id, "name" to name)) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (feed == null) "Add feed" else "Edit feed") },
        text = {
            FeedDialogForm(
                text = text,
                onTextChange = ::type,
                name = name,
                onNameChange = { name = it },
                regionId = regionId,
                onRegionChange = { regionId = it },
                window = window,
                onWindowChange = { window = it },
                result = result,
                canMoveUp = canMoveUp,
                canMoveDown = canMoveDown,
                onMove = onMove,
                onDelete = onDelete,
            )
        },
        confirmButton = {
            TextButton(onClick = { result?.let(onSave) }, enabled = result != null) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedDialogForm(
    text: String,
    onTextChange: (String) -> Unit,
    name: String,
    onNameChange: (String) -> Unit,
    regionId: String,
    onRegionChange: (String) -> Unit,
    window: String,
    onWindowChange: (String) -> Unit,
    result: Feed?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: ((Int) -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            label = { Text("Topic or feed URL") },
            supportingText = { Text(if (result is Link) "RSS or Atom feed URL" else "Google News topic, or paste a Google News or RSS/Atom URL.") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        if (result !is Link) {
            RegionField(regionId, onRegionChange)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (w in WINDOWS) FilterChip(selected = window == w.id, onClick = { onWindowChange(w.id) }, label = { Text(w.label) })
            }
        }
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text("Name") },
            placeholder = { result?.let { Text(it.name) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (onMove != null || onDelete != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                onMove?.let { move ->
                    TextButton(onClick = { move(-1) }, enabled = canMoveUp) { Text("Up") }
                    TextButton(onClick = { move(1) }, enabled = canMoveDown) { Text("Down") }
                }
                Spacer(Modifier.weight(1f))
                onDelete?.let {
                    TextButton(onClick = it) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RegionField(selected: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = region(selected).label,
            onValueChange = {},
            readOnly = true,
            label = { Text("Region") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(Modifier.matchParentSize().clickable { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (r in REGIONS) DropdownMenuItem(text = { Text(r.label) }, onClick = { onSelect(r.id); open = false })
        }
    }
}

@Preview(name = "Edit Feed Light", showBackground = true, widthDp = 360)
@Preview(name = "Edit Feed Dark", showBackground = true, widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun FeedDialogPreview() {
    val sample = Topic("1", "AI News", "artificial intelligence", "us", "1d")
    RSSignalTheme {
        Surface {
            Column(Modifier.padding(24.dp)) {
                FeedDialogForm(
                    text = sample.query,
                    onTextChange = {},
                    name = sample.name,
                    onNameChange = {},
                    regionId = sample.region,
                    onRegionChange = {},
                    window = sample.window,
                    onWindowChange = {},
                    result = sample,
                    canMoveUp = true,
                    canMoveDown = true,
                    onMove = {},
                    onDelete = {},
                )
            }
        }
    }
}
