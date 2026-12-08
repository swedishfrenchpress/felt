package com.swedishfrenchpress.felt.ui.bombadil

import android.app.Activity
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ViolationSeverity {
    CRITICAL,
    HIGH,
    MEDIUM,
    INFO,
}

@Serializable
data class BoundsDto(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height

    companion object {
        fun from(rect: Rect) = BoundsDto(rect.left, rect.top, rect.right, rect.bottom)
    }
}

data class ExtractedNode(
    val id: Int,
    val parentId: Int?,
    val depth: Int,
    val testTag: String?,
    val texts: List<String>,
    val editableText: String?,
    val contentDescriptions: List<String>,
    val stateDescription: String?,
    val error: String?,
    val role: Role?,
    val boundsInRoot: Rect,
    val isClickable: Boolean,
    val isEnabled: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val isHorizontalScrollable: Boolean,
    val isInsideHorizontalScrollable: Boolean,
    val isInsideVerticalScrollable: Boolean,
    val isDialogOrModal: Boolean,
    val isInModalSubtree: Boolean,
    val isTextEllipsized: Boolean?,
) {
    val primaryLabel: String
        get() = texts.firstOrNull { it.isNotBlank() }
            ?: contentDescriptions.firstOrNull { it.isNotBlank() }
            ?: editableText?.takeIf { it.isNotBlank() }
            ?: testTag
            ?: "node#$id"

    val stableKey: String
        get() = listOfNotNull(
            testTag?.let { "tag:$it" },
            texts.firstOrNull { it.isNotBlank() }?.take(32)?.let { "txt:$it" },
            contentDescriptions.firstOrNull { it.isNotBlank() }?.take(32)?.let { "desc:$it" },
            role?.toString()?.let { "role:$it" },
        ).joinToString("|").ifEmpty { "id:$id" }
}

@Serializable
data class WalletObservation(
    val isInitialized: Boolean,
    val hasWallet: Boolean,
    val balanceSats: Long,
    val txCount: Int,
    val pendingCount: Int,
    val isSyncing: Boolean,
    val serverReachable: Boolean,
    val networkId: String,
    val vaultStage: String?,
    val isVaultSearching: Boolean,
    val useBitcoinSymbol: Boolean,
    val appTheme: String,
)

@Serializable
data class FrameWindowSummary(
    val frameCount: Int,
    val jankyFrames16ms: Int,
    val severeFrames32ms: Int,
    val frozenFrames700ms: Int,
    val p50Ms: Double,
    val p95Ms: Double,
    val maxFrameMs: Double,
    val maxLayoutMeasureMs: Double,
    val maxDrawMs: Double,
    val maxSyncMs: Double,
    val maxAnimationMs: Double,
    val maxUnknownDelayMs: Double = 0.0,
    val maxGpuMs: Double = 0.0,
) {
    companion object {
        val Empty = FrameWindowSummary(0, 0, 0, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    }
}

data class FrameMetricSample(
    val totalMs: Double,
    val layoutMeasureMs: Double,
    val drawMs: Double,
    val syncMs: Double,
    val animationMs: Double,
    val inputMs: Double,
    val unknownDelayMs: Double,
    val gpuMs: Double,
    val firstDraw: Boolean,
)

data class UiStateSnapshot(
    val stepIndex: Int,
    val timestampMs: Long,
    val screenTag: String,
    val modalTag: String?,
    val viewportWidthPx: Int,
    val viewportHeightPx: Int,
    val density: Float,
    val fontScale: Float,
    val nodes: List<ExtractedNode>,
    val unmergedTexts: List<ExtractedNode>,
    val wallet: WalletObservation,
    val framesSinceLastStep: FrameWindowSummary,
) {
    val visibleNodes: List<ExtractedNode>
        get() = nodes.filter {
            it.boundsInRoot.width > 1f &&
                it.boundsInRoot.height > 1f &&
                it.boundsInRoot.bottom > 0f &&
                it.boundsInRoot.top < viewportHeightPx.toFloat() &&
                it.boundsInRoot.right > 0f &&
                it.boundsInRoot.left < viewportWidthPx.toFloat()
        }

    val stateSignature: String
        get() {
            val activeTags = visibleNodes.mapNotNull { it.testTag }.distinct().sorted().take(12)
            return "$screenTag|${modalTag ?: "-"}|${activeTags.joinToString(",")}"
        }
}

sealed interface UiAction {
    val kind: String
    val summary: String

    data class TapNode(
        val target: ExtractedNode,
        override val summary: String = "tap(${target.stableKey})",
    ) : UiAction {
        override val kind: String = "tap"
    }

    data class DoubleTapNode(
        val target: ExtractedNode,
        override val summary: String = "double_tap(${target.stableKey})",
    ) : UiAction {
        override val kind: String = "double_tap"
    }

    data class TypeText(
        val target: ExtractedNode,
        val text: String,
        val replace: Boolean,
        val submitIme: Boolean = false,
        override val summary: String = "type(${target.stableKey}, len=${text.length}, replace=$replace, ime=$submitIme)",
    ) : UiAction {
        override val kind: String = "type"
    }

    data class ScrollVertical(
        val target: ExtractedNode,
        val forward: Boolean,
        override val summary: String = "scroll(${target.stableKey}, forward=$forward)",
    ) : UiAction {
        override val kind: String = "scroll"
    }

    data class PressBack(
        override val summary: String = "press_back",
    ) : UiAction {
        override val kind: String = "back"
    }

    data class RecreateActivity(
        override val summary: String = "recreate_activity",
    ) : UiAction {
        override val kind: String = "recreate"
    }

    data class TriggerSync(
        override val summary: String = "trigger_sync",
    ) : UiAction {
        override val kind: String = "sync"
    }

    data class WaitSettle(
        val millis: Long = 350L,
        override val summary: String = "wait(${millis}ms)",
    ) : UiAction {
        override val kind: String = "wait"
    }
}

@Serializable
data class InvariantViolation(
    val severity: String,
    val ruleId: String,
    val title: String,
    val detail: String,
    val stepIndex: Int,
    val screenTag: String,
    val nodeKey: String? = null,
    val bounds: BoundsDto? = null,
    val screenshotPath: String? = null,
)

@Serializable
data class StepTraceRecord(
    val stepIndex: Int,
    val seed: Long,
    val actionKind: String,
    val actionSummary: String,
    val beforeScreen: String,
    val afterScreen: String,
    val modalTag: String?,
    val durationMs: Long,
    val frames: FrameWindowSummary,
    val violationCount: Int,
    val violations: List<InvariantViolation>,
)

/**
 * Attaches a real [Window.OnFrameMetricsAvailableListener] to the live Activity
 * window on API 24+ so every Bombadil step attributes real hardware frame
 * timings directly to the UI action that caused them.
 */
class LiveFrameMetricsRecorder {
    private val thread = HandlerThread("bombadil-frame-metrics").apply { start() }
    private val handler = Handler(thread.looper)
    private val samples = CopyOnWriteArrayList<FrameMetricSample>()
    private var attachedWindow: Window? = null

    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        val totalMs = metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0
        val layoutMs = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1_000_000.0
        val drawMs = metrics.getMetric(FrameMetrics.DRAW_DURATION) / 1_000_000.0
        val syncMs = metrics.getMetric(FrameMetrics.SYNC_DURATION) / 1_000_000.0
        val animMs = metrics.getMetric(FrameMetrics.ANIMATION_DURATION) / 1_000_000.0
        val inputMs = metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) / 1_000_000.0
        val unknownDelayMs = metrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION) / 1_000_000.0
        val gpuMs = (
            metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
                metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
            ) / 1_000_000.0
        val firstDraw = metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L
        if (totalMs in 0.0..60_000.0) {
            samples.add(
                FrameMetricSample(
                    totalMs = totalMs,
                    layoutMeasureMs = layoutMs,
                    drawMs = drawMs,
                    syncMs = syncMs,
                    animationMs = animMs,
                    inputMs = inputMs,
                    unknownDelayMs = unknownDelayMs,
                    gpuMs = gpuMs,
                    firstDraw = firstDraw,
                ),
            )
        }
    }

    fun attach(activity: Activity) {
        activity.runOnUiThread {
            detachInternal()
            val window = activity.window ?: return@runOnUiThread
            window.addOnFrameMetricsAvailableListener(listener, handler)
            attachedWindow = window
        }
    }

    fun drainSummary(): FrameWindowSummary {
        if (samples.isEmpty()) return FrameWindowSummary.Empty
        val batch = ArrayList<FrameMetricSample>(samples.size)
        val iter = samples.iterator()
        while (iter.hasNext()) {
            batch.add(iter.next())
        }
        samples.clear()
        val nonFirst = batch.filterNot { it.firstDraw }.ifEmpty { batch }
        val sortedTotals = nonFirst.map { it.totalMs }.sorted()
        fun pct(p: Double): Double {
            if (sortedTotals.isEmpty()) return 0.0
            val idx = ((sortedTotals.size - 1) * p).toInt().coerceIn(0, sortedTotals.lastIndex)
            return sortedTotals[idx]
        }
        return FrameWindowSummary(
            frameCount = nonFirst.size,
            jankyFrames16ms = nonFirst.count { it.totalMs > 16.67 },
            severeFrames32ms = nonFirst.count { it.totalMs > 33.33 },
            frozenFrames700ms = nonFirst.count { it.totalMs >= 700.0 },
            p50Ms = pct(0.50),
            p95Ms = pct(0.95),
            maxFrameMs = sortedTotals.maxOrNull() ?: 0.0,
            maxLayoutMeasureMs = nonFirst.maxOfOrNull { it.layoutMeasureMs } ?: 0.0,
            maxDrawMs = nonFirst.maxOfOrNull { it.drawMs } ?: 0.0,
            maxSyncMs = nonFirst.maxOfOrNull { it.syncMs } ?: 0.0,
            maxAnimationMs = nonFirst.maxOfOrNull { it.animationMs } ?: 0.0,
            maxUnknownDelayMs = nonFirst.maxOfOrNull { it.unknownDelayMs } ?: 0.0,
            maxGpuMs = nonFirst.maxOfOrNull { it.gpuMs } ?: 0.0,
        )
    }

    fun close() {
        detachInternal()
        thread.quitSafely()
    }

    private fun detachInternal() {
        val window = attachedWindow ?: return
        runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
        attachedWindow = null
    }
}

object SemanticsTreeExtractor {
    fun extractTree(roots: List<SemanticsNode>): List<ExtractedNode> {
        val result = ArrayList<ExtractedNode>(128)
        for (root in roots) {
            walk(
                node = root,
                parentId = null,
                depth = 0,
                inHorizontalScroll = false,
                inVerticalScroll = false,
                inModal = false,
                out = result,
            )
        }
        return result
    }

    private fun walk(
        node: SemanticsNode,
        parentId: Int?,
        depth: Int,
        inHorizontalScroll: Boolean,
        inVerticalScroll: Boolean,
        inModal: Boolean,
        out: MutableList<ExtractedNode>,
    ) {
        val config = node.config
        val testTag = config.getOrNull(SemanticsProperties.TestTag)
        val texts = config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
        val editable = config.getOrNull(SemanticsProperties.EditableText)?.text
        val descs = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val stateDesc = config.getOrNull(SemanticsProperties.StateDescription)
        val error = config.getOrNull(SemanticsProperties.Error)
        val role = config.getOrNull(SemanticsProperties.Role)
        val isDisabled = config.getOrNull(SemanticsProperties.Disabled) != null
        val isClickable = config.getOrNull(SemanticsActions.OnClick) != null
        val isEditable = config.getOrNull(SemanticsActions.SetText) != null || editable != null
        val horizAxis = config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
        val vertAxis = config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
        val isHorizontalScrollable = horizAxis != null
        val isVerticalScrollable = vertAxis != null || config.getOrNull(SemanticsActions.ScrollBy) != null
        val isDialog = config.getOrNull(SemanticsProperties.IsDialog) != null ||
            config.getOrNull(SemanticsProperties.IsPopup) != null ||
            (testTag != null && testTag.startsWith("felt.sheet."))

        var isEllipsized: Boolean? = null
        val getLayout = config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        if (getLayout != null && texts.isNotEmpty()) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            val ok = runCatching { getLayout.invoke(layouts) }.getOrDefault(false)
            if (ok && layouts.isNotEmpty()) {
                isEllipsized = layouts.any { layout ->
                    (0 until layout.lineCount).any { line -> layout.isLineEllipsized(line) }
                }
            }
        }

        val nowInModal = inModal || isDialog
        out.add(
            ExtractedNode(
                id = node.id,
                parentId = parentId,
                depth = depth,
                testTag = testTag,
                texts = texts,
                editableText = editable,
                contentDescriptions = descs,
                stateDescription = stateDesc,
                error = error,
                role = role,
                boundsInRoot = node.boundsInRoot,
                isClickable = isClickable,
                isEnabled = !isDisabled,
                isEditable = isEditable,
                isScrollable = isVerticalScrollable || isHorizontalScrollable,
                isHorizontalScrollable = isHorizontalScrollable,
                isInsideHorizontalScrollable = inHorizontalScroll,
                isInsideVerticalScrollable = inVerticalScroll,
                isDialogOrModal = isDialog,
                isInModalSubtree = nowInModal,
                isTextEllipsized = isEllipsized,
            ),
        )
        val nextHoriz = inHorizontalScroll || isHorizontalScrollable
        val nextVert = inVerticalScroll || isVerticalScrollable
        for (child in node.children) {
            walk(
                node = child,
                parentId = node.id,
                depth = depth + 1,
                inHorizontalScroll = nextHoriz,
                inVerticalScroll = nextVert,
                inModal = nowInModal,
                out = out,
            )
        }
    }
}

class BombadilTraceWriter(private val file: File) {
    private val json = Json { encodeDefaults = true }

    init {
        file.parentFile?.mkdirs()
        if (file.exists()) file.delete()
    }

    fun append(record: StepTraceRecord) {
        file.appendText(json.encodeToString(record) + "\n")
    }
}
