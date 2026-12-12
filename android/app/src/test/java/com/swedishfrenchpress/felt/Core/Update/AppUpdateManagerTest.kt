package com.swedishfrenchpress.felt.Core.Update

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppUpdateManagerTest {
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("felt-update-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `auto check detects newer version and prompts once until dismissed`() = runBlocking {
        val store = FakeUpdateSettingsStore()
        val release = manifest(versionCode = 3, versionName = "0.3.0")
        val transport = FakeTransport(manifestResult = { release })
        val installer = FakeInstaller()
        var now = 1_000_000L
        val manager = createManager(store, transport, installer, now = { now })

        manager.checkOnAppOpen()
        awaitIdle { manager.state.value.availableUpdate != null }

        assertEquals(release, manager.state.value.availableUpdate)
        assertTrue(manager.state.value.promptVisible)
        assertEquals(1, transport.manifestCalls)

        // Dismissing hides the prompt and records the version code.
        manager.dismissPrompt()
        assertFalse(manager.state.value.promptVisible)
        assertEquals(3, store.dismissedUpdateVersionCode)

        // Within the 6-hour throttle window, no network call happens.
        now += 60_000L
        manager.checkOnAppOpen()
        assertEquals(1, transport.manifestCalls)

        // After 6 hours, it checks again, keeps availableUpdate, and stays silent for v3.
        now += AppUpdateManager.DEFAULT_AUTO_CHECK_INTERVAL_MS + 1L
        manager.checkOnAppOpen()
        awaitIdle { transport.manifestCalls == 2 }
        assertFalse(manager.state.value.promptVisible)
        assertEquals(release, manager.state.value.availableUpdate)

        // A newer release (v4) prompts again automatically.
        val newer = manifest(versionCode = 4, versionName = "0.4.0")
        transport.manifestResult = { newer }
        now += AppUpdateManager.DEFAULT_AUTO_CHECK_INTERVAL_MS + 1L
        manager.checkOnAppOpen()
        awaitIdle { manager.state.value.availableUpdate == newer }
        assertTrue(manager.state.value.promptVisible)
    }

    @Test
    fun `manual check ignores throttle and re-opens previously dismissed release`() = runBlocking {
        val store = FakeUpdateSettingsStore(
            lastUpdateCheckEpochMillis = 999_000L,
            dismissedUpdateVersionCode = 3,
        )
        val release = manifest(versionCode = 3, versionName = "0.3.0")
        val transport = FakeTransport(manifestResult = { release })
        val manager = createManager(store, transport, FakeInstaller(), now = { 1_000_000L })

        manager.checkNow()
        awaitIdle { manager.state.value.promptVisible }

        assertEquals(1, transport.manifestCalls)
        assertTrue(manager.state.value.promptVisible)
        assertEquals(release, manager.state.value.availableUpdate)
    }

    @Test
    fun `manual check emits UpToDate feedback when running latest version`() = runBlocking {
        val store = FakeUpdateSettingsStore()
        val transport = FakeTransport(manifestResult = { manifest(versionCode = 2, versionName = "0.2.0") })
        val manager = createManager(store, transport, FakeInstaller())

        val feedbackEvents = mutableListOf<UpdateCheckFeedback>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            manager.feedback.collect { feedbackEvents += it }
        }

        manager.checkNow()
        awaitIdle { feedbackEvents.isNotEmpty() }
        collector.cancel()

        assertEquals(listOf<UpdateCheckFeedback>(UpdateCheckFeedback.UpToDate), feedbackEvents)
        assertNull(manager.state.value.availableUpdate)
        assertFalse(manager.state.value.promptVisible)
    }

    @Test
    fun `manual check emits Failed feedback on network error`() = runBlocking {
        val store = FakeUpdateSettingsStore()
        val transport = FakeTransport(manifestResult = { throw IOException("network down") })
        val manager = createManager(store, transport, FakeInstaller())

        val feedbackEvents = mutableListOf<UpdateCheckFeedback>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            manager.feedback.collect { feedbackEvents += it }
        }

        manager.checkNow()
        awaitIdle { feedbackEvents.isNotEmpty() }
        collector.cancel()

        assertEquals(1, feedbackEvents.size)
        assertTrue(feedbackEvents.single() is UpdateCheckFeedback.Failed)
        assertEquals(AppUpdatePhase.Idle, manager.state.value.phase)
    }

    @Test
    fun `auto check respects user opt-out and deterministic policy`() = runBlocking {
        val store = FakeUpdateSettingsStore(autoUpdateCheckEnabled = false)
        val transport = FakeTransport(manifestResult = { manifest(versionCode = 3, versionName = "0.3.0") })
        val disabledBySetting = createManager(store, transport, FakeInstaller())
        disabledBySetting.checkOnAppOpen()
        assertEquals(0, transport.manifestCalls)

        val enabledStore = FakeUpdateSettingsStore(autoUpdateCheckEnabled = true)
        val disabledByPolicy = createManager(
            enabledStore,
            transport,
            FakeInstaller(),
            checkAutomatically = false,
        )
        disabledByPolicy.checkOnAppOpen()
        assertEquals(0, transport.manifestCalls)
    }

    @Test
    fun `download verifies sha256 and signature before launching installer`() = runBlocking {
        val apkBytes = "signed-felt-apk-payload".encodeToByteArray()
        val tempFile = File(tempDir, "seed.bin").apply { writeBytes(apkBytes) }
        val expectedSha = sha256OfFile(tempFile).also { tempFile.delete() }
        val release = manifest(versionCode = 3, versionName = "0.3.0", sha256 = expectedSha)

        val transport = FakeTransport(
            manifestResult = { release },
            downloadResult = { dest, onProgress ->
                onProgress(apkBytes.size.toLong(), apkBytes.size.toLong())
                dest.writeBytes(apkBytes)
                expectedSha
            },
        )
        val installer = FakeInstaller(canInstall = true)
        val manager = createManager(FakeUpdateSettingsStore(), transport, installer)

        manager.checkNow()
        awaitIdle { manager.state.value.promptVisible }

        manager.startDownload()
        awaitIdle { manager.state.value.phase is AppUpdatePhase.ReadyToInstall }

        assertEquals(1, installer.launchedFiles.size)
        assertTrue(installer.launchedFiles.single().isFile)
    }

    @Test
    fun `sha256 mismatch deletes downloaded file and reports failure`() = runBlocking {
        val release = manifest(versionCode = 3, versionName = "0.3.0", sha256 = "0".repeat(64))
        var writtenFile: File? = null
        val transport = FakeTransport(
            manifestResult = { release },
            downloadResult = { dest, _ ->
                dest.writeBytes("tampered".encodeToByteArray())
                writtenFile = dest
                "f".repeat(64)
            },
        )
        val installer = FakeInstaller(canInstall = true)
        val manager = createManager(FakeUpdateSettingsStore(), transport, installer)

        manager.checkNow()
        awaitIdle { manager.state.value.promptVisible }

        manager.startDownload()
        awaitIdle { manager.state.value.phase is AppUpdatePhase.Failed }

        assertTrue(installer.launchedFiles.isEmpty())
        assertFalse(writtenFile!!.exists())
    }

    @Test
    fun `signature mismatch deletes downloaded file and reports failure`() = runBlocking {
        val payload = "wrong-signer-apk".encodeToByteArray()
        val seed = File(tempDir, "seed2.bin").apply { writeBytes(payload) }
        val sha = sha256OfFile(seed).also { seed.delete() }
        val release = manifest(versionCode = 3, versionName = "0.3.0", sha256 = sha)
        var writtenFile: File? = null
        val transport = FakeTransport(
            manifestResult = { release },
            downloadResult = { dest, _ ->
                dest.writeBytes(payload)
                writtenFile = dest
                sha
            },
        )
        val installer = FakeInstaller(
            canInstall = true,
            verificationResult = ApkVerificationResult.Invalid("This update isn't signed by the same key as felt."),
        )
        val manager = createManager(FakeUpdateSettingsStore(), transport, installer)

        manager.checkNow()
        awaitIdle { manager.state.value.promptVisible }

        manager.startDownload()
        awaitIdle { manager.state.value.phase is AppUpdatePhase.Failed }

        val failed = manager.state.value.phase as AppUpdatePhase.Failed
        assertEquals("This update isn't signed by the same key as felt.", failed.message)
        assertTrue(installer.launchedFiles.isEmpty())
        assertFalse(writtenFile!!.exists())
    }

    @Test
    fun `missing install permission pauses then automatically installs on resume`() = runBlocking {
        val payload = "valid-apk".encodeToByteArray()
        val seed = File(tempDir, "seed3.bin").apply { writeBytes(payload) }
        val sha = sha256OfFile(seed).also { seed.delete() }
        val release = manifest(versionCode = 3, versionName = "0.3.0", sha256 = sha)
        val transport = FakeTransport(
            manifestResult = { release },
            downloadResult = { dest, _ ->
                dest.writeBytes(payload)
                sha
            },
        )
        val installer = FakeInstaller(canInstall = false)
        val manager = createManager(FakeUpdateSettingsStore(), transport, installer)

        manager.checkNow()
        awaitIdle { manager.state.value.promptVisible }

        manager.startDownload()
        awaitIdle { manager.state.value.phase is AppUpdatePhase.PermissionRequired }
        assertTrue(installer.launchedFiles.isEmpty())

        // User grants unknown-sources permission in Android settings and returns.
        installer.canInstall = true
        manager.resumeInstallIfPermitted()
        awaitIdle { manager.state.value.phase is AppUpdatePhase.ReadyToInstall }

        assertEquals(1, installer.launchedFiles.size)
        // Re-tapping download reuses the already verified file without hitting network again.
        manager.dismissPrompt()
        manager.presentAvailableUpdate()
        manager.startDownload()
        awaitIdle { installer.launchedFiles.size == 2 }
        assertEquals(1, transport.downloadCalls)
    }

    @Test
    fun `modified cached apk fails re-verification on install resume`() = runBlocking {
        val payload = "valid-apk-original".encodeToByteArray()
        val seed = File(tempDir, "seed4.bin").apply { writeBytes(payload) }
        val sha = sha256OfFile(seed).also { seed.delete() }
        val release = manifest(versionCode = 3, versionName = "0.3.0", sha256 = sha)
        var cachedFile: File? = null
        val transport = FakeTransport(
            manifestResult = { release },
            downloadResult = { dest, _ ->
                dest.writeBytes(payload)
                cachedFile = dest
                sha
            },
        )
        val installer = FakeInstaller(canInstall = false)
        val manager = createManager(FakeUpdateSettingsStore(), transport, installer)

        manager.checkNow()
        awaitIdle { manager.state.value.promptVisible }

        manager.startDownload()
        awaitIdle { manager.state.value.phase is AppUpdatePhase.PermissionRequired }

        // Mutate the cached APK on disk before the user returns with install permission.
        requireNotNull(cachedFile).writeBytes("modified-apk-bytes".encodeToByteArray())
        installer.canInstall = true
        manager.resumeInstallIfPermitted()
        awaitIdle { manager.state.value.phase is AppUpdatePhase.Failed }

        assertTrue(installer.launchedFiles.isEmpty())
        assertFalse(requireNotNull(cachedFile).exists())
    }

    @Test
    fun `silent auto check failure does not emit feedback and retries after cooldown`() = runBlocking {
        val store = FakeUpdateSettingsStore()
        var fail = true
        val release = manifest(versionCode = 3, versionName = "0.3.0")
        val transport = FakeTransport(
            manifestResult = {
                if (fail) throw IOException("offline") else release
            },
        )
        var now = 1_000_000L
        val manager = createManager(store, transport, FakeInstaller(), now = { now })

        manager.checkOnAppOpen()
        awaitIdle { transport.manifestCalls == 1 }
        assertNull(store.lastUpdateCheckEpochMillis)

        // Inside failure retry cooldown: skipped.
        now += 60_000L
        manager.checkOnAppOpen()
        assertEquals(1, transport.manifestCalls)

        // Past failure cooldown and back online: succeeds and prompts.
        fail = false
        now += AppUpdateManager.DEFAULT_FAILURE_RETRY_INTERVAL_MS + 1L
        manager.checkOnAppOpen()
        awaitIdle { manager.state.value.promptVisible }
        assertEquals(2, transport.manifestCalls)
        assertEquals(release, manager.state.value.availableUpdate)
    }

    private fun createManager(
        store: AppUpdateSettingsStore,
        transport: AppUpdateTransport,
        installer: ApkInstaller,
        checkAutomatically: Boolean = true,
        now: () -> Long = { 1_000_000L },
    ) = AppUpdateManager(
        settingsStore = store,
        transport = transport,
        installer = installer,
        updatesDir = File(tempDir, "updates"),
        manifestUrl = "https://github.com/swedishfrenchpress/felt/releases/latest/download/android-update.json",
        currentVersionCode = 2,
        checkAutomatically = checkAutomatically,
        nowEpochMillis = now,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )

    private fun manifest(
        versionCode: Int,
        versionName: String,
        sha256: String = "a".repeat(64),
    ) = AppUpdateManifest(
        versionCode = versionCode,
        versionName = versionName,
        apkUrl = "https://github.com/swedishfrenchpress/felt/releases/download/v$versionName/felt-$versionName.apk",
        sha256 = sha256,
        releaseNotes = "Bug fixes.",
        apkSizeBytes = 10_000_000L,
    )

    private suspend fun awaitIdle(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000L
        while (!condition() && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(10L)
        }
        assertTrue("Timed out waiting for expected AppUpdateManager state", condition())
    }

    private class FakeUpdateSettingsStore(
        override var autoUpdateCheckEnabled: Boolean = true,
        override var lastUpdateCheckEpochMillis: Long? = null,
        override var dismissedUpdateVersionCode: Int? = null,
    ) : AppUpdateSettingsStore

    private class FakeTransport(
        var manifestResult: suspend () -> AppUpdateManifest,
        var downloadResult: suspend (File, (Long, Long?) -> Unit) -> String = { dest, _ ->
            dest.writeBytes(byteArrayOf(1, 2, 3))
            "a".repeat(64)
        },
    ) : AppUpdateTransport {
        var manifestCalls = 0
        var downloadCalls = 0

        override suspend fun fetchManifest(url: String): AppUpdateManifest {
            manifestCalls += 1
            return manifestResult()
        }

        override suspend fun downloadApk(
            url: String,
            destination: File,
            onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
        ): String {
            downloadCalls += 1
            destination.parentFile?.mkdirs()
            return downloadResult(destination, onProgress)
        }
    }

    private class FakeInstaller(
        var canInstall: Boolean = true,
        var verificationResult: ApkVerificationResult = ApkVerificationResult.Valid,
    ) : ApkInstaller {
        val launchedFiles = mutableListOf<File>()
        var openedSettings = false

        override fun canRequestPackageInstalls(): Boolean = canInstall

        override fun openInstallPermissionSettings(): Boolean {
            openedSettings = true
            return true
        }

        override fun verifyApkForUpdate(apkFile: File, expectedVersionCode: Int): ApkVerificationResult =
            verificationResult

        override fun launchInstall(apkFile: File): Boolean {
            launchedFiles += apkFile
            return true
        }
    }
}
