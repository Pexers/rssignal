package com.pexers.rssignal

import android.app.Application
import android.content.Context
import com.pexers.rssignal.data.RefreshWorker
import com.pexers.rssignal.data.Store
import com.pexers.rssignal.data.Sync
import com.pexers.rssignal.update.AppUpdater
import com.pexers.rssignal.update.UpdateManager
import com.pexers.rssignal.widget.publishWidgetPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class App : Application() {
    /** Shared by feeds and Drive. The HTTP cache makes unchanged feeds cost a 304. */
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cache(Cache(File(cacheDir, "http"), 8L * 1024 * 1024))
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }
    val store: Store by lazy { Store(this) }
    val sync: Sync by lazy { Sync(this) }
    val updater: AppUpdater by lazy { AppUpdater(BuildConfig.GITHUB_REPO, BuildConfig.VERSION_NAME, getString(R.string.app_name)) }
    val updates: UpdateManager by lazy { UpdateManager(this, updater, store, scope) }

    /** Outlives screens, so a sync started by an edit finishes after the editor closes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        scope.launch(Dispatchers.IO) {
            store.preloadHeadlines()
            RefreshWorker.ensureScheduled(this@App)
        }
        scope.launch { publishWidgetPreview(this@App) }
    }
}

val Context.app: App get() = applicationContext as App
