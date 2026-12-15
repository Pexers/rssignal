package com.pexers.rssignal.data

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.pexers.rssignal.core.Config
import com.pexers.rssignal.core.parseConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

class DriveAuthException : IOException("Sign in to Google Drive again.")

/**
 * rssignal.json in the hidden Drive app folder (scope drive.appdata: no access to any other file).
 * Same file and rules as the web app, which is what keeps the two in sync.
 */
class Drive(
    private val http: OkHttpClient,
    private val token: String,
    private val store: Store,
    private val filesUrl: String = FILES,
    private val uploadUrl: String = UPLOAD,
) {

    /** The synced config, or null when Drive has none yet. */
    suspend fun read(): Config? = withContext(Dispatchers.IO) {
        store.driveFileId?.let { id -> download(id)?.let { return@withContext it } }
        store.driveFileId = null
        findFile()?.let(::download)
    }

    suspend fun write(config: Config): Unit = withContext(Dispatchers.IO) {
        val body = config.encode().toRequestBody(JSON)
        val id = store.driveFileId
        if (id != null && call(Request.Builder().url("$uploadUrl/$id?uploadType=media").patch(body)) {} != null) return@withContext
        val metadata = JSONObject().put("name", FILE).put("parents", JSONArray().put("appDataFolder")).toString().toRequestBody(JSON)
        val multipart = MultipartBody.Builder().setType(RELATED).addPart(metadata).addPart(body).build()
        store.driveFileId = call(Request.Builder().url("$uploadUrl?uploadType=multipart&fields=id").post(multipart)) {
            JSONObject(it.body.string()).getString("id")
        }
    }

    private fun download(id: String): Config? = call(Request.Builder().url("$filesUrl/$id?alt=media")) { parseConfig(it.body.string()) }

    /** Oldest first: if two devices ever created the file at once, both settle on the same one. */
    private fun findFile(): String? {
        val url = filesUrl.toHttpUrl().newBuilder()
            .addQueryParameter("spaces", "appDataFolder")
            .addQueryParameter("q", "name='$FILE' and trashed=false")
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("orderBy", "createdTime")
            .build()
        val files = call(Request.Builder().url(url)) { JSONObject(it.body.string()).getJSONArray("files") } ?: return null
        return if (files.length() == 0) null else files.getJSONObject(0).getString("id").also { store.driveFileId = it }
    }

    /** Runs a Drive request; null when the file is gone. */
    private fun <T> call(request: Request.Builder, read: (Response) -> T): T? =
        http.newCall(request.header("Authorization", "Bearer $token").build()).execute().use { res ->
            when {
                res.code == 401 -> throw DriveAuthException()
                res.code == 404 -> null
                !res.isSuccessful -> {
                    Log.w(TAG, "Drive request failed: HTTP ${res.code}")
                    throw IOException("Google Drive sync failed.")
                }
                else -> read(res)
            }
        }

    companion object {
        private const val TAG = "RSSignal"
        private const val FILE = "rssignal.json"
        private const val FILES = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val RELATED = "multipart/related".toMediaType()
        private val SCOPES = listOf(Scope("https://www.googleapis.com/auth/drive.appdata"))

        private fun request(account: String? = null): AuthorizationRequest = AuthorizationRequest.builder()
            .setRequestedScopes(SCOPES)
            .apply { if (!account.isNullOrBlank()) setAccount(Account(account, "com.google")) }
            .build()

        /** Asks Google for access from an Activity. When the user still has to approve, the result carries the screen to show. */
        suspend fun authorize(activity: Activity, account: String? = null): AuthorizationResult =
            Identity.getAuthorizationClient(activity).authorize(request(account)).await()

        /** A token without any UI, or null when the user has to approve again. */
        suspend fun token(context: Context, account: String? = null): String? {
            val result = try {
                Identity.getAuthorizationClient(context).authorize(request(account)).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            }
            return if (result.hasResolution()) null else result.accessToken
        }

        /** Turns a Google Play Services authorization failure into a user-friendly message. */
        fun authError(error: Throwable?): String {
            if (error is ApiException) {
                Log.w(TAG, "Drive authorization failed: code=${error.statusCode} msg=${error.status.statusMessage}", error)
            } else if (error != null) {
                Log.w(TAG, "Drive authorization failed", error)
            }
            return when {
                error !is ApiException -> "Couldn’t connect to Google Drive."
                error.statusCode == CommonStatusCodes.NETWORK_ERROR ->
                    "Couldn’t reach Google. Check your connection and try again."
                error.statusCode == CommonStatusCodes.CANCELED ->
                    "Google Drive sign-in was canceled."
                else -> "Couldn’t connect to Google Drive. Please try again."
            }
        }
    }
}
