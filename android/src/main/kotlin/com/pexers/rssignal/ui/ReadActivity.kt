package com.pexers.rssignal.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.glance.appwidget.updateAll
import com.pexers.rssignal.app
import com.pexers.rssignal.widget.FeedWidget
import kotlinx.coroutines.launch

/** Opens a widget headline (the intent's data) in the browser and marks it read. Shows no UI. */
class ReadActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.data?.let { link ->
            app.store.markRead(link.toString())
            app.scope.launch { FeedWidget().updateAll(app) }
            try {
                startActivity(Intent(Intent.ACTION_VIEW, link).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
            }
        }
        finish()
    }
}
