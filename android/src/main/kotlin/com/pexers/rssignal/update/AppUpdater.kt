package com.pexers.rssignal.update

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import com.pexers.rssignal.core.isNewerVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

data class ReleaseUpdate(
    val version: String,
    val tag: String,
    val notes: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val apkSha256: String?,
    val sha256Url: String?,
    val releasePageUrl: String,
) {
    fun toJson(): String = JSONObject()
        .put("version", version)
        .put("tag", tag)
        .put("notes", notes)
        .put("apkName", apkName)
        .put("apkUrl", apkUrl)
        .put("apkSize", apkSize)
        .putOpt("apkSha256", apkSha256)
        .putOpt("sha256Url", sha256Url)
        .put("releasePageUrl", releasePageUrl)
        .toString()

    companion object {
        fun fromJson(raw: String?): ReleaseUpdate? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val o = JSONObject(raw)
                val version = o.optString("version").trim()
                val tag = o.optString("tag").trim()
                val apkUrl = o.optString("apkUrl").trim()
                if (version.isEmpty() || tag.isEmpty() || apkUrl.isEmpty()) return null
                ReleaseUpdate(
                    version = version,
                    tag = tag,
                    notes = o.optString("notes"),
                    apkName = o.optString("apkName").ifBlank { "$version.apk" },
                    apkUrl = apkUrl,
                    apkSize = o.optLong("apkSize", 0L),
                    apkSha256 = o.optNullableString("apkSha256"),
                    sha256Url = o.optNullableString("sha256Url"),
                    releasePageUrl = o.optString("releasePageUrl"),
                )
            }.getOrNull()
        }

        private fun JSONObject.optNullableString(key: String): String? =
            if (isNull(key)) null else optString(key).trim().ifEmpty { null }
    }
}

sealed interface CheckResult {
    data class Available(val release: ReleaseUpdate, val etag: String?) : CheckResult
    data class UpToDate(val etag: String?) : CheckResult
    data object NotModified : CheckResult
}

/**
 * Checks GitHub Releases for strictly newer SemVer APKs using conditional ETag requests,
 * downloads the APK with cancellation-safe streaming, and enforces fail-closed SHA-256 verification.
 */
class AppUpdater(
    private val repo: String,
    val currentVersion: String,
    val appName: String,
    private val latestReleaseUrl: String = "https://api.github.com/repos/$repo/releases/latest",
) {
    suspend fun checkForUpdate(etag: String? = null): CheckResult = withContext(Dispatchers.IO) {
        val conn = openGet(
            url = latestReleaseUrl,
            accept = "application/vnd.github+json",
            etag = etag,
            githubApi = true,
        )
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return@withContext CheckResult.NotModified
            }
            if (code == HttpURLConnection.HTTP_FORBIDDEN || code == 429) {
                conn.closeErrorQuietly()
                throw IOException("Update check rate-limited. Please try again later.")
            }
            if (code !in 200..299) {
                conn.closeErrorQuietly()
                throw IOException("Could not check for updates (HTTP $code).")
            }

            val responseEtag = conn.getHeaderField("ETag")?.trim()?.ifEmpty { null }
            val json = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            val tag = json.optString("tag_name").trim()
            if (!isNewerVersion(currentVersion, tag)) {
                return@withContext CheckResult.UpToDate(responseEtag)
            }

            val assets = json.optJSONArray("assets") ?: JSONArray()
            val preferredApk = "${appName.lowercase()}.apk"
            var apkName: String? = null
            var apkUrl: String? = null
            var apkSize = 0L
            var apkDigest: String? = null
            var shaUrl: String? = null

            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name").trim()
                val url = asset.optString("browser_download_url").trim()
                if (url.isEmpty() || !isAllowedUrl(url)) continue

                if (name.endsWith(".apk", ignoreCase = true)) {
                    val isPreferred = name.equals(preferredApk, ignoreCase = true)
                    if (apkUrl == null || isPreferred) {
                        apkName = name
                        apkUrl = url
                        apkSize = asset.optLong("size", 0L)
                        apkDigest = parseGitHubDigest(asset.optString("digest"))
                    }
                } else if (name == "SHA256SUMS.txt") {
                    shaUrl = url
                }
            }

            val resolvedApkUrl = apkUrl ?: return@withContext CheckResult.UpToDate(responseEtag)
            val release = ReleaseUpdate(
                version = tag.removePrefix("v"),
                tag = tag,
                notes = json.optString("body").trim(),
                apkName = apkName ?: preferredApk,
                apkUrl = resolvedApkUrl,
                apkSize = apkSize,
                apkSha256 = apkDigest,
                sha256Url = shaUrl,
                releasePageUrl = json.optString("html_url").trim(),
            )
            CheckResult.Available(release, responseEtag)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadAndVerify(
        update: ReleaseUpdate,
        updatesDir: File,
        onProgress: (Float) -> Unit = {},
        onVerifying: () -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        if (!isAllowedUrl(update.apkUrl)) {
            throw IOException("Refusing to download update over an insecure URL.")
        }

        updatesDir.mkdirs()
        updatesDir.listFiles()?.forEach { it.delete() }

        val expectedSha = resolveExpectedSha256(update)
            ?: throw IOException("Could not verify update checksum.")

        val safeVersion = update.version.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val prefix = appName.lowercase()
        val tmpFile = File(updatesDir, "$prefix-$safeVersion.apk.tmp")
        val finalFile = File(updatesDir, "$prefix-$safeVersion.apk")

        val conn = openGet(update.apkUrl)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.closeErrorQuietly()
                throw IOException("Failed to download update (HTTP $code).")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: update.apkSize
            var downloaded = 0L
            var lastReported = -1f

            conn.inputStream.use { input ->
                tmpFile.outputStream().use { output ->
                    val buf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        digest.update(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val frac = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            if (frac - lastReported >= 0.01f || frac >= 1f) {
                                lastReported = frac
                                onProgress(frac)
                            }
                        }
                    }
                }
            }

            if (downloaded <= 0L) {
                tmpFile.delete()
                throw IOException("Downloaded update file is empty.")
            }

            onVerifying()
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                tmpFile.delete()
                throw IOException("Downloaded update failed SHA-256 integrity check.")
            }

            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }
            onProgress(1f)
            finalFile
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        } finally {
            conn.disconnect()
        }
    }

    private fun resolveExpectedSha256(update: ReleaseUpdate): String? {
        update.apkSha256?.takeIf(::isValidSha256)?.let { return it.lowercase() }
        val shaUrl = update.sha256Url ?: return null
        if (!isAllowedUrl(shaUrl)) throw IOException("Refusing to fetch checksum over an insecure URL.")
        val conn = openGet(shaUrl)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.closeErrorQuietly()
                throw IOException("Could not download SHA-256 checksum (HTTP $code).")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parseSha256ForApk(body, update.apkName)
        } finally {
            conn.disconnect()
        }
    }

    private fun openGet(
        url: String,
        accept: String? = null,
        etag: String? = null,
        githubApi: Boolean = false,
    ): HttpURLConnection {
        var currentUri = URI.create(url)
        val requireHttps = currentUri.scheme.equals("https", ignoreCase = true)
        repeat(MAX_REDIRECTS + 1) {
            if (!isAllowedUrl(currentUri.toString()) || (requireHttps && !currentUri.scheme.equals("https", ignoreCase = true))) {
                throw IOException("Refusing insecure redirect.")
            }
            val conn = (currentUri.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "$appName/$currentVersion")
                if (accept != null) setRequestProperty("Accept", accept)
                if (githubApi) setRequestProperty("X-GitHub-Api-Version", GITHUB_API_VERSION)
                if (!etag.isNullOrBlank()) setRequestProperty("If-None-Match", etag)
            }
            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                conn.closeErrorQuietly()
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("Invalid redirect response.")
                currentUri = currentUri.resolve(location)
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects.")
    }

    private fun HttpURLConnection.closeErrorQuietly() {
        try {
            errorStream?.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 5
        private const val BUFFER_SIZE = 64 * 1024
        private const val GITHUB_API_VERSION = "2022-11-28"
        private const val PLAY_STORE_PACKAGE = "com.android.vending"
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val SHA256_RE = Regex("^[0-9a-fA-F]{64}$")
        private val GITHUB_DIGEST_RE = Regex("^sha256:([0-9a-fA-F]{64})$", RegexOption.IGNORE_CASE)
        private val FULL_CHANGELOG_LINE_RE = Regex("""^\*{0,2}Full Changelog\*{0,2}:\s*https?://\S+$""", RegexOption.IGNORE_CASE)
        const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L

        internal fun isValidSha256(hash: String): Boolean = SHA256_RE.matches(hash)

        internal fun parseGitHubDigest(digest: String?): String? {
            val match = GITHUB_DIGEST_RE.matchEntire(digest?.trim().orEmpty()) ?: return null
            return match.groupValues[1].lowercase()
        }

        internal fun parseSha256ForApk(content: String, preferredApkName: String? = null): String? {
            var fallback: String? = null
            for (line in content.lineSequence()) {
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size < 2 || !isValidSha256(parts[0])) continue
                val fileName = parts[1].removePrefix("*").substringAfterLast('/')
                if (!fileName.endsWith(".apk", ignoreCase = true)) continue
                val hash = parts[0].lowercase()
                if (preferredApkName != null && fileName.equals(preferredApkName, ignoreCase = true)) {
                    return hash
                }
                if (fallback == null) fallback = hash
            }
            return fallback
        }

        internal fun isAllowedUrl(rawUrl: String): Boolean {
            val uri = runCatching { URI.create(rawUrl) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme == "https") return true
            val host = uri.host?.lowercase()
            return scheme == "http" && (host == "127.0.0.1" || host == "localhost")
        }

        fun formatReleaseNotes(raw: String, appName: String): String {
            val cleaned = raw.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !FULL_CHANGELOG_LINE_RE.matches(it) }
                .map { line ->
                    line
                        .replace(Regex("^#{1,6}\\s+"), "")
                        .replace(Regex("^[-*]\\s+"), "• ")
                        .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
                        .replace(Regex("""\s+in\s+https?://\S+$"""), "")
                }
                .joinToString("\n")
                .trim()
            return cleaned.ifEmpty { "A newer version of $appName is ready to install." }
        }

        fun isPlayStoreInstall(context: Context): Boolean = runCatching {
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstallerPackageName(context.packageName)
            }
            installer == PLAY_STORE_PACKAGE
        }.getOrDefault(false)

        fun canInstallPackages(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

        fun unknownSourcesIntent(context: Context): Intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${context.packageName}".toUri(),
        )
    }
}
