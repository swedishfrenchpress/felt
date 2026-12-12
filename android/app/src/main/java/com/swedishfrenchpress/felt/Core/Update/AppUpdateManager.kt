package com.swedishfrenchpress.felt.Core.Update

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Persistence seam for update preferences, throttling, and dismissed releases. */
interface AppUpdateSettingsStore {
    var autoUpdateCheckEnabled: Boolean
    var lastUpdateCheckEpochMillis: Long?
    var dismissedUpdateVersionCode: Int?
}

/** One-shot messages emitted only after a user-initiated check in Settings. */
sealed interface UpdateCheckFeedback {
    data object UpToDate : UpdateCheckFeedback
    data class Failed(val message: String) : UpdateCheckFeedback
}

/** Lifecycle of the in-app APK updater. */
sealed interface AppUpdatePhase {
    data object Idle : AppUpdatePhase
    data object Checking : AppUpdatePhase
    data class UpdateAvailable(val update: AppUpdateManifest) : AppUpdatePhase
    data class Downloading(
        val update: AppUpdateManifest,
        val downloadedBytes: Long,
        val totalBytes: Long?,
    ) : AppUpdatePhase {
        val fraction: Float?
            get() = totalBytes?.takeIf { it > 0L }?.let {
                (downloadedBytes.toFloat() / it).coerceIn(0f, 1f)
            }
    }
    data class Verifying(val update: AppUpdateManifest) : AppUpdatePhase
    data class PermissionRequired(val update: AppUpdateManifest, val apkFile: File) : AppUpdatePhase
    data class ReadyToInstall(val update: AppUpdateManifest, val apkFile: File) : AppUpdatePhase
    data class Failed(val message: String, val update: AppUpdateManifest? = null) : AppUpdatePhase
}

data class AppUpdateState(
    val phase: AppUpdatePhase = AppUpdatePhase.Idle,
    /** Latest remote release newer than the running app, even if the prompt was dismissed. */
    val availableUpdate: AppUpdateManifest? = null,
    /** True while the update sheet should be presented to the user. */
    val promptVisible: Boolean = false,
    val lastCheckedEpochMillis: Long? = null,
) {
    val isBusy: Boolean
        get() = phase is AppUpdatePhase.Downloading || phase is AppUpdatePhase.Verifying
}

/**
 * Coordinates automatic and manual APK update checks, streaming downloads,
 * SHA-256 + signing-key verification, install-permission handoff, and dismissal
 * tracking.
 */
class AppUpdateManager(
    private val settingsStore: AppUpdateSettingsStore,
    private val transport: AppUpdateTransport,
    private val installer: ApkInstaller,
    private val updatesDir: File,
    private val manifestUrl: String,
    private val currentVersionCode: Int,
    private val checkAutomatically: Boolean = true,
    private val autoCheckIntervalMillis: Long = DEFAULT_AUTO_CHECK_INTERVAL_MS,
    private val failureRetryIntervalMillis: Long = DEFAULT_FAILURE_RETRY_INTERVAL_MS,
    private val nowEpochMillis: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val mutableState = MutableStateFlow(
        AppUpdateState(lastCheckedEpochMillis = settingsStore.lastUpdateCheckEpochMillis),
    )
    val state: StateFlow<AppUpdateState> = mutableState.asStateFlow()

    private val mutableFeedback = MutableSharedFlow<UpdateCheckFeedback>(extraBufferCapacity = 1)
    val feedback: SharedFlow<UpdateCheckFeedback> = mutableFeedback.asSharedFlow()

    private var activeCheckJob: Job? = null
    private var activeDownloadJob: Job? = null
    private var lastAutoFailureEpochMillis: Long? = null

    /**
     * Checks for a newer release when the app enters the foreground.
     *
     * Respects [checkAutomatically], the user's auto-check setting, the 6-hour
     * check throttle, and previously dismissed versions. Network failures are
     * silent so offline launches are never disturbed.
     */
    fun checkOnAppOpen() {
        if (!checkAutomatically || !settingsStore.autoUpdateCheckEnabled) return
        if (manifestUrl.isBlank()) return
        val current = mutableState.value
        if (current.isBusy || current.promptVisible || activeCheckJob?.isActive == true) return

        val now = nowEpochMillis()
        val lastChecked = settingsStore.lastUpdateCheckEpochMillis
        if (lastChecked != null && now - lastChecked < autoCheckIntervalMillis) return
        val lastFailure = lastAutoFailureEpochMillis
        if (lastFailure != null && now - lastFailure < failureRetryIntervalMillis) return

        activeCheckJob = scope.launch {
            runCheck(userInitiated = false)
        }
    }

    /**
     * Runs an immediate update check from Settings, bypassing the throttle and
     * reopening the update sheet even if this version was previously dismissed.
     */
    fun checkNow() {
        if (manifestUrl.isBlank()) {
            mutableFeedback.tryEmit(UpdateCheckFeedback.Failed("Update checks aren't configured for this build."))
            return
        }
        val current = mutableState.value
        if (current.isBusy) {
            mutableState.value = current.copy(promptVisible = true)
            return
        }
        if (activeCheckJob?.isActive == true) return
        activeCheckJob = scope.launch {
            runCheck(userInitiated = true)
        }
    }

    /** Re-opens the update sheet when an update is already known (e.g. after "Later"). */
    fun presentAvailableUpdate() {
        val update = mutableState.value.availableUpdate ?: return
        val currentPhase = mutableState.value.phase
        val nextPhase = if (currentPhase is AppUpdatePhase.Idle || currentPhase is AppUpdatePhase.Failed) {
            AppUpdatePhase.UpdateAvailable(update)
        } else {
            currentPhase
        }
        mutableState.value = mutableState.value.copy(
            phase = nextPhase,
            promptVisible = true,
        )
    }

    /**
     * Hides the update sheet. When an update was offered and not installed,
     * remembers its version code so automatic checks won't re-prompt for the
     * same release.
     */
    fun dismissPrompt() {
        val current = mutableState.value
        if (current.isBusy) return
        val dismissedVersion = current.availableUpdate?.versionCode
        if (dismissedVersion != null) {
            settingsStore.dismissedUpdateVersionCode = dismissedVersion
        }
        val nextPhase = when (current.phase) {
            is AppUpdatePhase.Failed,
            is AppUpdatePhase.PermissionRequired,
            is AppUpdatePhase.ReadyToInstall -> {
                current.availableUpdate?.let { AppUpdatePhase.UpdateAvailable(it) }
                    ?: AppUpdatePhase.Idle
            }
            else -> current.phase
        }
        mutableState.value = current.copy(
            phase = nextPhase,
            promptVisible = false,
        )
    }

    /** Downloads (or reuses a verified cached APK), verifies, and hands off to Android's installer. */
    fun startDownload() {
        val update = mutableState.value.availableUpdate ?: return
        if (activeDownloadJob?.isActive == true) return

        activeDownloadJob = scope.launch {
            val targetFile = apkFileFor(update.versionCode)
            // Reuse an already-downloaded file only if both its digest and
            // signing certificate still pass verification.
            val cachedValid = withContext(Dispatchers.IO) {
                targetFile.isFile &&
                    runCatching { sha256OfFile(targetFile) }.getOrNull() == update.sha256 &&
                    installer.verifyApkForUpdate(targetFile, update.versionCode) is ApkVerificationResult.Valid
            }
            if (cachedValid) {
                proceedToInstall(update, targetFile)
                return@launch
            }

            withContext(Dispatchers.IO) { cleanUpdatesDir(keep = null) }
            mutableState.value = mutableState.value.copy(
                phase = AppUpdatePhase.Downloading(
                    update = update,
                    downloadedBytes = 0L,
                    totalBytes = update.apkSizeBytes,
                ),
                promptVisible = true,
            )

            val downloadedSha = try {
                transport.downloadApk(
                    url = update.apkUrl,
                    destination = targetFile,
                    onProgress = { downloaded, total ->
                        val existing = mutableState.value
                        if (existing.phase is AppUpdatePhase.Downloading) {
                            mutableState.value = existing.copy(
                                phase = AppUpdatePhase.Downloading(
                                    update = update,
                                    downloadedBytes = downloaded,
                                    totalBytes = total ?: update.apkSizeBytes,
                                ),
                            )
                        }
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                withContext(Dispatchers.IO) { targetFile.delete() }
                mutableState.value = mutableState.value.copy(
                    phase = AppUpdatePhase.Failed(
                        message = "Couldn't download the update. Check your connection and try again.",
                        update = update,
                    ),
                )
                return@launch
            }

            mutableState.value = mutableState.value.copy(
                phase = AppUpdatePhase.Verifying(update),
            )

            if (!downloadedSha.equals(update.sha256, ignoreCase = true)) {
                withContext(Dispatchers.IO) { targetFile.delete() }
                mutableState.value = mutableState.value.copy(
                    phase = AppUpdatePhase.Failed(
                        message = "The downloaded update didn't pass verification.",
                        update = update,
                    ),
                )
                return@launch
            }

            val verification = withContext(Dispatchers.IO) {
                installer.verifyApkForUpdate(targetFile, update.versionCode)
            }
            when (verification) {
                is ApkVerificationResult.Valid -> proceedToInstall(update, targetFile)
                is ApkVerificationResult.Invalid -> {
                    withContext(Dispatchers.IO) { targetFile.delete() }
                    mutableState.value = mutableState.value.copy(
                        phase = AppUpdatePhase.Failed(
                            message = verification.message,
                            update = update,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Cancels an in-flight download job immediately while keeping the sheet
     * visible so the caller can finish its hide animation before calling
     * [finishCancelDownload].
     */
    fun abortDownloadJob() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
    }

    /** Aborts an in-flight download, hides the sheet, and deletes partial files. */
    fun cancelDownload() {
        abortDownloadJob()
        val current = mutableState.value
        val update = current.availableUpdate
        mutableState.value = current.copy(
            phase = update?.let { AppUpdatePhase.UpdateAvailable(it) } ?: AppUpdatePhase.Idle,
            promptVisible = false,
        )
        scope.launch(Dispatchers.IO) { cleanUpdatesDir(keep = null) }
    }

    /** Opens Android's "Install unknown apps" settings screen for felt. */
    fun openInstallPermissionSettings() {
        if (!installer.openInstallPermissionSettings()) {
            val update = mutableState.value.availableUpdate
            mutableState.value = mutableState.value.copy(
                phase = AppUpdatePhase.Failed(
                    message = "Couldn't open Android install settings.",
                    update = update,
                ),
            )
        }
    }

    /**
     * Called when the activity resumes. If the user just granted "Install
     * unknown apps" permission, immediately hands the verified APK to Android's
     * installer.
     */
    fun resumeInstallIfPermitted() {
        val phase = mutableState.value.phase as? AppUpdatePhase.PermissionRequired ?: return
        if (!installer.canRequestPackageInstalls()) return
        scope.launch {
            val stillValid = withContext(Dispatchers.IO) {
                phase.apkFile.isFile &&
                    runCatching { sha256OfFile(phase.apkFile) }.getOrNull()
                        ?.equals(phase.update.sha256, ignoreCase = true) == true &&
                    installer.verifyApkForUpdate(phase.apkFile, phase.update.versionCode) is ApkVerificationResult.Valid
            }
            if (stillValid) {
                proceedToInstall(phase.update, phase.apkFile)
            } else {
                withContext(Dispatchers.IO) { phase.apkFile.delete() }
                mutableState.value = mutableState.value.copy(
                    phase = AppUpdatePhase.Failed(
                        message = "The update file is no longer available. Download it again.",
                        update = phase.update,
                    ),
                )
            }
        }
    }

    /**
     * Re-launches Android's installer if the user closed it from
     * [AppUpdatePhase.ReadyToInstall], re-verifying the cached APK's SHA-256
     * digest and signing certificate before handoff.
     */
    fun launchPendingInstall() {
        val phase = mutableState.value.phase as? AppUpdatePhase.ReadyToInstall ?: return
        scope.launch {
            val stillValid = withContext(Dispatchers.IO) {
                phase.apkFile.isFile &&
                    runCatching { sha256OfFile(phase.apkFile) }.getOrNull()
                        ?.equals(phase.update.sha256, ignoreCase = true) == true &&
                    installer.verifyApkForUpdate(phase.apkFile, phase.update.versionCode) is ApkVerificationResult.Valid
            }
            if (stillValid) {
                proceedToInstall(phase.update, phase.apkFile)
            } else {
                withContext(Dispatchers.IO) { phase.apkFile.delete() }
                mutableState.value = mutableState.value.copy(
                    phase = AppUpdatePhase.Failed(
                        message = "The update file is no longer valid. Download it again.",
                        update = phase.update,
                    ),
                )
            }
        }
    }

    private fun proceedToInstall(update: AppUpdateManifest, apkFile: File) {
        if (!installer.canRequestPackageInstalls()) {
            mutableState.value = mutableState.value.copy(
                phase = AppUpdatePhase.PermissionRequired(update, apkFile),
                promptVisible = true,
            )
            return
        }
        val launched = installer.launchInstall(apkFile)
        if (launched) {
            mutableState.value = mutableState.value.copy(
                phase = AppUpdatePhase.ReadyToInstall(update, apkFile),
                promptVisible = true,
            )
        } else {
            mutableState.value = mutableState.value.copy(
                phase = AppUpdatePhase.Failed(
                    message = "Couldn't open Android's package installer.",
                    update = update,
                ),
            )
        }
    }

    private suspend fun runCheck(userInitiated: Boolean) {
        if (userInitiated) {
            mutableState.value = mutableState.value.copy(phase = AppUpdatePhase.Checking)
        }
        val manifest = try {
            transport.fetchManifest(manifestUrl)
        } catch (cancelled: CancellationException) {
            if (userInitiated) {
                val available = mutableState.value.availableUpdate
                mutableState.value = mutableState.value.copy(
                    phase = available?.let { AppUpdatePhase.UpdateAvailable(it) } ?: AppUpdatePhase.Idle,
                )
            }
            throw cancelled
        } catch (error: Throwable) {
            val now = nowEpochMillis()
            if (!userInitiated) {
                lastAutoFailureEpochMillis = now
            } else {
                val available = mutableState.value.availableUpdate
                mutableState.value = mutableState.value.copy(
                    phase = available?.let { AppUpdatePhase.UpdateAvailable(it) } ?: AppUpdatePhase.Idle,
                )
                mutableFeedback.tryEmit(
                    UpdateCheckFeedback.Failed("Couldn't check for updates. Try again later."),
                )
            }
            return
        }

        val now = nowEpochMillis()
        settingsStore.lastUpdateCheckEpochMillis = now
        lastAutoFailureEpochMillis = null

        if (manifest.versionCode > currentVersionCode) {
            val dismissed = settingsStore.dismissedUpdateVersionCode
            val shouldPrompt = userInitiated || dismissed == null || manifest.versionCode > dismissed
            mutableState.value = mutableState.value.copy(
                phase = AppUpdatePhase.UpdateAvailable(manifest),
                availableUpdate = manifest,
                promptVisible = shouldPrompt || mutableState.value.promptVisible,
                lastCheckedEpochMillis = now,
            )
        } else {
            withContext(Dispatchers.IO) { cleanUpdatesDir(keep = null) }
            mutableState.value = AppUpdateState(
                phase = AppUpdatePhase.Idle,
                availableUpdate = null,
                promptVisible = false,
                lastCheckedEpochMillis = now,
            )
            if (userInitiated) {
                mutableFeedback.tryEmit(UpdateCheckFeedback.UpToDate)
            }
        }
    }

    private fun apkFileFor(versionCode: Int): File =
        File(updatesDir, "felt-update-$versionCode.apk")

    private fun cleanUpdatesDir(keep: File?) {
        if (!updatesDir.isDirectory) return
        updatesDir.listFiles()?.forEach { file ->
            if (keep == null || file.absolutePath != keep.absolutePath) {
                file.delete()
            }
        }
    }

    companion object {
        const val DIRECTORY_NAME = "updates"
        const val DEFAULT_AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1_000L
        const val DEFAULT_FAILURE_RETRY_INTERVAL_MS = 15L * 60L * 1_000L
    }
}
