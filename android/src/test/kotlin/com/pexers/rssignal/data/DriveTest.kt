package com.pexers.rssignal.data

import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.Settings
import com.pexers.rssignal.core.Topic
import com.pexers.rssignal.widget.WidgetAccent
import com.pexers.rssignal.widget.WidgetRenderCache
import com.pexers.rssignal.widget.formatUpdatedTime
import android.widget.RemoteViews
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.net.InetSocketAddress
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
class DriveTest {

    @Test
    fun readAndWriteRoundTripWithRecoveryAndAuthErrors() = runBlocking {
        val stored = mutableMapOf<String, String>()
        var failUnauthorized = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/drive/v3/files") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (failUnauthorized || auth != "Bearer test-token") {
                ex.sendResponseHeaders(401, -1)
                ex.close()
                return@createContext
            }
            val path = ex.requestURI.path
            val query = ex.requestURI.rawQuery.orEmpty()
            val id = path.removePrefix("/drive/v3/files").removePrefix("/")
            when {
                id.isEmpty() && ex.requestMethod == "GET" -> {
                    val filesJson = stored.keys.joinToString(",") { """{"id":"$it"}""" }
                    val body = """{"files":[$filesJson]}""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                id.isNotEmpty() && query.contains("alt=media") -> {
                    val content = stored[id]
                    if (content == null) {
                        ex.sendResponseHeaders(404, -1)
                        ex.close()
                    } else {
                        val body = content.toByteArray()
                        ex.sendResponseHeaders(200, body.size.toLong())
                        ex.responseBody.use { it.write(body) }
                    }
                }
                else -> {
                    ex.sendResponseHeaders(404, -1)
                    ex.close()
                }
            }
        }
        server.createContext("/upload/drive/v3/files") { ex ->
            if (failUnauthorized || ex.requestHeaders.getFirst("Authorization") != "Bearer test-token") {
                ex.sendResponseHeaders(401, -1)
                ex.close()
                return@createContext
            }
            val id = ex.requestURI.path.removePrefix("/upload/drive/v3/files").removePrefix("/")
            val payload = ex.requestBody.readBytes().decodeToString()
            when {
                ex.requestMethod == "POST" && id.isEmpty() -> {
                    val jsonPart = payload.substringAfter("\"version\"").let { "{\"version\"$it" }.substringBefore("\r\n--")
                    stored["file-1"] = jsonPart
                    val body = """{"id":"file-1"}""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                ex.requestMethod == "PATCH" && id.isNotEmpty() -> {
                    if (id !in stored) {
                        ex.sendResponseHeaders(404, -1)
                        ex.close()
                    } else {
                        stored[id] = payload
                        ex.sendResponseHeaders(200, 0)
                        ex.close()
                    }
                }
                else -> {
                    ex.sendResponseHeaders(400, -1)
                    ex.close()
                }
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val store = Store(context)
            val drive = Drive(OkHttpClient(), "test-token", store, "$base/drive/v3/files", "$base/upload/drive/v3/files")

            assertNull(drive.read())

            val first = Config(feeds = listOf(Topic("f1", "Climate Change", "climate change")), updated = 100L)
            drive.write(first)
            assertEquals("file-1", store.driveFileId)
            assertEquals(first, drive.read())

            val updated = first.copy(feeds = first.feeds + Topic("f2", "Stocks", "stocks"), updated = 200L)
            drive.write(updated)
            assertEquals(updated, drive.read())

            // Stale cached file id falls back to listing files and picks the surviving copy.
            store.driveFileId = "deleted-id"
            assertEquals(updated, drive.read())
            assertEquals("file-1", store.driveFileId)

            failUnauthorized = true
            try {
                drive.read()
                fail("Expected DriveAuthException on 401")
            } catch (_: DriveAuthException) {
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun authErrorReturnsFriendlyMessagesWithoutDebugDetails() {
        val devError = ApiException(Status(CommonStatusCodes.DEVELOPER_ERROR, "DEVELOPER_ERROR"))
        val devMsg = Drive.authError(devError)
        assertFalse(devMsg.contains("DEVELOPER_ERROR"))
        assertFalse(devMsg.contains("SHA-1"))
        assertFalse(devMsg.contains("10"))

        val unregistered = ApiException(Status(CommonStatusCodes.INTERNAL_ERROR, "[28444] UNREGISTERED_ON_API_CONSOLE"))
        val unregMsg = Drive.authError(unregistered)
        assertFalse(unregMsg.contains("UNREGISTERED_ON_API_CONSOLE"))
        assertFalse(unregMsg.contains("28444"))

        val network = ApiException(Status(CommonStatusCodes.NETWORK_ERROR, "NETWORK_ERROR"))
        assertEquals("Couldn’t reach Google. Check your connection and try again.", Drive.authError(network))

        val canceled = ApiException(Status(CommonStatusCodes.CANCELED, "CANCELED"))
        assertEquals("Google Drive sign-in was canceled.", Drive.authError(canceled))
    }

    @Test
    fun widgetSelectionStepsPerWidgetAndPreloadsCachedHeadlines() {
        val context = RuntimeEnvironment.getApplication()
        val store = Store(context)
        val f1 = Topic("f1", "Climate change", "climate change")
        val f2 = Topic("f2", "Stocks", "stocks")
        val f3 = Topic("f3", "Science", "science")
        store.edit { it.copy(feeds = listOf(f1, f2, f3)) }
        store.saveHeadlines("f2", Headlines(listOf(Item("Market opens higher", "https://example.com/1", "Market Wire", 10L)), fetched = 10L))

        assertTrue(store.stepSelectedFeed(appWidgetId = 1, delta = 1))
        assertEquals("f2", store.selectedFeed(1))
        assertTrue(store.stepSelectedFeed(appWidgetId = 1, delta = 1))
        assertEquals("f3", store.selectedFeed(1))
        assertTrue(store.stepSelectedFeed(appWidgetId = 1, delta = 1))
        assertEquals("f1", store.selectedFeed(1))
        assertTrue(store.stepSelectedFeed(appWidgetId = 2, delta = -1))
        assertEquals("f3", store.selectedFeed(2))

        // Selection and cached headlines survive into a fresh Store instance.
        val reloaded = Store(context)
        assertEquals("f1", reloaded.selectedFeed(1))
        assertEquals("f3", reloaded.selectedFeed(2))
        reloaded.preloadHeadlines()
        assertEquals("Market opens higher", reloaded.headlines("f2").items.single().title)

        reloaded.removeWidgetSelection(2)
        assertNull(reloaded.selectedFeed(2))
    }

    @Test
    fun drivePolicyRespectsBackgroundIntervalAndDirtyState() {
        val t0 = 1_000_000_000L
        // Disconnected or NEVER never syncs Drive.
        assertFalse(Sync.shouldSyncDrive(connected = false, synced = true, dirty = true, lastSync = 0L, now = t0, policy = DrivePolicy.NOW))
        assertFalse(Sync.shouldSyncDrive(connected = true, synced = false, dirty = true, lastSync = 0L, now = t0, policy = DrivePolicy.NEVER))

        // First sync on a connected device always runs regardless of background interval.
        assertTrue(Sync.shouldSyncDrive(connected = true, synced = false, dirty = false, lastSync = t0, now = t0, policy = DrivePolicy.BACKGROUND))

        // BACKGROUND skips within 24 h unless dirty, and runs once 24 h elapsed.
        assertFalse(Sync.shouldSyncDrive(connected = true, synced = true, dirty = false, lastSync = t0, now = t0 + Sync.BACKGROUND_PULL_INTERVAL - 1, policy = DrivePolicy.BACKGROUND))
        assertTrue(Sync.shouldSyncDrive(connected = true, synced = true, dirty = true, lastSync = t0, now = t0 + 1_000L, policy = DrivePolicy.BACKGROUND))
        assertTrue(Sync.shouldSyncDrive(connected = true, synced = true, dirty = false, lastSync = t0, now = t0 + Sync.BACKGROUND_PULL_INTERVAL, policy = DrivePolicy.BACKGROUND))

        // IF_DIRTY only syncs when local edits are pending; NOW always syncs.
        assertFalse(Sync.shouldSyncDrive(connected = true, synced = true, dirty = false, lastSync = t0, now = t0 + Sync.BACKGROUND_PULL_INTERVAL, policy = DrivePolicy.IF_DIRTY))
        assertTrue(Sync.shouldSyncDrive(connected = true, synced = true, dirty = true, lastSync = t0, now = t0, policy = DrivePolicy.IF_DIRTY))
        assertTrue(Sync.shouldSyncDrive(connected = true, synced = true, dirty = false, lastSync = t0, now = t0, policy = DrivePolicy.NOW))

        // Store marks driveDirty only on local edits while connected and persists it.
        val context = RuntimeEnvironment.getApplication()
        val store = Store(context)
        store.edit { it.copy(feeds = listOf(Topic("f1", "Climate", "climate"))) }
        assertFalse(store.driveDirty)
        store.driveConnected = true
        store.edit { it.copy(feeds = listOf(Topic("f1", "Climate", "climate"), Topic("f2", "Energy", "energy"))) }
        assertTrue(Store(context).driveDirty)
    }

    @Test
    fun widgetAccentPersistsPerDeviceAndFallsBackToOrange() {
        val context = RuntimeEnvironment.getApplication()
        val store = Store(context)
        assertEquals(WidgetAccent.ORANGE, store.widgetAccent.value)

        store.setWidgetAccent(WidgetAccent.TEAL)
        assertEquals(WidgetAccent.TEAL, store.widgetAccent.value)
        assertEquals(WidgetAccent.TEAL, Store(context).widgetAccent.value)

        assertEquals(WidgetAccent.ORANGE, WidgetAccent.fromId(null))
        assertEquals(WidgetAccent.ORANGE, WidgetAccent.fromId("unknown-color"))
        assertEquals(WidgetAccent.PURPLE, WidgetAccent.fromId("purple"))
    }

    @Test
    fun widgetRenderCacheExpiresAndInvalidatesOnSnapshotChange() {
        val pkg = RuntimeEnvironment.getApplication().packageName
        val rv1 = RemoteViews(pkg, 0)
        val rv2 = RemoteViews(pkg, 0)
        val snap = WidgetRenderCache.Snapshot(
            config = Config(),
            version = 1,
            read = emptyList(),
            accent = WidgetAccent.ORANGE,
            nightMode = 0,
            is24Hour = true,
            localeTag = "en-US",
            minW = 180,
            minH = 110,
            maxW = 360,
            maxH = 440,
        )
        val t0 = 10_000L

        WidgetRenderCache.clear(10)
        WidgetRenderCache.clear(20)
        WidgetRenderCache.put(10, "f1", snap, rv1, now = t0)
        WidgetRenderCache.put(20, "f1", snap, rv2, now = t0)

        // Hit within TTL, miss at/after TTL.
        assertEquals(rv1, WidgetRenderCache.get(10, "f1", snap, now = t0 + WidgetRenderCache.TTL_MS - 1))
        assertNull(WidgetRenderCache.get(10, "f1", snap, now = t0 + WidgetRenderCache.TTL_MS))

        // Snapshot change (version, accent, time format, locale, etc.) invalidates immediately.
        WidgetRenderCache.put(10, "f1", snap, rv1, now = t0)
        assertNull(WidgetRenderCache.get(10, "f1", snap.copy(version = 2), now = t0))
        WidgetRenderCache.put(10, "f1", snap, rv1, now = t0)
        assertNull(WidgetRenderCache.get(10, "f1", snap.copy(accent = WidgetAccent.BLUE), now = t0))
        WidgetRenderCache.put(10, "f1", snap, rv1, now = t0)
        assertNull(WidgetRenderCache.get(10, "f1", snap.copy(is24Hour = false), now = t0))

        // Clearing one widget leaves other widgets untouched.
        WidgetRenderCache.clear(10)
        assertNull(WidgetRenderCache.get(10, "f1", snap, now = t0))
        assertEquals(rv2, WidgetRenderCache.get(20, "f1", snap, now = t0))
        WidgetRenderCache.clear(20)
    }

    @Test
    fun stalenessHonorsConfiguredRefreshIntervalAndAttemptCooldown() {
        val minute = 60_000L
        assertEquals(9 * minute, Sync.staleMs(10))
        assertEquals(29 * minute, Sync.staleMs(30))
        assertEquals(59 * minute, Sync.staleMs(60))
        assertEquals(179 * minute, Sync.staleMs(180))

        val now = 1_000_000_000L
        val threshold = Sync.staleMs(60)
        // Freshly fetched feed is not stale after 15 or 58 minutes, only at >= 59 minutes.
        assertFalse(Sync.isStale(Headlines(fetched = now - 15 * minute), threshold, now))
        assertFalse(Sync.isStale(Headlines(fetched = now - 58 * minute), threshold, now))
        assertTrue(Sync.isStale(Headlines(fetched = now - 59 * minute), threshold, now))

        // Never-loaded feed is immediately stale.
        assertTrue(Sync.isStale(Headlines(), threshold, now))

        // Failed fetch without prior items respects attempted cooldown instead of hammering every trigger.
        assertFalse(Sync.isStale(Headlines(fetched = 0L, error = "Offline", attempted = now - 10 * minute), threshold, now))
        assertTrue(Sync.isStale(Headlines(fetched = 0L, error = "Offline", attempted = now - 59 * minute), threshold, now))
    }

    @Test
    fun refreshWorkerInitialDelayWaitsUntilEarliestDueFeed() {
        val minute = 60_000L
        val now = 1_000_000_000L
        val f1 = Topic("f1", "Climate", "climate")
        val f2 = Topic("f2", "Energy", "energy")
        val config = Config(feeds = listOf(f1, f2), settings = Settings(refreshMinutes = 60))

        // All fresh: waits until the oldest feed hits the 60m interval.
        val fresh = mapOf("f1" to Headlines(fetched = now - 10 * minute), "f2" to Headlines(fetched = now - 25 * minute))
        assertEquals(35 * minute, RefreshWorker.initialDelayMs(config, { fresh.getValue(it) }, now))

        // Unloaded feed runs immediately (0ms delay).
        val unloaded = mapOf("f1" to Headlines(fetched = now - 5 * minute), "f2" to Headlines())
        assertEquals(0L, RefreshWorker.initialDelayMs(config, { unloaded.getValue(it) }, now))

        // Overdue feed clamps to 0ms.
        val overdue = mapOf("f1" to Headlines(fetched = now - 90 * minute), "f2" to Headlines(fetched = now - 5 * minute))
        assertEquals(0L, RefreshWorker.initialDelayMs(config, { overdue.getValue(it) }, now))

        // Empty feed list waits a full interval instead of firing immediately.
        assertEquals(60 * minute, RefreshWorker.initialDelayMs(Config(settings = Settings(refreshMinutes = 60)), { Headlines() }, now))
    }

    @Test
    fun storeIgnoresStaleSourceWritesAndClearsOnSourceChange() {
        val context = RuntimeEnvironment.getApplication()
        val store = Store(context)
        val f1 = Topic("f1", "Climate", "climate")
        store.edit { it.copy(feeds = listOf(f1)) }
        store.saveHeadlines("f1", Headlines(listOf(Item("Old", "https://example.com/1", "Wire", 1L)), fetched = 100L, attempted = 100L), expectedSource = f1.source)
        assertEquals(100L, Store(context).headlines("f1").fetched)
        assertEquals(100L, Store(context).headlines("f1").attempted)

        // Changing the feed's source clears cached headlines automatically and rejects late writes for the old source.
        val f1Changed = f1.copy(query = "renewable energy")
        store.edit { it.copy(feeds = listOf(f1Changed)) }
        assertEquals(0L, store.headlines("f1").fetched)
        store.saveHeadlines("f1", Headlines(listOf(Item("Stale", "https://example.com/old", "Wire", 2L)), fetched = 200L), expectedSource = f1.source)
        assertEquals(0L, store.headlines("f1").fetched)
    }

    @Test
    fun widgetUpdatedTimeFormatsAbsoluteClockInsteadOfFrozenJustNow() {
        val context = RuntimeEnvironment.getApplication()
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.MAY, 15, 14, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis
        val justFetched = formatUpdatedTime(context, now - 5_000L, now)
        assertTrue("Expected 'Updated <time>', got '$justFetched'", justFetched.startsWith("Updated "))
        assertFalse("Should not freeze 'Just now'", justFetched.contains("Just now", ignoreCase = true))

        val yesterday = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
        assertTrue(formatUpdatedTime(context, yesterday, now).startsWith("Updated Yesterday, "))

        val older = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -3) }.timeInMillis
        val olderText = formatUpdatedTime(context, older, now)
        assertTrue(olderText.startsWith("Updated "))
        assertFalse(olderText.contains("Yesterday"))
    }
}
