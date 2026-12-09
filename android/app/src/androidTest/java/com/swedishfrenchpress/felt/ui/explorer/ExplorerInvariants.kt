package com.swedishfrenchpress.felt.ui.explorer

import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The properties every step is checked against: the general ones from the
 * goldberry catalogue (P2 to P7) and felt's own rules for the Liquid vault
 * (SH1 to SH5), from DESIGN.md "SHRINCS vault picture" and the user's copy
 * rules. A pure function of snapshots, so the walk, the sweep and the
 * regression tests share it.
 */
object ExplorerInvariants {
    /** The order the words under the picture may move in during one spend. */
    val stageOrder = listOf("Protected", "Signing", "Found it", "Matched key", "Sending", "Confirmed")

    private val placeholder = Regex("""\bNaN\b|\bInfinity\b|\bnull\b|\bTODO\b|\bFIXME\b|%@|%s|%d|\{\d+\}""")
    private val forbiddenGlyphs = listOf("·", "→", "←", "↗", "↘", "↖", "↙")
    private val bracketLabel = Regex("""\[\s*[A-Z][A-Z0-9 ]+\s*]""")
    private val leafNumber = Regex("""\b[Ll]eaf (\d+)\b""")
    /** The finished spend's line: "Leaf 3 signs the next spend". */
    private val nextLeaf = Regex("""\bLeaf (\d+) signs the next spend""")

    fun always(s: UiSnapshot): List<Violation> {
        val out = mutableListOf<Violation>()
        val sig = s.signature
        val dp = s.density
        val visible = s.nodes.filter { it.visible && !s.inDataPicker(it) }

        // P2: the screen is not blank.
        if (visible.none { (it.words.isNotBlank() || it.clickable) && it.bounds.width() > 2 * dp && it.bounds.height() > 2 * dp }) {
            out += Violation("P2", "critical", "Blank screen", "nodes=${s.nodes.size}", sig)
        }

        for (n in visible) {
            val words = n.words
            // P3: no placeholder or corrupt text.
            placeholder.find(words)?.let {
                out += Violation("P3", "critical", "Placeholder text (${n.tag.ifEmpty { "text" }})", "'${it.value}' in '${words.take(90)}'", sig)
            }
            // SH5: felt's copy rules. No middle-dot separators, arrow glyphs or bracketed labels.
            forbiddenGlyphs.firstOrNull { it in words }?.let {
                out += Violation("SH5", "medium", "Forbidden glyph '$it' in copy", "'${words.take(90)}' tag=${n.tag}", sig)
            }
            bracketLabel.find(words)?.let {
                out += Violation("SH5", "medium", "Bracketed label in copy", "'${it.value}'", sig)
            }
            // P4: an amount never ends in an ellipsis.
            if ((words.contains("sat") || words.contains(" ms")) && (words.endsWith("…") || words.endsWith("..."))) {
                out += Violation("P4", "high", "Amount truncated", "'${words.take(90)}'", sig)
            }
            // P5: nothing runs off the side.
            if (!n.inSidewaysScroller && n.words.isNotBlank() && n.bounds.right > s.viewport.left && n.bounds.left < s.viewport.right) {
                val right = (n.bounds.right - s.viewport.right) / dp
                val left = (s.viewport.left - n.bounds.left) / dp
                if (right > 2.5f || left > 2.5f) {
                    out += Violation("P5", "medium", "Clipped off the side (${n.tag.ifEmpty { n.label.take(24) }})", "bounds=${n.bounds.toShortString()} viewport=${s.viewport.toShortString()} over=${max(right, left)}dp", sig)
                }
            }
            // P7: a control says what it is.
            // A Compose button's label is a node or two under it: look at every descendant.
            if (n.isControl && n.label.isBlank() && visible.none { it.words.isNotBlank() && isAncestor(s, n, it) }) {
                out += Violation("P7", "medium", "Control with no label (${n.tag.ifEmpty { n.className }})", "bounds=${n.bounds.toShortString()}", sig)
            }
        }

        // P6: distinct controls do not overlap.
        val controls = visible.filter { it.isControl && !it.inSidewaysScroller }.take(80)
        for (i in controls.indices) for (j in i + 1 until controls.size) {
            val a = controls[i]
            val b = controls[j]
            if (isAncestor(s, a, b) || isAncestor(s, b, a)) continue
            if (a.tag.startsWith("vault-rail-") && b.tag.startsWith("vault-rail-")) continue
            // The bar's one button cross-fades into the next over 200 ms: the two stand together only then.
            if (a.tag in BAR_BUTTONS && b.tag in BAR_BUTTONS) continue
            val inter = Rect()
            if (!inter.setIntersect(a.bounds, b.bounds)) continue
            val smaller = min(area(a.bounds), area(b.bounds)).coerceAtLeast(1)
            if (inter.width() / dp >= 6 && inter.height() / dp >= 6 && area(inter) > smaller / 4) {
                out += Violation("P6", "high", "Controls overlap (${a.tag.ifEmpty { a.label.take(20) }} / ${b.tag.ifEmpty { b.label.take(20) }})", "a=${a.bounds.toShortString()} b=${b.bounds.toShortString()}", sig)
            }
        }

        // SH1: one leaf at a time. Every "leaf N" on the screen names the same leaf,
        // except that a finished spend says which leaf signs the next one: that
        // one, and only as the leaf after.
        val nexts = mutableListOf<Int>()
        val leaves = visible.flatMap { n ->
            nextLeaf.findAll(n.words).forEach { nexts += it.groupValues[1].toInt() }
            leafNumber.findAll(nextLeaf.replace(n.words, "")).map { it.groupValues[1].toInt() to n.tag.ifEmpty { n.label.take(30) } }.toList()
        }
        val named = leaves.map { it.first }.distinct()
        val wrongNext = nexts.distinct().filter { next -> named.size != 1 || next != named[0] + 1 }
        if (named.size > 1 || wrongNext.isNotEmpty()) {
            out += Violation("SH1", "high", "Two leaves named at once", (leaves.map { "${it.first}@${it.second}" } + nexts.map { "next $it" }).joinToString(), sig)
        }

        // SH2: once a spend is signed it has been sent, so nothing offers to cancel it.
        val stage = s.stage
        if (stage != null && stage in listOf("Found it", "Matched key", "Sending", "Confirmed") && s.has("shrincs-cancel")) {
            out += Violation("SH2", "high", "Cancel offered after signing", "stage=$stage", sig)
        }
        return out
    }

    /**
     * Across one step: the words move only along a spend's order (SH3), and
     * what sits under the picture holds its place while the stage changes (SH4).
     */
    fun across(before: UiSnapshot, after: UiSnapshot, action: String): List<Violation> {
        val out = mutableListOf<Violation>()
        val from = before.stage
        val to = after.stage
        if (from != null && to != null && from != to) {
            val a = stageOrder.indexOf(from)
            val b = stageOrder.indexOf(to)
            val allowed = a < 0 || b < 0 || b > a ||
                (from == "Signing" && to == "Protected") || // cancelled before it was signed
                (from == "Confirmed" && to == "Protected") || // Back to Home, ending the finish in place
                action.startsWith("relaunch") || // a fresh launch starts over
                // The catalogue's data picker swaps the made-up vault for another: also a fresh start.
                "data:" in action
            if (!allowed) out += Violation("SH3", "high", "Stage went backwards", "$from -> $to after $action", after.signature)
        }
        // SH4: nothing under the picture moves when only the stage changes.
        val pictureBefore = before.byTag("shrincs-picture")
        val pictureAfter = after.byTag("shrincs-picture")
        val rowBefore = before.byTag("shrincs-toggle-path")
        val rowAfter = after.byTag("shrincs-toggle-path")
        if (from != to && pictureBefore != null && pictureAfter != null && rowBefore != null && rowAfter != null &&
            pictureBefore.bounds.top == pictureAfter.bounds.top
        ) {
            val moved = abs(rowAfter.bounds.top - rowBefore.bounds.top) / after.density
            if (moved > 1.5f) {
                out += Violation("SH4", "medium", "Row under the picture moved with the stage", "$from -> $to moved ${moved}dp", after.signature)
            }
        }
        return out
    }

    private val BAR_BUTTONS = setOf("shrincs-move-in", "shrincs-sign", "shrincs-cancel", "shrincs-next")

    private fun area(r: Rect) = r.width() * r.height()

    private fun isAncestor(s: UiSnapshot, a: UiNode, b: UiNode): Boolean {
        var p = b.parent
        while (p != null) {
            if (p == a.index) return true
            p = s.nodes[p].parent
        }
        return false
    }
}
