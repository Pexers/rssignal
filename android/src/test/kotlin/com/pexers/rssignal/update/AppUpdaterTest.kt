package com.pexers.rssignal.update

import android.content.Intent
import android.content.pm.PackageInstaller
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class AppUpdaterTest {

    private class MemoryUpdateCache : UpdateCache {
        override var lastUpdateCheck: Long = 0L
        override var updateReleaseEtag: String? = null
        override var cachedUpdateJson: String? = null
    }

    @Test
    fun checksReleaseWithEtagDownloadsApkAndEnforcesFailClosedSha256() = runBlocking {
        val fakeApkBytes = "PK-fake-rssignal-apk-payload-v1.2.0".toByteArray()
        val realSha = MessageDigest.getInstance("SHA-256")
            .digest(fakeApkBytes)
            .joinToString("") { "%02x".format(it) }
        var servedSha = "$realSha  rssignal.apk\n"
        var shaStatus = 200
        var includeDigest = true
        var shaFetches = 0
        val currentEtag = "\"release-v1.2.0\""

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = { "http://127.0.0.1:${server.address.port}" }

        server.createContext("/releases/latest") { ex ->
            if (ex.requestHeaders.getFirst("If-None-Match") == currentEtag) {
                ex.sendResponseHeaders(304, -1)
                ex.close()
                return@createContext
            }
            val digestField = if (includeDigest) "\"digest\": \"sha256:$realSha\"," else ""
            val body = """
                {
                  "tag_name": "v1.2.0",
                  "html_url": "https://github.com/Pexers/rssignal/releases/tag/v1.2.0",
                  "body": "**Full Changelog**: https://github.com/Pexers/rssignal/compare/v1.1.0...v1.2.0",
                  "assets": [
                    {"name": "rssignal.apk", "size": ${fakeApkBytes.size}, $digestField "browser_download_url": "${base()}/download/rssignal.apk"},
                    {"name": "SHA256SUMS.txt", "size": 80, "browser_download_url": "${base()}/download/SHA256SUMS.txt"}
                  ]
                }
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("ETag", currentEtag)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/download/rssignal.apk") { ex ->
            ex.sendResponseHeaders(200, fakeApkBytes.size.toLong())
            ex.responseBody.use { it.write(fakeApkBytes) }
        }
        server.createContext("/download/SHA256SUMS.txt") { ex ->
            shaFetches += 1
            val body = servedSha.toByteArray()
            ex.sendResponseHeaders(shaStatus, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        try {
            val url = "${base()}/releases/latest"

            assertTrue(AppUpdater("Pexers/rssignal", "1.2.0", "RSSignal", url).checkForUpdate() is CheckResult.UpToDate)
            assertTrue(AppUpdater("Pexers/rssignal", "0.0.0-dev", "RSSignal", url).checkForUpdate() is CheckResult.UpToDate)

            val updater = AppUpdater("Pexers/rssignal", "1.1.0", "RSSignal", url)
            val result = updater.checkForUpdate() as CheckResult.Available
            assertEquals("1.2.0", result.release.version)
            assertEquals(realSha, result.release.apkSha256)
            assertEquals(currentEtag, result.etag)
            assertEquals(result.release, ReleaseUpdate.fromJson(result.release.toJson()))
            assertEquals(CheckResult.NotModified, updater.checkForUpdate(etag = result.etag))

            val updatesDir = File(RuntimeEnvironment.getApplication().cacheDir, "updates-test")
            val progressEvents = mutableListOf<Float>()
            val file = updater.downloadAndVerify(result.release, updatesDir, onProgress = { progressEvents.add(it) })
            assertTrue(file.exists())
            assertEquals(fakeApkBytes.size.toLong(), file.length())
            assertEquals(1f, progressEvents.last(), 0.001f)
            assertEquals(0, shaFetches)

            // Fallback to SHA256SUMS.txt when asset digest is absent.
            includeDigest = false
            val noDigestResult = updater.checkForUpdate() as CheckResult.Available
            assertNull(noDigestResult.release.apkSha256)
            val fallbackFile = updater.downloadAndVerify(noDigestResult.release, updatesDir)
            assertTrue(fallbackFile.exists())
            assertEquals(1, shaFetches)

            // Tampered SHA256SUMS.txt must fail and leave no corrupt APK behind.
            servedSha = "${"0".repeat(64)}  rssignal.apk\n"
            try {
                updater.downloadAndVerify(noDigestResult.release, updatesDir)
                fail("Expected IOException on SHA-256 mismatch")
            } catch (e: IOException) {
                assertTrue(e.message!!.contains("SHA-256"))
                assertFalse(File(updatesDir, "rssignal-1.2.0.apk").exists())
                assertFalse(File(updatesDir, "rssignal-1.2.0.apk.tmp").exists())
            }

            // Failing SHA256SUMS.txt download must fail closed instead of skipping verification.
            shaStatus = 500
            try {
                updater.downloadAndVerify(noDigestResult.release, updatesDir)
                fail("Expected IOException when checksum fetch fails")
            } catch (_: IOException) {
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun updateManagerCachesReleasesRetriesAfterFailureAndHandlesInstallCallbacks() = runBlocking {
        var releaseStatus = 500
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = { "http://127.0.0.1:${server.address.port}" }
        server.createContext("/releases/latest") { ex ->
            if (releaseStatus != 200) {
                ex.sendResponseHeaders(releaseStatus, -1)
                ex.close()
                return@createContext
            }
            val body = """
                {
                  "tag_name": "v1.3.0",
                  "html_url": "https://github.com/Pexers/rssignal/releases/tag/v1.3.0",
                  "body": "Faster refresh",
                  "assets": [
                    {"name": "rssignal.apk", "size": 1024, "digest": "sha256:${"a".repeat(64)}", "browser_download_url": "${base()}/rssignal.apk"}
                  ]
                }
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("ETag", "\"v1.3.0\"")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val context = RuntimeEnvironment.getApplication()
            val cache = MemoryUpdateCache()
            var now = AppUpdater.AUTO_CHECK_INTERVAL_MS + 1_000L
            val updater = AppUpdater("Pexers/rssignal", "1.2.0", "RSSignal", "${base()}/releases/latest")
            val manager = UpdateManager(context, updater, cache, scope) { now }

            // Failed auto-check must NOT stamp lastUpdateCheck.
            manager.onAppForeground()
            delay(150)
            assertEquals(0L, cache.lastUpdateCheck)
            assertNull(manager.state.value.available)

            // Once online, foreground check discovers and persists the release.
            releaseStatus = 200
            manager.onAppForeground()
            repeat(30) {
                if (manager.state.value.available != null) return@repeat
                delay(50)
            }
            assertEquals("1.3.0", manager.state.value.available?.version)
            assertEquals(now, cache.lastUpdateCheck)
            assertNotNull(cache.cachedUpdateJson)

            // Recreating UpdateManager restores cached update immediately without waiting 6h.
            val recreated = UpdateManager(context, updater, cache, scope) { now + 1_000L }
            assertEquals("1.3.0", recreated.state.value.available?.version)

            // After upgrading to v1.3.0, stale cached update is automatically cleared.
            val upgraded = UpdateManager(
                context,
                AppUpdater("Pexers/rssignal", "1.3.0", "RSSignal", "${base()}/releases/latest"),
                cache,
                scope,
            ) { now + 2_000L }
            assertNull(upgraded.state.value.available)
            assertNull(cache.cachedUpdateJson)

            // PackageInstaller status callbacks map cleanly to UI state.
            val confirm = Intent("android.intent.action.VIEW")
            manager.onInstallResult(PackageInstaller.STATUS_PENDING_USER_ACTION, confirm, null)
            assertEquals(confirm, manager.consumePendingConfirmation())
            assertNull(manager.state.value.pendingConfirmation)

            manager.onInstallResult(PackageInstaller.STATUS_FAILURE_ABORTED, null, null)
            assertEquals(UpdatePhase.IDLE, manager.state.value.phase)
            assertNull(manager.state.value.error)

            manager.onInstallResult(PackageInstaller.STATUS_FAILURE_CONFLICT, null, null)
            assertTrue(manager.state.value.error!!.contains("different key"))
        } finally {
            scope.cancel()
            server.stop(0)
        }
    }
}
