package com.pexers.rssignal.ui

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.pexers.rssignal.app
import com.pexers.rssignal.widget.showFeed
import kotlinx.coroutines.launch

/** Opened from a widget's title: choose which feed that widget shows. */
class PickerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setContent {
            RSSignalTheme {
                val config by app.store.config.collectAsState()
                AlertDialog(
                    onDismissRequest = ::finish,
                    title = { Text("Show on widget") },
                    text = {
                        LazyColumn(Modifier.heightIn(max = 420.dp)) {
                            items(config.feeds, key = { it.id }) { feed ->
                                Text(
                                    feed.name,
                                    Modifier.fillMaxWidth().clickable {
                                        lifecycleScope.launch {
                                            showFeed(this@PickerActivity, widgetId, feed.id)
                                            finish()
                                        }
                                    }.padding(vertical = 12.dp),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            startActivity(Intent(this, MainActivity::class.java))
                            finish()
                        }) { Text("Edit feeds") }
                    },
                )
            }
        }
    }
}
