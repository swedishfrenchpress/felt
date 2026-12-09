package com.swedishfrenchpress.felt.ui.explorer

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One node of the screen as an accessibility service reads it: what the
 * explorer checks and acts on. Test tags arrive as resource ids, because the
 * app sets `testTagsAsResourceId`.
 */
data class UiNode(
    val index: Int,
    val parent: Int?,
    val tag: String,
    val text: String,
    val description: String,
    val className: String,
    val clickable: Boolean,
    val enabled: Boolean,
    val scrollable: Boolean,
    /** Somewhere under a node that scrolls sideways: running off the edge is its point. */
    val inSidewaysScroller: Boolean,
    val bounds: Rect,
    val visible: Boolean,
    /** Its bounds as reported, before clipping: for running off the side. */
    val rawBounds: Rect = bounds,
) {
    /** Everything this node says, as one string. */
    val words: String get() = listOf(text, description).filter { it.isNotBlank() }.joinToString(" ")
    val label: String get() = text.ifBlank { description }
    val isControl: Boolean get() = clickable && enabled && visible
}

/** The screen at one step. */
data class UiSnapshot(
    val nodes: List<UiNode>,
    /** The window, in pixels. */
    val viewport: Rect,
    val density: Float,
    val packageName: String,
) {
    fun byTag(tag: String): UiNode? = nodes.firstOrNull { it.tag == tag && it.visible }

    /**
     * The debug catalogue's data picker along the bottom (Demo, Worst case and
     * so on). It is not part of the app: the checks leave it alone.
     */
    val dataPicker: Rect? by lazy {
        // Its labels shorten at the largest text sizes ("Worst"), so any one of them will do.
        val labels = nodes.filter { n -> n.visible && DATA_LABEL_STARTS.any { n.label.startsWith(it) } && n.bounds.top > viewport.bottom - viewport.height() / 6 }
        if (labels.size < 2) return@lazy null
        val top = labels.minOf { it.bounds.top }
        Rect(viewport.left, top - 64, viewport.right, viewport.bottom)
    }

    fun inDataPicker(n: UiNode): Boolean = dataPicker?.let { Rect.intersects(it, n.bounds) && n.bounds.top >= it.top } == true
    fun has(tag: String): Boolean = byTag(tag) != null

    /** The stage the words under the picture say, from their first sentence. */
    val stage: String? get() = byTag("shrincs-stage")?.description?.substringBefore(".")?.trim()?.ifEmpty { null }

    /**
     * Where the explorer is: the stage, which button the bar holds, whether
     * the fallback is in use, and the first few controls. Two snapshots with
     * one signature are one place.
     */
    val signature: String
        get() {
            val bar = listOf("shrincs-move-in", "shrincs-sign", "shrincs-cancel", "shrincs-next").firstOrNull(::has) ?: "none"
            val picture = byTag("shrincs-picture")?.description.orEmpty()
            val path = if ("fallback" in picture) "fallback" else "stateful"
            val controls = nodes.filter { it.isControl }.map { it.tag.ifEmpty { it.label.take(16) } }.distinct().take(5)
            return "${stage ?: "unknown"}|bar:$bar|$path|${controls.joinToString(",")}"
        }

    fun toJson(): JSONArray = JSONArray().apply {
        nodes.filter { it.visible }.forEach { n ->
            put(JSONObject().apply {
                put("tag", n.tag)
                put("text", n.text.take(80))
                put("desc", n.description.take(80))
                put("bounds", n.bounds.flattenToString())
                put("click", n.clickable)
            })
        }
    }

    companion object {
        /** Reads the window in front, all of it in one pass. */
        fun capture(): UiSnapshot {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val automation = instrumentation.uiAutomation
            val density = instrumentation.targetContext.resources.displayMetrics.density
            var root: AccessibilityNodeInfo? = null
            repeat(10) {
                root = automation.rootInActiveWindow
                if (root != null) return@repeat
                Thread.sleep(100)
            }
            val top = root ?: return UiSnapshot(emptyList(), Rect(), density, "")
            val viewport = Rect().also { top.getBoundsInScreen(it) }
            val nodes = mutableListOf<UiNode>()
            // Compose reports a node's bounds whole, even where a scroller cuts it
            // off: clip each to the nearest scroller above it, as the eye sees it.
            fun walk(info: AccessibilityNodeInfo, parent: Int?, sideways: Boolean, clip: Rect = viewport) {
                val raw = Rect().also { info.getBoundsInScreen(it) }
                val bounds = Rect(raw)
                // Sideways, only a scroller clips: keep the left and right as reported.
                val vertical = Rect(Int.MIN_VALUE / 2, clip.top, Int.MAX_VALUE / 2, clip.bottom)
                if (!bounds.intersect(vertical)) bounds.set(bounds.left, bounds.top, bounds.left, bounds.top)
                val index = nodes.size
                val tag = info.viewIdResourceName.orEmpty()
                // Compose marks a horizontal scroller with its own action; treat any HorizontalScrollView or a LazyRow alike.
                val scrollsSideways = info.className?.contains("HorizontalScroll") == true ||
                    info.actionList.any { it.id == android.R.id.accessibilityActionScrollLeft || it.id == android.R.id.accessibilityActionScrollRight }
                nodes += UiNode(
                    index = index,
                    parent = parent,
                    tag = tag,
                    text = info.text?.toString().orEmpty(),
                    description = info.contentDescription?.toString().orEmpty(),
                    className = info.className?.toString().orEmpty(),
                    clickable = info.isClickable,
                    enabled = info.isEnabled,
                    scrollable = info.isScrollable,
                    inSidewaysScroller = sideways,
                    bounds = bounds,
                    visible = info.isVisibleToUser && bounds.width() > 0 && bounds.height() > 0,
                    rawBounds = raw,
                )
                val childClip = if (info.isScrollable && !scrollsSideways) Rect(bounds) else clip
                for (i in 0 until info.childCount) {
                    val child = info.getChild(i) ?: continue
                    walk(child, index, sideways || scrollsSideways, childClip)
                }
            }
            walk(top, null, false)
            return UiSnapshot(nodes, viewport, density, top.packageName?.toString().orEmpty())
        }
    }
}

private val DATA_LABEL_STARTS = listOf("Demo", "Worst", "Empty", "One", "Many")

/** What broke, small enough for one line of the trace. */
data class Violation(
    val property: String,
    val severity: String,
    val summary: String,
    val details: String,
    val signature: String,
) {
    /** One finding per property and place, however often the walk sees it. */
    val key: String get() = "$property|${signature.substringBefore("|")}|$summary"

    fun toJson() = JSONObject().apply {
        put("property", property)
        put("severity", severity)
        put("summary", summary)
        put("details", details)
        put("screenSignature", signature)
    }
}

/** Every step, one JSON line, flushed as it is written, so a crash still leaves the trace up to it. */
class TraceWriter(val directory: File) {
    private val file = File(directory, "trace.jsonl")

    init {
        directory.mkdirs()
    }

    fun write(record: JSONObject) {
        file.appendText(record.toString() + "\n")
    }
}
