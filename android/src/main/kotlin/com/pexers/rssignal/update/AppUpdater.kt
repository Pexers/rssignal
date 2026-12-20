package com.pexers.rssignal.update

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.pexers.rssignal.core.isNewerVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ReleaseUpdate(
    val version: String,
    val tag: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val sha256Url: String?,
    val releasePageUrl: String,
)

/**
 * Automatic in-app updater for sideloaded GitHub Releases APKs.
 * Checks /releases/latest, downloads rssignal.apk with progress, verifies SHA-256 against
 * SHA256SUMS.txt when published, and launches the system package installer via FileProvider.
 */
class AppUpdater(
    private val repo: String,
    private val currentVersion: String,
    private val latestReleaseUrl: String = "https://api.github.com/repos/$repo/releases/latest",
) {
    /** Returns a [ReleaseUpdate] when GitHub hosts a strictly newer SemVer APK, else null. */
    suspend fun checkForUpdate(): ReleaseUpdate? = withContext(Dispatchers.IO) {
        val conn = openGet(latestReleaseUrl, accept = "application/vnd.github+json")
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.errorStream?.close()
            throw IOException("Could not check for updates (HTTP $code).")
        }
        val json = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        val tag = json.optString("tag_name").trim()
        if (!isNewerVersion(currentVersion, tag)) return@withContext null

        val assets = json.optJSONArray("assets") ?: JSONArray()
        var apkUrl: String? = null
        var apkSize = 0L
        var shaUrl: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val name = a.optString("name")
            val url = a.optString("browser_download_url")
            if (name.endsWith(".apk") && url.isNotEmpty() && apkUrl == null) {
                apkUrl = url
                apkSize = a.optLong("size", 0L)
            } else if (name == "SHA256SUMS.txt" && url.isNotEmpty()) {
                shaUrl = url
            }
        }
        val resolvedApkUrl = apkUrl ?: return@withContext null
        ReleaseUpdate(
            version = tag.removePrefix("v"),
            tag = tag,
            notes = json.optString("body").trim(),
            apkUrl = resolvedApkUrl,
            apkSize = apkSize,
            sha256Url = shaUrl,
            releasePageUrl = json.optString("html_url"),
        )
    }

    /**
     * Downloads the APK to [updatesDir], verifies SHA-256 against SHA256SUMS.txt (if provided),
     * and returns the verified APK file ready for installation.
     */
    suspend fun downloadAndVerify(
        update: ReleaseUpdate,
        updatesDir: File,
        onProgress: (Float) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        updatesDir.mkdirs()
        // Remove previous downloaded APKs to keep cache minimal.
        updatesDir.listFiles()?.forEach { it.delete() }

        val expectedSha = update.sha256Url?.let { fetchExpectedSha256(it) }
        val tmpFile = File(updatesDir, "rssignal-${update.version}.apk.tmp")
        val finalFile = File(updatesDir, "rssignal-${update.version}.apk")

        val conn = openGet(update.apkUrl)
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.errorStream?.close()
            throw IOException("Failed to download update (HTTP $code).")
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: update.apkSize
        var downloaded = 0L
        conn.inputStream.use { input ->
            tmpFile.outputStream().use { output ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    output.write(buf, 0, read)
                    digest.update(buf, 0, read)
                    downloaded += read
                    if (total > 0) onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                }
            }
        }

        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
        if (expectedSha != null && !actualSha.equals(expectedSha, ignoreCase = true)) {
            tmpFile.delete()
            throw IOException("Downloaded update failed SHA-256 integrity check.")
        }

        if (!tmpFile.renameTo(finalFile)) {
            tmpFile.copyTo(finalFile, overwrite = true)
            tmpFile.delete()
        }
        onProgress(1f)
        finalFile
    }

    private fun fetchExpectedSha256(url: String): String? {
        val conn = openGet(url)
        if (conn.responseCode !in 200..299) {
            conn.errorStream?.close()
            return null
        }
        return parseSha256ForApk(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
    }

    private fun openGet(url: String, accept: String? = null): HttpURLConnection {
        var currentUrl = url
        repeat(MAX_REDIRECTS + 1) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "RSSignal/$currentVersion")
                if (accept != null) setRequestProperty("Accept", accept)
            }
            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                conn.inputStream?.close()
                conn.errorStream?.close()
                if (location.isNullOrBlank()) return conn
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects.")
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L

        internal fun parseSha256ForApk(content: String): String? {
            for (line in content.lineSequence()) {
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size >= 2 && parts[0].length == 64 && parts[1].endsWith(".apk")) {
                    return parts[0].lowercase()
                }
            }
            return null
        }

        fun canInstallPackages(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

        fun unknownSourcesIntent(context: Context): Intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${context.packageName}".toUri(),
        )

        fun installIntent(context: Context, apkFile: File): Intent {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
