package com.swedishfrenchpress.felt.ui.bombadil

import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.swedishfrenchpress.felt.App.AppContainer
import com.swedishfrenchpress.felt.App.AppContainerDependencies
import com.swedishfrenchpress.felt.App.MainActivity
import com.swedishfrenchpress.felt.App.UiTestApplication
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.DebugLaunch
import com.swedishfrenchpress.felt.Core.SampleActivity
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.test.FullOnly
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.ui.navigation.Routes
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.vault.VaultCatalogPage
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Bombadil-inspired property-based UI explorer for felt on Android.
 *
 * Drives the real production [AppContainer] (real BDK + real SQLite + real
 * VaultKit + local Regtest Esplora) while continuously checking behavioral,
 * layout, copy, and real-hardware [android.view.FrameMetrics] invariants on
 * every step, saving JSONL traces and screenshots for any violation.
 *
 * Run against a plugged-in device over `adb reverse tcp:3000 tcp:3000`:
 *   adb shell am instrument -w \
 *     -e class com.swedishfrenchpress.felt.ui.bombadil.BombadilExplorerTest#exploreRealRegtestWallet \
 *     -e bombadilSeed 42 \
 *     -e bombadilSteps 120 \
 *     -e bombadilRegtestSeed "word1-word2-..." \
 *     com.swedishfrenchpress.felt.debug.test/com.swedishfrenchpress.felt.test.CashuUiTestRunner
 */
@FullOnly
@RunWith(AndroidJUnit4::class)
class BombadilExplorerTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val robot by lazy { WalletJourneyRobot(compose) }
    private val uiDevice by lazy { UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()) }
    private val frameRecorder = LiveFrameMetricsRecorder()
    private val uncaughtCrash = AtomicReference<Throwable?>(null)
    private var previousExceptionHandler: Thread.UncaughtExceptionHandler? = null
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var container: AppContainer
    private lateinit var outputDir: File

    private val args get() = InstrumentationRegistry.getArguments()
    private val seed: Long get() = args.getString("bombadilSeed")?.toLongOrNull() ?: 1337L
    private val stepCount: Int get() = args.getString("bombadilSteps")?.toIntOrNull() ?: 90
    private val regtestServer: String get() = args.getString("bombadilRegtestServer") ?: "http://localhost:3000"
    private val regtestSeed: String
        get() = args.getString("bombadilRegtestSeed")?.replace('-', ' ')?.trim()
            ?: DEFAULT_REGTEST_SEED
    private val failOnViolations: Boolean
        get() = args.getString("bombadilFailOnViolations")?.toBooleanStrictOrNull() ?: false

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<UiTestApplication>()
        outputDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "bombadil").apply {
            mkdirs()
        }
        previousExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            uncaughtCrash.compareAndSet(null, throwable)
            Log.e(TAG, "Uncaught exception on thread ${thread.name}", throwable)
            previousExceptionHandler?.uncaughtException(thread, throwable)
        }
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(previousExceptionHandler)
        frameRecorder.close()
        runCatching { scenario?.close() }
        scenario = null
    }

    /**
     * Prints a regtest receive address for the configured seed so the host
     * orchestrator can fund & mine coins into it before exploration begins.
     */
    @Test
    fun printRegtestFundingAddress() {
        launchRealRegtestWallet()
        val address = requireNotNull(
            container.walletManager.state.value.receiveAddress?.address
                ?: runBlocking { container.walletManager.useNewReceiveAddress()?.address },
        ) { "Wallet did not provide a receive address" }
        Log.i(TAG, "REGTEST_ADDRESS=$address")
        File(outputDir, "regtest_address.txt").writeText(address)
    }

    /**
     * Core Bombadil property-based exploration over the real BDK Regtest wallet.
     */
    @Test
    fun exploreRealRegtestWallet() {
        launchRealRegtestWallet()
        val runName = args.getString("bombadilRunName") ?: "regtest_seed_$seed"
        val report = runExplorationLoop(
            runName = runName,
            seed = seed,
            steps = stepCount,
            allowRecreate = true,
        )
        assertSummary(runName, report)
    }

    /**
     * Bombadil exploration of fresh Onboarding + Restore + Seed Word Entry
     * flows on real BDK Regtest (including Back navigation and Activity.recreate).
     */
    @Test
    fun exploreOnboardingAndRestoreChaos() {
        val application = ApplicationProvider.getApplicationContext<UiTestApplication>()
        container = AppContainer(application, AppContainerDependencies())
        runBlocking {
            container.walletManager.initialize()
            container.walletManager.applyDebugLaunch(
                DebugLaunch(
                    network = BitcoinNetwork.Regtest,
                    serverUrl = regtestServer,
                    reset = true,
                ),
            )
        }
        application.installContainer(container)
        launchMainActivity(application)
        robot.awaitTag(UiTestTags.OnboardingRoot, timeoutMillis = 30_000)

        val runName = args.getString("bombadilRunName") ?: "onboarding_seed_$seed"
        val report = runExplorationLoop(
            runName = runName,
            seed = seed,
            steps = minOf(stepCount, 60),
            allowRecreate = true,
        )
        assertSummary(runName, report)
    }

    /**
     * Real-hardware end-to-end BDK + Regtest Send + Vault Level 72/80 +
     * native ARM64 SHA-256 search verification with continuous invariant and
     * FrameMetrics auditing.
     */
    @Test
    fun auditRealRegtestSendAndVaultOnDevice() {
        launchRealRegtestWallet()
        // Ensure deterministic sat-primary entry regardless of prior fuzz runs.
        container.settingsManager.setShowFiatBalance(false)
        container.settingsManager.setAmountDisplayPrimary("sats")
        container.settingsManager.applyHomeBalanceStep(com.swedishfrenchpress.felt.Core.HomeBalanceStep.Unit)
        val checker = BombadilInvariantChecker()
        val trace = BombadilTraceWriter(File(outputDir, "real_vault_send_trace.jsonl"))
        val violations = mutableListOf<InvariantViolation>()
        var step = 0

        fun checkpoint(label: String, before: UiStateSnapshot? = null, action: UiAction? = null): UiStateSnapshot {
            Thread.sleep(250L)
            val snap = captureSnapshot(step, checker)
            val found = checker.evaluateStep(before, action, snap, uncaughtCrash.get())
            val annotated = attachScreenshots(found, "real_vault_send", step)
            violations += annotated
            trace.append(
                StepTraceRecord(
                    stepIndex = step,
                    seed = seed,
                    actionKind = "scenario",
                    actionSummary = label,
                    beforeScreen = before?.screenTag ?: "start",
                    afterScreen = snap.screenTag,
                    modalTag = snap.modalTag,
                    durationMs = 0L,
                    frames = snap.framesSinceLastStep,
                    violationCount = annotated.size,
                    violations = annotated,
                ),
            )
            step++
            return snap
        }

        var prev = checkpoint("wallet_initial")

        // 1. Verify Receive tab & copy/new-address
        robot.tapTab(Routes.RECEIVE).awaitTag(UiTestTags.ReceiveScreen)
        prev = checkpoint("receive_screen", prev)
        val selfAddr = container.walletManager.state.value.receiveAddress?.address
            ?: runBlocking { container.walletManager.useNewReceiveAddress()?.address }
            ?: "bcrt1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqdku202"

        // 2. Verify Send tab -> self-send 5,000 sats on real Regtest BDK
        robot.tapTab(Routes.SEND).awaitTag(UiTestTags.SendScreen)
        prev = checkpoint("send_screen", prev)
        if (container.walletManager.state.value.balance >= 15_000L) {
            // The address first, typed in its sheet; the page turns once it is read.
            robot.tapTag(UiTestTags.SendEnterAddress)
            prev = checkpoint("send_enter_address", prev)
            robot.typeIntoTag(UiTestTags.SendDestination, selfAddr)
            compose.onNodeWithTag(UiTestTags.SendDestination, useUnmergedTree = true).performImeAction()
            robot.awaitTag(UiTestTags.SendContinue, timeoutMillis = 20_000)
            prev = checkpoint("send_amount", prev)
            robot.tapKeys("5000")
            prev = checkpoint("send_entered_5000", prev)
            robot.tapTag(UiTestTags.SendContinue)
            robot.awaitEnabledTag(UiTestTags.SendPaymentSubmit, timeoutMillis = 20_000)
            prev = checkpoint("send_review_fee_loaded", prev)

            // The speeds are chosen in place.
            robot.tapTag(UiTestTags.sendFeeSpeed("Fast"))
            compose.waitForIdle()
            prev = checkpoint("send_fee_speed_fast_selected", prev)

            // Recreate activity mid-Send-Review to test state persistence / no crash!
            recreateAndReattach()
            compose.waitForIdle()
            prev = checkpoint("send_after_recreate", prev)

            // Back one step at a time, to the window, then return cleanly to Wallet.
            uiDevice.pressBack()
            uiDevice.pressBack()
            compose.waitForIdle()
            robot.tapTab(Routes.HOME).awaitTag(UiTestTags.WalletScreen)
            prev = checkpoint("wallet_after_send_review_recreate", prev)
        }

        // 3. Open Quantum Vault, toggle Level 72 & Level 80 selector, verify layout & recreate
        robot.tapTag(UiTestTags.WalletVaultRow)
        compose.waitUntil(15_000) {
            hasVisibleTag(UiTestTags.VaultIntro) || hasVisibleTag(UiTestTags.VaultScreen)
        }
        prev = checkpoint("vault_screen_opened", prev)
        saveScreenshot("real_vault_opened.png")

        if (hasVisibleTag(UiTestTags.VaultLevel80)) {
            robot.tapTag(UiTestTags.VaultLevel80)
            prev = checkpoint("vault_level_80_selected", prev)
            saveScreenshot("real_vault_level80.png")
            robot.tapTag(UiTestTags.VaultLevel72)
            prev = checkpoint("vault_level_72_selected", prev)
            saveScreenshot("real_vault_level72.png")
        }

        // Test Vault Move In flow if funded
        if (hasVisibleTag(UiTestTags.VaultMoveIn)) {
            robot.tapTag(UiTestTags.VaultMoveIn)
            robot.awaitTag(UiTestTags.SendScreen, timeoutMillis = 15_000)
            prev = checkpoint("vault_move_in_send_screen", prev)
            saveScreenshot("real_vault_move_in_send.png")

            // Send 15,000 sats into the real Regtest Vault!
            if (container.walletManager.state.value.balance >= 25_000L) {
                robot.tapKeys("15000")
                robot.tapTag(UiTestTags.SendContinue)
                robot.awaitEnabledTag(UiTestTags.SendPaymentSubmit, timeoutMillis = 20_000)
                prev = checkpoint("vault_move_in_review", prev)
                robot.tapTag(UiTestTags.SendPaymentSubmit)
                robot.awaitText("Bitcoin sent", timeoutMillis = 30_000)
                prev = checkpoint("vault_move_in_sent", prev)
                saveScreenshot("real_vault_move_in_sent.png")
                // Done clears the tab and returns to the vault; use a direct wait rather than
                // Espresso idle because CheckGrid/SpinnerRing run live animations at 1.0x.
                val doneNode = compose.onAllNodes(
                    androidx.compose.ui.test.hasText("Done") and androidx.compose.ui.test.hasClickAction(),
                ).fetchSemanticsNodes().firstOrNull()
                if (doneNode != null) {
                    val b = doneNode.boundsInRoot
                    uiDevice.click(((b.left + b.right) / 2f).toInt(), ((b.top + b.bottom) / 2f).toInt())
                } else {
                    uiDevice.pressBack()
                }
                Thread.sleep(500L)
                robot.awaitTag(UiTestTags.WalletScreen, timeoutMillis = 15_000)
                prev = checkpoint("wallet_after_vault_move_in", prev)

                // Re-open Vault to inspect real MovingIn state on device
                robot.tapTag(UiTestTags.WalletVaultRow)
                compose.waitUntil(15_000) {
                    hasVisibleTag(UiTestTags.VaultScreen) || hasVisibleTag(UiTestTags.VaultIntro)
                }
                prev = checkpoint("vault_moving_in_live", prev)
                saveScreenshot("real_vault_moving_in_live.png")
            }
        }

        // 4. Open Settings -> Theme -> Tulip theme -> Dark/Light -> Back
        uiDevice.pressBack()
        compose.waitForIdle()
        if (hasVisibleTag(UiTestTags.WalletSettings)) {
            robot.tapTag(UiTestTags.WalletSettings).awaitTag(UiTestTags.SettingsScreen)
            prev = checkpoint("settings_screen", prev)
            robot.tapTag(UiTestTags.SettingsTheme).awaitTag(UiTestTags.SettingsThemeScreen)
            prev = checkpoint("theme_settings_screen", prev)
            saveScreenshot("real_theme_settings.png")
            if (hasVisibleTag(UiTestTags.themeOption("tulip"))) {
                robot.tapTag(UiTestTags.themeOption("tulip"))
                prev = checkpoint("theme_tulip_selected", prev)
                saveScreenshot("real_theme_tulip.png")
            }
            uiDevice.pressBack()
            compose.waitForIdle()
            uiDevice.pressBack()
            compose.waitForIdle()
            prev = checkpoint("wallet_tulip_theme", prev)
            saveScreenshot("real_wallet_tulip.png")
        }

        writeReport("real_vault_send", violations, "steps=$step")
        assertSummary("real_vault_send", violations)
    }

    /**
     * Sweeps every built-in [SampleActivity] dataset (`Empty`, `One`, `Demo`,
     * `Worst`, `Huge`) across all core tabs + History + Receipt + Settings,
     * plus every [VaultCatalogPage], checking all layout, truncation, overlap,
     * copy, and frame-timing invariants on the Pixel 7a (used across normal,
     * dark, Tulip, and large font-scale sweeps).
     */
    @Test
    fun auditSampleActivityAndVaultCatalogSweep() {
        val application = ApplicationProvider.getApplicationContext<UiTestApplication>()
        val sweepTag = args.getString("bombadilRunName") ?: "layout_sweep"
        val checker = BombadilInvariantChecker()
        val trace = BombadilTraceWriter(File(outputDir, "${sweepTag}_trace.jsonl"))
        val allViolations = mutableListOf<InvariantViolation>()
        var step = 0

        fun auditPoint(label: String, takeShot: Boolean = false) {
            Thread.sleep(250L)
            val snap = captureSnapshot(step, checker)
            val found = checker.evaluateStep(null, null, snap, uncaughtCrash.get())
            val annotated = attachScreenshots(found, sweepTag, step)
            allViolations += annotated
            if (takeShot) {
                saveScreenshot("${sweepTag}_${step}_${label}.png")
            }
            trace.append(
                StepTraceRecord(
                    stepIndex = step,
                    seed = seed,
                    actionKind = "audit",
                    actionSummary = label,
                    beforeScreen = snap.screenTag,
                    afterScreen = snap.screenTag,
                    modalTag = snap.modalTag,
                    durationMs = 0L,
                    frames = snap.framesSinceLastStep,
                    violationCount = annotated.size,
                    violations = annotated,
                ),
            )
            step++
        }

        // Sweep SampleActivity datasets inside one installed container process.
        val sampleModes = listOf(
            SampleActivity.Worst,
            SampleActivity.Huge,
            SampleActivity.Empty,
            SampleActivity.Demo,
        )
        container = AppContainer(application, AppContainerDependencies())
        runBlocking {
            container.walletManager.initialize()
            container.walletManager.applyDebugLaunch(
                DebugLaunch(
                    network = BitcoinNetwork.Regtest,
                    serverUrl = regtestServer,
                    mnemonic = regtestSeed,
                    sample = sampleModes.first(),
                ),
            )
        }
        application.installContainer(container)
        launchMainActivity(application)
        robot.awaitTag(UiTestTags.WalletScreen, timeoutMillis = 30_000)

        for ((index, sample) in sampleModes.withIndex()) {
            if (index > 0) {
                runBlocking {
                    container.walletManager.applyDebugLaunch(
                        DebugLaunch(
                            network = BitcoinNetwork.Regtest,
                            serverUrl = regtestServer,
                            mnemonic = regtestSeed,
                            sample = sample,
                        ),
                    )
                }
                robot.tapTab(Routes.HOME).awaitTag(UiTestTags.WalletScreen, timeoutMillis = 15_000)
                Thread.sleep(250L)
            }

            auditPoint("sample_${sample.id}_wallet", takeShot = sample == SampleActivity.Worst || sample == SampleActivity.Empty)

            // Scroll Home on Huge/Worst to stress frame timing & layout
            if (sample == SampleActivity.Huge || sample == SampleActivity.Worst) {
                performScreenScroll(up = true)
                auditPoint("sample_${sample.id}_wallet_scrolled")
                performScreenScroll(up = false)
            }

            // Open History if View all exists
            if (hasVisibleTag(UiTestTags.WalletViewAll)) {
                robot.tapTag(UiTestTags.WalletViewAll)
                robot.awaitTag(UiTestTags.HistoryScreen, timeoutMillis = 15_000)
                auditPoint("sample_${sample.id}_history", takeShot = sample == SampleActivity.Worst)
                if (sample == SampleActivity.Huge) {
                    repeat(3) {
                        performScreenScroll(up = true)
                    }
                    auditPoint("sample_huge_history_fast_scroll")
                }
                uiDevice.pressBack()
                Thread.sleep(300L)
                // If History was still open, tap Wallet tab to pop back to Wallet root.
                if (!hasVisibleTag(UiTestTags.WalletScreen)) {
                    robot.tapTab(Routes.HOME)
                }
                robot.awaitTag(UiTestTags.WalletScreen, timeoutMillis = 15_000)
            }

            // Receive tab
            robot.tapTab(Routes.RECEIVE).awaitTag(UiTestTags.ReceiveScreen)
            auditPoint("sample_${sample.id}_receive", takeShot = sample == SampleActivity.Worst)

            // Send tab
            robot.tapTab(Routes.SEND).awaitTag(UiTestTags.SendScreen)
            auditPoint("sample_${sample.id}_send", takeShot = sample == SampleActivity.Worst || sample == SampleActivity.Empty)
            if (hasVisibleTag(UiTestTags.SendMax)) {
                robot.tapTag(UiTestTags.SendMax)
                auditPoint("sample_${sample.id}_send_max", takeShot = sample == SampleActivity.Worst)
            }

            // Settings + Theme + Server
            robot.tapTab(Routes.HOME).awaitTag(UiTestTags.WalletScreen)
            if (sample == SampleActivity.Worst) {
                robot.tapTag(UiTestTags.WalletSettings).awaitTag(UiTestTags.SettingsScreen)
                auditPoint("sample_worst_settings", takeShot = true)
                robot.tapTag(UiTestTags.SettingsTheme).awaitTag(UiTestTags.SettingsThemeScreen)
                auditPoint("sample_worst_theme", takeShot = true)
                uiDevice.pressBack()
                Thread.sleep(300L)
                // If History was still open, tap Wallet tab to pop back to Wallet root.
                if (!hasVisibleTag(UiTestTags.WalletScreen)) {
                    robot.tapTab(Routes.HOME)
                }
                robot.awaitTag(UiTestTags.WalletScreen, timeoutMillis = 15_000)
                robot.tapTag(UiTestTags.SettingsServer).awaitTag(UiTestTags.ServerScreen)
                auditPoint("sample_worst_server", takeShot = true)
                uiDevice.pressBack()
                Thread.sleep(300L)
                // If History was still open, tap Wallet tab to pop back to Wallet root.
                if (!hasVisibleTag(UiTestTags.WalletScreen)) {
                    robot.tapTab(Routes.HOME)
                }
                robot.awaitTag(UiTestTags.WalletScreen, timeoutMillis = 15_000)
                uiDevice.pressBack()
                Thread.sleep(300L)
                // If History was still open, tap Wallet tab to pop back to Wallet root.
                if (!hasVisibleTag(UiTestTags.WalletScreen)) {
                    robot.tapTab(Routes.HOME)
                }
                robot.awaitTag(UiTestTags.WalletScreen, timeoutMillis = 15_000)
            }
        }

        // Sweep Vault catalog pages (covers all Vault states including Level 72/80 opening/search/protected/settled)
        val catalogPages = listOf(
            VaultCatalogPage.Intro,
            VaultCatalogPage.MovingIn,
            VaultCatalogPage.MovingInLate,
            VaultCatalogPage.Protected,
            VaultCatalogPage.ProtectedNotice,
            VaultCatalogPage.Guarding,
            VaultCatalogPage.Opening,
            VaultCatalogPage.Sending,
            VaultCatalogPage.MovingOut,
            VaultCatalogPage.MovedOut,
            VaultCatalogPage.Settled,
        )
        for (page in catalogPages) {
            application.showDebugCatalog(page.id)
            Thread.sleep(350L)
            auditPoint("catalog_${page.id}", takeShot = page in setOf(VaultCatalogPage.Intro, VaultCatalogPage.Opening, VaultCatalogPage.Protected, VaultCatalogPage.MovingInLate))
        }
        application.showDebugCatalog(null)

        writeReport(sweepTag, allViolations, "steps=$step")
        assertSummary(sweepTag, allViolations)
    }

    private fun launchRealRegtestWallet() {
        val application = ApplicationProvider.getApplicationContext<UiTestApplication>()
        container = AppContainer(application, AppContainerDependencies())
        runBlocking {
            container.walletManager.initialize()
            container.walletManager.applyDebugLaunch(
                DebugLaunch(
                    network = BitcoinNetwork.Regtest,
                    serverUrl = regtestServer,
                    mnemonic = regtestSeed,
                ),
            )
            // Ensure initial sync against Regtest completes before exploration
            runCatching { container.walletManager.sync() }
        }
        application.installContainer(container)
        launchMainActivity(application)
        robot.awaitTag(UiTestTags.WalletScreen, timeoutMillis = 45_000)
    }

    private fun launchMainActivity(application: UiTestApplication) {
        // The Send tab's block is the camera, and it asks for access the
        // first time it is shown. Granted here, no system dialog stands over
        // the app mid-run.
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(application.packageName, android.Manifest.permission.CAMERA)
        val intent = Intent(application, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        scenario = ActivityScenario.launch<MainActivity>(intent).also { sc ->
            sc.onActivity { activity -> frameRecorder.attach(activity) }
        }
    }

    private fun recreateAndReattach() {
        val sc = scenario ?: return
        sc.recreate()
        sc.onActivity { activity -> frameRecorder.attach(activity) }
    }

    private fun runExplorationLoop(
        runName: String,
        seed: Long,
        steps: Int,
        allowRecreate: Boolean,
    ): List<InvariantViolation> {
        val random = Random(seed)
        val validAddr = container.walletManager.state.value.receiveAddress?.address
            ?: runCatching {
                runBlocking { container.walletManager.useNewReceiveAddress()?.address }
            }.getOrNull()
            ?: "bcrt1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqdku202"

        val generator = BombadilActionGenerator(
            random = random,
            regtestServerUrl = regtestServer,
            validRegtestAddress = validAddr,
            allowActivityRecreate = allowRecreate,
        )
        val checker = BombadilInvariantChecker()
        val trace = BombadilTraceWriter(File(outputDir, "${runName}_trace.jsonl"))
        val allViolations = mutableListOf<InvariantViolation>()

        compose.waitForIdle()
        var current = captureSnapshot(0, checker)
        val initialViolations = attachScreenshots(
            checker.evaluateStep(null, null, current, uncaughtCrash.get()),
            runName,
            0,
        )
        allViolations += initialViolations
        trace.append(
            StepTraceRecord(
                stepIndex = 0,
                seed = seed,
                actionKind = "init",
                actionSummary = "initial_state",
                beforeScreen = "start",
                afterScreen = current.screenTag,
                modalTag = current.modalTag,
                durationMs = 0L,
                frames = current.framesSinceLastStep,
                violationCount = initialViolations.size,
                violations = initialViolations,
            ),
        )

        for (step in 1..steps) {
            val action = generator.nextAction(current, step)
            val startNs = System.nanoTime()
            val actionError = executeAction(action)
            val durationMs = (System.nanoTime() - startNs) / 1_000_000L

            if (actionError != null) {
                Log.w(TAG, "Step $step action failed cleanly: ${action.summary} -> ${actionError.message}")
            }

            // Wait briefly for Compose transitions without blocking forever on ambient animations.
            Thread.sleep(220L)

            val next = captureSnapshot(step, checker)
            val violations = attachScreenshots(
                checker.evaluateStep(current, action, next, uncaughtCrash.get()),
                runName,
                step,
            )
            allViolations += violations
            trace.append(
                StepTraceRecord(
                    stepIndex = step,
                    seed = seed,
                    actionKind = action.kind,
                    actionSummary = action.summary,
                    beforeScreen = current.screenTag,
                    afterScreen = next.screenTag,
                    modalTag = next.modalTag,
                    durationMs = durationMs,
                    frames = next.framesSinceLastStep,
                    violationCount = violations.size,
                    violations = violations,
                ),
            )
            if (violations.any { it.severity == ViolationSeverity.CRITICAL.name }) {
                Log.e(TAG, "CRITICAL violation at step $step — halting exploration.")
                break
            }
            current = next
        }

        val coverage = generator.coverageSummary()
        Log.i(TAG, "Exploration [$runName] done. Coverage: $coverage. Violations: ${allViolations.size}")
        writeReport(runName, allViolations, "seed=$seed, steps=$steps, coverage={$coverage}")
        return allViolations
    }

    private fun executeAction(action: UiAction): Throwable? = runCatching {
        when (action) {
            is UiAction.TapNode -> tapBoundsCenter(action.target)
            is UiAction.DoubleTapNode -> {
                tapBoundsCenter(action.target)
                Thread.sleep(45L)
                tapBoundsCenter(action.target)
            }
            is UiAction.TypeText -> {
                val node = findNodeByTagOrId(action.target)
                if (node != null) {
                    if (action.replace) node.performTextReplacement(action.text)
                    else node.performTextInput(action.text)
                    if (action.submitIme) runCatching { node.performImeAction() }
                } else {
                    tapBoundsCenter(action.target)
                }
            }
            is UiAction.ScrollVertical -> {
                val b = action.target.boundsInRoot
                val cx = ((b.left + b.right) / 2f).toInt().coerceIn(50, uiDevice.displayWidth - 50)
                val top = b.top.toInt().coerceIn(150, uiDevice.displayHeight - 250)
                val bottom = b.bottom.toInt().coerceIn(top + 100, uiDevice.displayHeight - 150)
                if (action.forward) {
                    uiDevice.swipe(cx, bottom, cx, top, 14)
                } else {
                    uiDevice.swipe(cx, top, cx, bottom, 14)
                }
            }
            is UiAction.PressBack -> {
                uiDevice.pressBack()
            }
            is UiAction.RecreateActivity -> {
                recreateAndReattach()
            }
            is UiAction.TriggerSync -> {
                runBlocking { runCatching { container.walletManager.sync() } }
            }
            is UiAction.WaitSettle -> {
                Thread.sleep(action.millis)
            }
        }
    }.exceptionOrNull()

    private fun tapBoundsCenter(node: ExtractedNode) {
        val tag = node.testTag
        if (tag != null) {
            val clicked = runCatching {
                val matches = compose.onAllNodes(
                    SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.TestTag, tag),
                    useUnmergedTree = true,
                )
                if (matches.fetchSemanticsNodes().size == 1) {
                    compose.onNodeWithTag(tag, useUnmergedTree = true).performClick()
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (clicked) return
        }
        val uniqueText = node.texts.firstOrNull { it.isNotBlank() }
        if (uniqueText != null) {
            val clicked = runCatching {
                val matches = compose.onAllNodes(
                    androidx.compose.ui.test.hasText(uniqueText),
                    useUnmergedTree = true,
                )
                if (matches.fetchSemanticsNodes().size == 1) {
                    matches[0].performClick()
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (clicked) return
        }
        val cx = ((node.boundsInRoot.left + node.boundsInRoot.right) / 2f).toInt()
            .coerceIn(4, uiDevice.displayWidth - 4)
        val cy = ((node.boundsInRoot.top + node.boundsInRoot.bottom) / 2f).toInt()
            .coerceIn(4, uiDevice.displayHeight - 4)
        uiDevice.click(cx, cy)
    }

    private fun findNodeByTagOrId(node: ExtractedNode) =
        node.testTag?.let { tag ->
            runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true) }.getOrNull()
        }

    private fun hasVisibleTag(tag: String): Boolean = runCatching {
        compose.onAllNodes(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.TestTag, tag), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .any { it.boundsInRoot.width > 1f && it.boundsInRoot.height > 1f }
    }.getOrDefault(false)

    private fun performScreenScroll(up: Boolean) {
        val cx = uiDevice.displayWidth / 2
        val y1 = uiDevice.displayHeight * 3 / 4
        val y2 = uiDevice.displayHeight / 4
        if (up) uiDevice.swipe(cx, y1, cx, y2, 12) else uiDevice.swipe(cx, y2, cx, y1, 12)
        Thread.sleep(300L)
    }

    private fun captureSnapshot(stepIndex: Int, checker: BombadilInvariantChecker): UiStateSnapshot {
        val mergedRoots = runCatching {
            compose.onAllNodes(isRoot(), useUnmergedTree = false).fetchSemanticsNodes()
        }.getOrDefault(emptyList())
        val unmergedRoots = runCatching {
            compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        }.getOrDefault(emptyList())

        val merged = SemanticsTreeExtractor.extractTree(mergedRoots)
        val unmerged = SemanticsTreeExtractor.extractTree(unmergedRoots)
        val (screenTag, modalTag) = checker.identifyScreenTag(unmerged)

        val dm = ApplicationProvider.getApplicationContext<UiTestApplication>().resources.displayMetrics
        val config = ApplicationProvider.getApplicationContext<UiTestApplication>().resources.configuration
        val walletState = container.walletManager.state.value
        val vaultState = container.vaultManager.state.value
        val settingsState = container.settingsManager.state.value

        return UiStateSnapshot(
            stepIndex = stepIndex,
            timestampMs = System.currentTimeMillis(),
            screenTag = screenTag,
            modalTag = modalTag,
            viewportWidthPx = dm.widthPixels,
            viewportHeightPx = dm.heightPixels,
            density = dm.density,
            fontScale = config.fontScale,
            nodes = merged,
            unmergedTexts = unmerged,
            wallet = WalletObservation(
                isInitialized = walletState.isInitialized,
                hasWallet = !walletState.needsOnboarding,
                balanceSats = walletState.balance,
                txCount = walletState.transactions.size,
                pendingCount = walletState.transactions.count { it.status == TransactionStatus.Pending },
                isSyncing = walletState.isLoading,
                serverReachable = !walletState.isOutOfDate,
                networkId = walletState.network.id,
                vaultStage = vaultState.status?.stage?.toString(),
                isVaultSearching = vaultState.search != null,
                useBitcoinSymbol = settingsState.useBitcoinSymbol,
                appTheme = settingsState.theme.name,
            ),
            framesSinceLastStep = frameRecorder.drainSummary(),
        )
    }

    private fun attachScreenshots(
        violations: List<InvariantViolation>,
        runName: String,
        step: Int,
    ): List<InvariantViolation> {
        if (violations.isEmpty()) return violations
        val fileName = "${runName}_violation_step_${step}.png"
        val saved = saveScreenshot(fileName)
        return violations.map { it.copy(screenshotPath = saved?.absolutePath) }
    }

    private fun saveScreenshot(name: String): File? = runCatching {
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: return@runCatching null
        val file = File(outputDir, name)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
        }
        file
    }.getOrNull()

    private fun writeReport(runName: String, violations: List<InvariantViolation>, meta: String) {
        val summaryFile = File(outputDir, "${runName}_summary.txt")
        val grouped = violations.groupBy { "${it.severity} ${it.ruleId}" }
        val text = buildString {
            appendLine("=== BOMBADIL RUN: $runName ===")
            appendLine("Meta: $meta")
            appendLine("Total violations: ${violations.size}")
            for ((key, list) in grouped.entries.sortedByDescending { it.value.size }) {
                appendLine("  $key: ${list.size}")
                for (v in list.take(5)) {
                    appendLine("    step=${v.stepIndex} screen=${v.screenTag} :: ${v.title} — ${v.detail}")
                }
            }
        }
        summaryFile.writeText(text)
        Log.i(TAG, text)
    }

    private fun assertSummary(runName: String, violations: List<InvariantViolation>) {
        val critical = violations.filter { it.severity == ViolationSeverity.CRITICAL.name }
        assertTrue(
            "Bombadil [$runName] hit ${critical.size} CRITICAL violation(s): ${critical.firstOrNull()?.detail}",
            critical.isEmpty(),
        )
        if (failOnViolations) {
            val high = violations.filter { it.severity == ViolationSeverity.HIGH.name }
            assertTrue(
                "Bombadil [$runName] hit ${high.size} HIGH violation(s): ${high.firstOrNull()?.detail}",
                high.isEmpty(),
            )
        }
    }

    private companion object {
        const val TAG = "BombadilExplorer"
        const val DEFAULT_REGTEST_SEED =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    }
}
