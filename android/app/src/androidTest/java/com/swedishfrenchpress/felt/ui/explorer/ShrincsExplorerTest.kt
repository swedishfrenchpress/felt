package com.swedishfrenchpress.felt.ui.explorer

import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.swedishfrenchpress.felt.App.AppContainer
import com.swedishfrenchpress.felt.App.AppContainerDependencies
import com.swedishfrenchpress.felt.App.MainActivity
import com.swedishfrenchpress.felt.App.UiTestApplication
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.random.Random

/**
 * Goldberry's explorer for the Liquid SHRINCS vault: a seeded random walk
 * over the real app, launched into the vault's catalogue pages, checking
 * [ExplorerInvariants] after every step. Long and chaotic on purpose, so it
 * runs only when asked:
 *
 * ```
 * adb shell am instrument -w -e explorer 1 -e explorerSeed 101 -e explorerSteps 60 \
 *   -e explorerPage vault-shrincs -e explorerData demo \
 *   -e class com.swedishfrenchpress.felt.ui.explorer.ShrincsExplorerTest#walk \
 *   com.swedishfrenchpress.felt.debug.test/com.swedishfrenchpress.felt.test.CashuUiTestRunner
 * ```
 *
 * Traces and screenshots go to the app's external files folder, under
 * `explorer/`. The regression tests the walk led to live in
 * `ui/journeys/ShrincsVaultJourneyTest.kt` and run every time.
 */
@RunWith(AndroidJUnit4::class)
class ShrincsExplorerTest {
    private val args get() = InstrumentationRegistry.getArguments()
    private val device: UiDevice by lazy { UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()) }
    private var scenario: ActivityScenario<MainActivity>? = null
    private val frames = ConcurrentLinkedQueue<DoubleArray>()
    private var frameThread: HandlerThread? = null
    private var listener: Window.OnFrameMetricsAvailableListener? = null
    private val seen = HashSet<String>()
    private lateinit var trace: TraceWriter
    private lateinit var runId: String

    @Before
    fun optIn() {
        assumeTrue("The explorer runs only with -e explorer 1", args.getString("explorer") == "1")
        val application = ApplicationProvider.getApplicationContext<UiTestApplication>()
        val container = AppContainer(application, AppContainerDependencies())
        runBlocking { container.walletManager.initialize() }
        application.installContainer(container)
    }

    @After
    fun tearDown() {
        detachFrames()
        scenario?.close()
    }

    private fun launch(page: String, data: String) {
        scenario?.close()
        val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("felt.catalog", page)
            .putExtra("felt.sampleActivity", data)
        scenario = ActivityScenario.launch(intent)
        attachFrames()
        waitFor { UiSnapshot.capture().has("shrincs-vault-screen") }
    }

    private fun waitFor(timeoutMs: Long = 10_000, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (runCatching(condition).getOrDefault(false)) return true
            Thread.sleep(150)
        }
        return false
    }

    // region Frames

    private fun attachFrames() {
        detachFrames()
        val thread = HandlerThread("explorer-frames").also { it.start() }
        frameThread = thread
        val l = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
            frames += doubleArrayOf(
                m.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6,
                m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1e6,
                m.getMetric(FrameMetrics.DRAW_DURATION) / 1e6,
                (m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) + m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)) / 1e6,
            )
        }
        listener = l
        scenario?.onActivity { it.window.addOnFrameMetricsAvailableListener(l, Handler(thread.looper)) }
    }

    private fun detachFrames() {
        val l = listener ?: return
        runCatching { scenario?.onActivity { it.window.removeOnFrameMetricsAvailableListener(l) } }
        listener = null
        frameThread?.quitSafely()
        frameThread = null
    }

    /** The frames since the last step, and a P12 finding if one froze or several hitched. */
    private fun drainFrames(signature: String): Pair<JSONObject, Violation?> {
        val all = generateSequence { frames.poll() }.toList()
        val totals = all.map { it[0] }.sorted()
        val worst = all.maxByOrNull { it[0] }
        val summary = JSONObject().apply {
            put("count", all.size)
            put("p95", totals.getOrNull((totals.size * 0.95).toInt().coerceAtMost(totals.size - 1)) ?: 0.0)
            put("max", worst?.get(0) ?: 0.0)
            put("over32", totals.count { it > 32 })
            worst?.let { put("worst", "layout=${"%.1f".format(it[1])} draw=${"%.1f".format(it[2])} render=${"%.1f".format(it[3])}") }
        }
        val max = worst?.get(0) ?: 0.0
        val finding = when {
            max >= 700 -> Violation("P12", "high", "Frozen frame", "max=${"%.0f".format(max)}ms ${summary.optString("worst")}", signature)
            totals.count { it > 32 } >= 3 && max > 65 -> Violation("P12", "info", "Hitches", "over32=${totals.count { it > 32 }} max=${"%.0f".format(max)}ms ${summary.optString("worst")}", signature)
            else -> null
        }
        return summary to finding
    }

    // endregion

    // region Acting

    private fun center(n: UiNode) = n.bounds.centerX() to n.bounds.centerY()

    /** A control's name: its tag, else its own words, else the words of what is inside it. */
    private fun nameOf(s: UiSnapshot, n: UiNode): String {
        if (n.tag.isNotEmpty()) return n.tag
        if (n.label.isNotBlank()) return n.label.take(24)
        val inner = s.nodes.firstOrNull { it.words.isNotBlank() && descends(s, it, n) }?.label.orEmpty()
        return if (inner in DATA_LABELS) "data:$inner" else inner.take(24)
    }

    private fun descends(s: UiSnapshot, child: UiNode, ancestor: UiNode): Boolean {
        var p = child.parent
        while (p != null) {
            if (p == ancestor.index) return true
            p = s.nodes[p].parent
        }
        return false
    }

    /** Leaves the app or the walk's own ground: never pressed. */
    private fun denied(n: UiNode): Boolean {
        val words = n.words.lowercase()
        return "block explorer" in words || "explorer" == n.tag || n.tag == "vault-explorer"
    }

    private fun candidates(s: UiSnapshot): List<UiNode> =
        s.nodes.filter { it.isControl && !denied(it) && it.bounds.top < s.viewport.bottom && it.bounds.bottom > s.viewport.top }

    /** Picks the next action: untried controls first, an escape when stuck, and the awkward things people do. */
    private fun plan(s: UiSnapshot, random: Random, tried: MutableMap<String, Int>, stuckFor: Int): Pair<String, () -> Unit> {
        val controls = candidates(s)
        val roll = random.nextDouble()
        when {
            roll < 0.18 -> {
                val ms = random.nextLong(200, 2_600)
                return "wait $ms" to { Thread.sleep(ms) }
            }
            roll < 0.24 -> return "scroll down" to {
                device.swipe(s.viewport.centerX(), (s.viewport.height() * 0.7).toInt(), s.viewport.centerX(), (s.viewport.height() * 0.3).toInt(), 20)
            }
            roll < 0.28 -> return "scroll up" to {
                device.swipe(s.viewport.centerX(), (s.viewport.height() * 0.3).toInt(), s.viewport.centerX(), (s.viewport.height() * 0.7).toInt(), 20)
            }
            roll < 0.32 -> return "recreate" to {
                scenario?.recreate()
                attachFrames()
            }
            roll < 0.35 -> return "background" to {
                scenario?.moveToState(Lifecycle.State.CREATED)
                Thread.sleep(400)
                scenario?.moveToState(Lifecycle.State.RESUMED)
            }
        }
        if (controls.isEmpty() || (stuckFor > 6 && random.nextBoolean())) {
            return "wait 1500" to { Thread.sleep(1_500) }
        }
        val weights = controls.map { n ->
            val key = "${s.stage}|${nameOf(s, n)}"
            val base = if ((tried[key] ?: 0) == 0) 8.0 else 1.0 / (1 + (tried[key] ?: 0))
            // The catalogue's data picker re-renders the page; useful, but not every step.
            if (nameOf(s, n).startsWith("data:")) base * 0.25 else base
        }
        var pick = random.nextDouble() * weights.sum()
        val node = controls[weights.indices.first { i -> pick -= weights[i]; pick <= 0 }.coerceAtMost(controls.size - 1)]
        val name = nameOf(s, node)
        val key = "${s.stage}|$name"
        tried[key] = (tried[key] ?: 0) + 1
        val (x, y) = center(node)
        return if (random.nextDouble() < 0.12) {
            "double-tap $name" to {
                device.click(x, y)
                Thread.sleep(45)
                device.click(x, y)
            }
        } else {
            "tap $name" to { device.click(x, y) }
        }
    }

    // endregion

    // region The walk

    private fun outputDirectory(name: String): File {
        val base = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)
            ?: InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        return File(base, "explorer/$name")
    }

    private fun record(step: Int, seed: Long, action: String, snapshot: UiSnapshot, violations: List<Violation>, frames: JSONObject) {
        val fresh = violations.filter { seen.add(it.key) }
        var shot: String? = null
        val firstVisit = seen.add("screen|${snapshot.signature}")
        if (fresh.isNotEmpty() || firstVisit) {
            val file = File(trace.directory, "step-%04d.png".format(step))
            if (device.takeScreenshot(file)) shot = file.name
        }
        trace.write(JSONObject().apply {
            put("run", runId)
            put("seed", seed)
            put("step", step)
            put("signature", snapshot.signature)
            put("action", action)
            put("violations", org.json.JSONArray(violations.map { it.toJson() }))
            put("fresh", fresh.size)
            put("frames", frames)
            shot?.let { put("screenshot", it) }
        })
        fresh.forEach { Log.w(TAG, "GOLDBERRY ${it.property} ${it.severity} ${it.summary} :: ${it.details} @ ${it.signature}") }
    }

    /** The seeded random walk. */
    @Test
    fun walk() {
        val seed = args.getString("explorerSeed")?.toLong() ?: 101L
        val steps = args.getString("explorerSteps")?.toInt() ?: 40
        val page = args.getString("explorerPage") ?: "vault-shrincs"
        val data = args.getString("explorerData") ?: "demo"
        runId = "walk-$page-$data-$seed-${System.currentTimeMillis() / 1000}"
        trace = TraceWriter(outputDirectory(runId))
        val random = Random(seed)
        launch(page, data)
        var before = UiSnapshot.capture()
        val tried = HashMap<String, Int>()
        var stuckFor = 0
        record(0, seed, "launch", before, ExplorerInvariants.always(before), drainFrames(before.signature).first)
        for (step in 1..steps) {
            var (action, act) = plan(before, random, tried, stuckFor)
            act()
            Thread.sleep(350)
            var after = UiSnapshot.capture()
            if (!after.has("shrincs-vault-screen")) {
                // Left the vault (Back from the page goes to the wallet, or out of the app): start the page again.
                launch(page, data)
                // Let the screen's own transition finish before judging it.
                Thread.sleep(700)
                after = UiSnapshot.capture()
                action = "relaunch after $action"
            } else if (action == "recreate") {
                // The catalogue page keeps its made-up vault in the composition, so a
                // recreate starts it over from its data. (The app's own vault lives in
                // the app container and survives; the live walk checks that.)
                action = "relaunch by recreate"
            }
            val (frameSummary, frameFinding) = drainFrames(after.signature)
            val violations = ExplorerInvariants.always(after) + ExplorerInvariants.across(before, after, action) + listOfNotNull(frameFinding)
            record(step, seed, action, after, violations, frameSummary)
            stuckFor = if (after.signature == before.signature) stuckFor + 1 else 0
            before = after
        }
        Log.i(TAG, "GOLDBERRY done $runId findings=${seen.count { !it.startsWith("screen|") }} screens=${seen.count { it.startsWith("screen|") }}")
    }

    /**
     * The live vault on Liquid Testnet, reached as a person reaches it: the
     * wallet, its vault row, then Liquid SHRINCS in the picker. Real faucet
     * coins and real signing, on the test network only; the explorer never
     * runs this on a wallet on Bitcoin's main network, where the Liquid vault
     * is not offered.
     */
    @Test
    fun liveWalk() {
        val seed = args.getString("explorerSeed")?.toLong() ?: 7L
        val steps = args.getString("explorerSteps")?.toInt() ?: 40
        runId = "live-$seed-${System.currentTimeMillis() / 1000}"
        trace = TraceWriter(outputDirectory(runId))
        val random = Random(seed)
        fun openVault(): Boolean {
            var s = UiSnapshot.capture()
            if (s.has("shrincs-vault-screen")) return true
            if (!s.has("vault-rail-shrincs") && !s.has("felt.wallet.vault")) {
                scenario?.close()
                scenario = ActivityScenario.launch(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                attachFrames()
                waitFor(30_000) { UiSnapshot.capture().has("felt.wallet.vault") }
                s = UiSnapshot.capture()
            }
            s.byTag("felt.wallet.vault")?.let { device.click(it.bounds.centerX(), it.bounds.centerY()) }
            waitFor { UiSnapshot.capture().has("vault-rail-shrincs") }
            UiSnapshot.capture().byTag("vault-rail-shrincs")?.let { device.click(it.bounds.centerX(), it.bounds.centerY()) }
            return waitFor(20_000) { UiSnapshot.capture().has("shrincs-vault-screen") }
        }
        assumeTrue("The wallet offers the Liquid vault (a test network)", openVault())
        var before = UiSnapshot.capture()
        val tried = HashMap<String, Int>()
        var stuckFor = 0
        record(0, seed, "open", before, ExplorerInvariants.always(before), drainFrames(before.signature).first)
        for (step in 1..steps) {
            var (action, act) = plan(before, random, tried, stuckFor)
            act()
            Thread.sleep(350)
            var after = UiSnapshot.capture()
            if (!after.has("shrincs-vault-screen")) {
                openVault()
                Thread.sleep(700)
                after = UiSnapshot.capture()
                action = "relaunch after $action"
            }
            val (frameSummary, frameFinding) = drainFrames(after.signature)
            val violations = ExplorerInvariants.always(after) + ExplorerInvariants.across(before, after, action) + listOfNotNull(frameFinding)
            record(step, seed, action, after, violations, frameSummary)
            stuckFor = if (after.signature == before.signature) stuckFor + 1 else 0
            before = after
        }
        Log.i(TAG, "GOLDBERRY done $runId findings=${seen.count { !it.startsWith("screen|") }} screens=${seen.count { it.startsWith("screen|") }}")
    }

    /**
     * The sweep: every page and data set, held at rest and then played
     * through a whole spend, checked at each beat.
     */
    @Test
    fun sweep() {
        val label = args.getString("explorerLabel") ?: "default"
        runId = "sweep-$label-${System.currentTimeMillis() / 1000}"
        trace = TraceWriter(outputDirectory(runId))
        var step = 0
        val pages = listOf("vault-shrincs", "vault-shrincs-stateless", "vault-shrincs-signing")
        val datas = listOf("demo", "worst", "empty", "one", "huge")
        for (page in pages) for (data in datas) {
            launch(page, data)
            Thread.sleep(900)
            var before = UiSnapshot.capture()
            record(step++, 0, "sweep $page $data", before, ExplorerInvariants.always(before) + listOfNotNull(drainFrames(before.signature).second), JSONObject())
            // Scrolled to the end too: what is under the fold at this text size.
            device.swipe(before.viewport.centerX(), (before.viewport.height() * 0.75).toInt(), before.viewport.centerX(), (before.viewport.height() * 0.25).toInt(), 15)
            Thread.sleep(500)
            val scrolled = UiSnapshot.capture()
            record(step++, 0, "sweep $page $data scrolled", scrolled, ExplorerInvariants.always(scrolled), JSONObject())
            device.swipe(before.viewport.centerX(), (before.viewport.height() * 0.25).toInt(), before.viewport.centerX(), (before.viewport.height() * 0.75).toInt(), 15)
            Thread.sleep(400)
            // Play a spend through, where there is one to play.
            val sign = UiSnapshot.capture().byTag("shrincs-sign") ?: UiSnapshot.capture().byTag("shrincs-move-in")
            if (sign != null) {
                device.click(sign.bounds.centerX(), sign.bounds.centerY())
                val start = System.currentTimeMillis()
                before = UiSnapshot.capture()
                while (System.currentTimeMillis() - start < 9_000) {
                    Thread.sleep(250)
                    val after = UiSnapshot.capture()
                    val (frameSummary, frameFinding) = drainFrames(after.signature)
                    record(step++, 0, "sweep $page $data playing", after, ExplorerInvariants.always(after) + ExplorerInvariants.across(before, after, "wait") + listOfNotNull(frameFinding), frameSummary)
                    before = after
                    if (after.stage == "Confirmed") break
                }
            }
        }
        Log.i(TAG, "GOLDBERRY done $runId findings=${seen.count { !it.startsWith("screen|") }}")
    }

    // endregion

    private companion object {
        const val TAG = "Goldberry"

        /** The catalogue's own data picker along the bottom. */
        val DATA_LABELS = setOf("Demo", "Worst case", "Empty", "One", "Many")
    }
}
