package com.pexers.rssignal.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pexers.rssignal.R
import com.pexers.rssignal.core.DEFAULT_LANGUAGE
import com.pexers.rssignal.core.Feed
import com.pexers.rssignal.core.LANGUAGES
import com.pexers.rssignal.core.Link
import com.pexers.rssignal.core.SORTS
import com.pexers.rssignal.core.SORT_DATE
import com.pexers.rssignal.core.Topic
import com.pexers.rssignal.core.defaultLanguage
import com.pexers.rssignal.core.feedFromInput
import com.pexers.rssignal.core.feedName
import com.pexers.rssignal.core.fromLink
import com.pexers.rssignal.core.isUrlInput
import com.pexers.rssignal.core.language
import java.util.Locale

private val HAS_LANG_PARAM = Regex("[?&](hl|gl|ceid)=", RegexOption.IGNORE_CASE)

/**
 * Adds or edits a feed: an RSS/Atom URL, or a Google News topic with language and sort.
 * Pasting a Google search/News link fills in the topic; typing a URL switches to RSS.
 */
@Composable
fun FeedDialog(
    feed: Feed?,
    initialText: String,
    onSave: (Feed) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val deviceLang = remember { defaultLanguage(Locale.getDefault().toLanguageTag()) }
    val pasted = if (feed == null) fromLink(initialText.trim()) as? Topic else null
    val start = (feed as? Topic) ?: pasted
    var google by rememberSaveable {
        mutableStateOf(feed is Topic || pasted != null || (feed == null && initialText.isNotBlank() && !isUrlInput(initialText)))
    }
    var text by rememberSaveable { mutableStateOf(pasted?.query ?: initialText) }
    var name by rememberSaveable { mutableStateOf(if (feed is Link) feed.name else "") }
    var nameEdited by rememberSaveable { mutableStateOf(false) }
    var lang by rememberSaveable { mutableStateOf(start?.lang ?: deviceLang) }
    var sort by rememberSaveable { mutableStateOf(start?.sort ?: SORT_DATE) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    fun type(value: String) {
        val topic = fromLink(value.trim()) as? Topic
        when {
            topic != null -> {
                google = true
                text = topic.query
                if (HAS_LANG_PARAM.containsMatchIn(value)) lang = topic.lang
                sort = topic.sort
            }
            else -> {
                text = value
                if (google && isUrlInput(value)) google = false
            }
        }
    }

    val topicName = when {
        nameEdited -> name
        feed is Topic && text.trim() == feed.query -> feed.name
        else -> feedName(text)
    }
    val result = remember(google, text, lang, sort, name, topicName) {
        feedFromInput(text, google, lang, sort, feed?.id, if (google) topicName else name)
    }

    val focusName = remember { FocusRequester() }
    LaunchedEffect(nameEdited) {
        if (nameEdited) focusName.requestFocus()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (feed == null) "Add feed" else "Edit feed", Modifier.weight(1f))
                if (onDelete != null && feed != null) {
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete feed", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        text = {
            FeedDialogForm(
                google = google,
                onGoogleChange = { google = it },
                text = text,
                onTextChange = ::type,
                name = if (google) topicName else name,
                nameLocked = google && !nameEdited,
                onUnlockName = {
                    name = topicName
                    nameEdited = true
                },
                onNameChange = {
                    name = it
                    if (google) nameEdited = true
                },
                nameFocusRequester = focusName,
                lang = lang,
                defaultLang = deviceLang,
                onLangChange = { lang = it },
                sort = sort,
                onSortChange = { sort = it },
                valid = result != null,
            )
        },
        confirmButton = {
            TextButton(onClick = { result?.let(onSave) }, enabled = result != null) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (confirmDelete && feed != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete feed?") },
            text = {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(feed.name) }
                        append(" will be removed from your feeds.")
                    },
                )
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun FeedDialogForm(
    google: Boolean,
    onGoogleChange: (Boolean) -> Unit,
    text: String,
    onTextChange: (String) -> Unit,
    name: String,
    nameLocked: Boolean,
    onUnlockName: () -> Unit,
    onNameChange: (String) -> Unit,
    nameFocusRequester: FocusRequester,
    lang: String,
    defaultLang: String = DEFAULT_LANGUAGE,
    onLangChange: (String) -> Unit,
    sort: String,
    onSortChange: (String) -> Unit,
    valid: Boolean,
) {
    var langOpen by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for ((value, label) in listOf(false to "RSS", true to "Google News")) {
                Row(
                    Modifier.selectable(selected = google == value, onClick = { onGoogleChange(value) }, role = Role.RadioButton),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = google == value, onClick = null)
                    Text(label, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            label = { Text(if (google) "Topic" else "Feed URL") },
            placeholder = { Text(if (google) "Climate change" else "https://…") },
            supportingText = {
                Text(
                    when {
                        google -> "Words to search, like on Google"
                        text.isNotBlank() && !valid -> "Enter a valid URL, like example.com/rss"
                        else -> "Address of an RSS or Atom feed"
                    },
                )
            },
            isError = !google && text.isNotBlank() && !valid,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (google) KeyboardType.Text else KeyboardType.Uri, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        Box(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                enabled = !nameLocked,
                label = { Text("Name") },
                placeholder = { Text(if (google) "Same as the topic" else "Feed title") },
                trailingIcon = if (nameLocked) { { Spacer(Modifier.size(48.dp)) } } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(nameFocusRequester),
            )
            if (nameLocked) {
                IconButton(
                    onClick = onUnlockName,
                    enabled = valid,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(top = 8.dp, end = 4.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_edit), contentDescription = "Edit name")
                }
            }
        }
        ExposedDropdownMenuBox(
            expanded = langOpen && google,
            onExpandedChange = { if (google) langOpen = it },
        ) {
            OutlinedTextField(
                value = language(if (google) lang else defaultLang).label,
                onValueChange = {},
                readOnly = true,
                enabled = google,
                label = { Text("Language") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = langOpen && google) },
                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                singleLine = true,
                modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = google).fillMaxWidth(),
            )
            ExposedDropdownMenu(
                expanded = langOpen && google,
                onDismissRequest = { langOpen = false },
            ) {
                for (l in LANGUAGES) {
                    DropdownMenuItem(
                        text = { Text(l.label) },
                        onClick = {
                            onLangChange(l.id)
                            langOpen = false
                        },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Sort by", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val activeSort = if (google) sort else SORT_DATE
                for (s in SORTS) {
                    FilterChip(
                        selected = activeSort == s.id,
                        onClick = { onSortChange(s.id) },
                        enabled = google,
                        label = { Text(s.label) },
                    )
                }
            }
        }
    }
}

@Preview(name = "Edit Feed Light", showBackground = true, widthDp = 360)
@Preview(name = "Edit Feed Dark", showBackground = true, widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun FeedDialogPreview() {
    val sample = Topic("1", "Climate Change", "climate change", DEFAULT_LANGUAGE, SORT_DATE)
    RSSignalTheme {
        Surface {
            Column(Modifier.padding(24.dp)) {
                FeedDialogForm(
                    google = true,
                    onGoogleChange = {},
                    text = sample.query,
                    onTextChange = {},
                    name = sample.name,
                    nameLocked = true,
                    onUnlockName = {},
                    onNameChange = {},
                    nameFocusRequester = remember { FocusRequester() },
                    lang = sample.lang,
                    onLangChange = {},
                    sort = sample.sort,
                    onSortChange = {},
                    valid = true,
                )
            }
        }
    }
}
