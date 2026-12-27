package com.pexers.rssignal.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import com.pexers.rssignal.app
import com.pexers.rssignal.core.isNewerVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

interface UpdateCache {
    var lastUpdateCheck: Long
    var updateReleaseEtag: String?
    var cachedUpdateJson: String?
}

enum class UpdatePhase {
    IDLE,
    DOWNLOADING,
    VERIFYING,
    INSTALLING,
}

data class UpdateUiState(
    val available: ReleaseUpdate? = null,
    val dialogOpen: Boolean = false,
    val checking: Boolean = false,
    val manualMessage: String? = null,
    val manualError: Boolean = false,
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val progress: Float = 0f,
    val error: String? = null,
    val pendingConfirmation: Intent? = null,
    val needsInstallPermission: Boolean = false,
) {
    val busy: Boolean get() = phase != UpdatePhase.IDLE
}

/**
 * Coordinates periodic update checks, cached release persistence, SHA-256 verified downloads,
 * and modern PackageInstaller sessions across Activity recreations.
 */
class UpdateManager(
    private val context: Context,
    val updater: AppUpdater,
    private val cache: UpdateCache,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val autoChecking = AtomicBoolean(false)
    @Volatile
    private var activeSessionId = NO_SESSION

    private val _state = MutableStateFlow(UpdateUiState(available = restoreCachedUpdate()))
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    val isManagedByPlayStore: Boolean
        get() = AppUpdater.isPlayStoreInstall(context)

    fun onAppForeground() {
        if (isManagedByPlayStore) {
            clearCachedUpdate()
            return
        }
        val restored = restoreCachedUpdate()
        if (_state.value.available != restored && !_state.value.busy) {
            _state.update { it.copy(available = restored) }
        }
        if (restored == null) cleanupStaleApksAsync()

        val now = nowMs()
        if (now - cache.lastUpdateCheck < AppUpdater.AUTO_CHECK_INTERVAL_MS) return
        if (_state.value.checking || _state.value.busy || !autoChecking.compareAndSet(false, true)) return

        scope.launch {
            try {
                when (val result = updater.checkForUpdate(cache.updateReleaseEtag)) {
                    is CheckResult.Available -> {
                        cache.lastUpdateCheck = nowMs()
                        cache.updateReleaseEtag = result.etag
                        cache.cachedUpdateJson = result.release.toJson()
                        _state.update { it.copy(available = result.release) }
                    }
                    is CheckResult.UpToDate -> {
                        cache.lastUpdateCheck = nowMs()
                        cache.updateReleaseEtag = result.etag
                        cache.cachedUpdateJson = null
                        _state.update { it.copy(available = null) }
                    }
                    CheckResult.NotModified -> {
                        cache.lastUpdateCheck = nowMs()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep lastUpdateCheck unchanged so the next foreground visit retries once online.
            } finally {
                autoChecking.set(false)
            }
        }
    }

    fun checkNow(onUpdateFound: () -> Unit = {}) {
        if (isManagedByPlayStore || _state.value.checking || _state.value.busy) return
        _state.update { it.copy(checking = true, manualMessage = null, manualError = false) }
        scope.launch {
            try {
                when (val result = updater.checkForUpdate(cache.updateReleaseEtag)) {
                    is CheckResult.Available -> {
                        cache.lastUpdateCheck = nowMs()
                        cache.updateReleaseEtag = result.etag
                        cache.cachedUpdateJson = result.release.toJson()
                        _state.update {
                            it.copy(
                                checking = false,
                                available = result.release,
                                dialogOpen = true,
                                error = null,
                                manualMessage = null,
                                manualError = false,
                            )
                        }
                        onUpdateFound()
                    }
                    CheckResult.NotModified -> {
                        cache.lastUpdateCheck = nowMs()
                        val cached = restoreCachedUpdate()
                        if (cached != null) {
                            _state.update {
                                it.copy(
                                    checking = false,
                                    available = cached,
                                    dialogOpen = true,
                                    error = null,
                                    manualMessage = null,
                                    manualError = false,
                                )
                            }
                            onUpdateFound()
                        } else {
                            _state.update {
                                it.copy(
                                    checking = false,
                                    available = null,
                                    manualMessage = "${updater.appName} is up to date (${updater.currentVersion}).",
                                    manualError = false,
                                )
                            }
                        }
                    }
                    is CheckResult.UpToDate -> {
                        cache.lastUpdateCheck = nowMs()
                        cache.updateReleaseEtag = result.etag
                        cache.cachedUpdateJson = null
                        _state.update {
                            it.copy(
                                checking = false,
                                available = null,
                                manualMessage = "${updater.appName} is up to date (${updater.currentVersion}).",
                                manualError = false,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        checking = false,
                        manualMessage = e.message ?: "Could not check for updates.",
                        manualError = true,
                    )
                }
            }
        }
    }

    fun openDialog() {
        if (_state.value.available == null) return
        _state.update { it.copy(dialogOpen = true, error = null) }
    }

    fun dismissDialog() {
        if (_state.value.busy) return
        _state.update { it.copy(dialogOpen = false, error = null) }
    }

    fun clearManualMessage() {
        _state.update { it.copy(manualMessage = null, manualError = false) }
    }

    fun startUpdate() {
        val update = _state.value.available ?: return
        if (_state.value.busy) return
        if (!AppUpdater.canInstallPackages(context)) {
            _state.update { it.copy(needsInstallPermission = true, error = null) }
            return
        }
        downloadAndCommit(update)
    }

    fun consumeInstallPermissionRequest() {
        _state.update { it.copy(needsInstallPermission = false) }
    }

    fun onInstallPermissionResult(granted: Boolean) {
        if (granted) {
            startUpdate()
        } else {
            _state.update { it.copy(error = "Allow installing updates in Settings to continue.") }
        }
    }

    fun consumePendingConfirmation(): Intent? {
        var pending: Intent? = null
        _state.update { current ->
            pending = current.pendingConfirmation
            current.copy(pendingConfirmation = null)
        }
        return pending
    }

    fun onConfirmationLaunchFailed() {
        activeSessionId = NO_SESSION
        _state.update { it.copy(phase = UpdatePhase.IDLE, error = "Could not open the system installer.") }
    }

    fun onActivityResumed() {
        val current = _state.value
        val sessionId = activeSessionId
        if (current.phase != UpdatePhase.INSTALLING || current.pendingConfirmation != null || sessionId == NO_SESSION) {
            return
        }
        scope.launch {
            delay(STALE_SESSION_GRACE_MS)
            if (activeSessionId == sessionId && _state.value.phase == UpdatePhase.INSTALLING && _state.value.pendingConfirmation == null) {
                val active = runCatching { context.packageManager.packageInstaller.getSessionInfo(sessionId) != null }
                    .getOrDefault(false)
                if (!active) {
                    activeSessionId = NO_SESSION
                    _state.update { it.copy(phase = UpdatePhase.IDLE) }
                }
            }
        }
    }

    fun onInstallResult(status: Int, confirmIntent: Intent?, message: String?) {
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (confirmIntent != null) {
                    _state.update { it.copy(pendingConfirmation = confirmIntent) }
                } else {
                    activeSessionId = NO_SESSION
                    _state.update { it.copy(phase = UpdatePhase.IDLE, error = "Could not open the system installer.") }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                activeSessionId = NO_SESSION
                cache.cachedUpdateJson = null
                _state.update {
                    it.copy(
                        available = null,
                        dialogOpen = false,
                        phase = UpdatePhase.IDLE,
                        progress = 0f,
                        error = null,
                        pendingConfirmation = null,
                    )
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                activeSessionId = NO_SESSION
                _state.update { it.copy(phase = UpdatePhase.IDLE, error = null, pendingConfirmation = null) }
            }
            else -> {
                activeSessionId = NO_SESSION
                _state.update {
                    it.copy(
                        phase = UpdatePhase.IDLE,
                        error = installErrorMessage(status, message),
                        pendingConfirmation = null,
                    )
                }
            }
        }
    }

    private fun downloadAndCommit(update: ReleaseUpdate) {
        _state.update { it.copy(phase = UpdatePhase.DOWNLOADING, progress = 0f, error = null, pendingConfirmation = null) }
        scope.launch {
            var apkFile: File? = null
            try {
                val downloaded = updater.downloadAndVerify(
                    update = update,
                    updatesDir = File(context.cacheDir, UPDATES_DIR),
                    onProgress = { frac -> _state.update { it.copy(progress = frac) } },
                    onVerifying = { _state.update { it.copy(phase = UpdatePhase.VERIFYING) } },
                )
                apkFile = downloaded
                _state.update { it.copy(phase = UpdatePhase.INSTALLING, progress = 1f) }
                commitPackageSession(downloaded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                activeSessionId = NO_SESSION
                _state.update {
                    it.copy(
                        phase = UpdatePhase.IDLE,
                        error = e.message ?: "Update failed.",
                        pendingConfirmation = null,
                    )
                }
            } finally {
                apkFile?.delete()
            }
        }
    }

    private suspend fun commitPackageSession(apkFile: File) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        for (existing in installer.mySessions) {
            try {
                installer.abandonSession(existing.sessionId)
            } catch (_: SecurityException) {
            }
        }

        val apkLength = apkFile.length()
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apkLength)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
            }
        }

        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("base.apk", 0L, apkLength).use { out ->
                apkFile.inputStream().use { input ->
                    input.copyTo(out, bufferSize = COPY_BUFFER_SIZE)
                }
                session.fsync(out)
            }

            // Explicit component intent is required with FLAG_MUTABLE on Android 14+.
            val callbackIntent = Intent(context, InstallResultReceiver::class.java).apply {
                action = InstallResultReceiver.ACTION_INSTALL_RESULT
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)

            activeSessionId = sessionId
            session.commit(pendingIntent.intentSender)
        } catch (t: Throwable) {
            activeSessionId = NO_SESSION
            try {
                session.abandon()
            } catch (_: Exception) {
            }
            throw t
        } finally {
            try {
                session.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun restoreCachedUpdate(): ReleaseUpdate? {
        val cached = ReleaseUpdate.fromJson(cache.cachedUpdateJson) ?: return null
        if (isNewerVersion(updater.currentVersion, cached.tag)) return cached
        cache.cachedUpdateJson = null
        return null
    }

    private fun clearCachedUpdate() {
        cache.cachedUpdateJson = null
        _state.update { it.copy(available = null, dialogOpen = false) }
    }

    private fun cleanupStaleApksAsync() {
        scope.launch(Dispatchers.IO) {
            val dir = File(context.cacheDir, UPDATES_DIR)
            if (dir.isDirectory) dir.listFiles()?.forEach { it.delete() }
        }
    }

    companion object {
        private const val UPDATES_DIR = "updates"
        private const val COPY_BUFFER_SIZE = 64 * 1024
        private const val NO_SESSION = -1
        private const val STALE_SESSION_GRACE_MS = 1_500L

        internal fun installErrorMessage(status: Int, rawMessage: String?): String = when (status) {
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "This update is signed with a different key than the installed app."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage space to install the update."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This update is not compatible with this device."
            PackageInstaller.STATUS_FAILURE_INVALID -> "The downloaded update package is invalid."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Installation was blocked by device settings."
            else -> rawMessage?.trim()?.ifEmpty { null } ?: "Installation failed."
        }
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_RESULT) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val confirmIntent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        context.app.updates.onInstallResult(status, confirmIntent, message)
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "com.pexers.rssignal.action.INSTALL_UPDATE_RESULT"
    }
}
