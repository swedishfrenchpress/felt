package com.swedishfrenchpress.felt.ui.bombadil

import androidx.compose.ui.geometry.Rect
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import kotlin.math.max
import kotlin.math.min

/**
 * Bombadil-style continuous invariants (`always`) and temporal properties
 * (`implies`, `eventually`) evaluated on every exploration step.
 */
class BombadilInvariantChecker {
    private val moneyPattern = Regex("""^[+-]?\s*(₿\s?[\d,]+(\.\d+)?|[\d,]+(\.\d+)?\s?(sat|sats|BTC)|[$€£¥]\s?[\d,]+(\.\d+)?).*""")
    private val brokenMathPattern = Regex("""\b(NaN|Infinity|-Infinity|null|TODO|FIXME)\b""")
    private val maskedSeedDots = Regex("""^•+$""")

    // Track consecutive steps stuck on a blocking loading state.
    private var consecutiveBlockingLoadingSteps = 0

    // Known screen root tags in felt.
    private val knownScreenTags = setOf(
        UiTestTags.WalletScreen,
        UiTestTags.ReceiveScreen,
        UiTestTags.SendScreen,
        UiTestTags.HistoryScreen,
        UiTestTags.VaultScreen,
        UiTestTags.VaultIntro,
        UiTestTags.VaultSearch,
        UiTestTags.SettingsScreen,
        UiTestTags.SettingsThemeScreen,
        UiTestTags.ServerScreen,
        UiTestTags.OnboardingRoot,
        UiTestTags.ScannerRoot,
    )

    fun evaluateStep(
        before: UiStateSnapshot?,
        action: UiAction?,
        after: UiStateSnapshot,
        uncaughtCrash: Throwable?,
    ): List<InvariantViolation> {
        val violations = mutableListOf<InvariantViolation>()

        // P1: No uncaught crash
        if (uncaughtCrash != null) {
            violations += InvariantViolation(
                severity = ViolationSeverity.CRITICAL.name,
                ruleId = "P1_NO_CRASH",
                title = "Uncaught exception during UI exploration",
                detail = "${uncaughtCrash::class.java.simpleName}: ${uncaughtCrash.message}",
                stepIndex = after.stepIndex,
                screenTag = after.screenTag,
            )
            return violations
        }

        // P2: Non-empty rendered viewport
        if (after.visibleNodes.isEmpty()) {
            violations += InvariantViolation(
                severity = ViolationSeverity.CRITICAL.name,
                ruleId = "P2_NON_EMPTY_VIEWPORT",
                title = "Blank or empty semantics tree on screen",
                detail = "No visible Compose semantics nodes found inside ${after.viewportWidthPx}x${after.viewportHeightPx}",
                stepIndex = after.stepIndex,
                screenTag = after.screenTag,
            )
        }

        // P3: Copy rule — no middle dots (·) or bullets (•) as inline separators
        for (node in after.unmergedTexts) {
            if (!isVisibleInViewport(node.boundsInRoot, after)) continue
            for (text in node.texts) {
                val trimmed = text.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.contains('\u00B7') || (trimmed.contains('\u2022') && !maskedSeedDots.matches(trimmed))) {
                    violations += InvariantViolation(
                        severity = ViolationSeverity.HIGH.name,
                        ruleId = "P3_NO_DOT_SEPARATORS",
                        title = "Forbidden middle-dot or bullet separator in UI copy",
                        detail = "Rendered text \"$trimmed\" violates AGENTS.md copy rule",
                        stepIndex = after.stepIndex,
                        screenTag = after.screenTag,
                        nodeKey = node.stableKey,
                        bounds = BoundsDto.from(node.boundsInRoot),
                    )
                }
            }
        }

        // P4: No broken math / placeholder strings
        for (node in after.unmergedTexts) {
            if (!isVisibleInViewport(node.boundsInRoot, after)) continue
            if (node.isEditable) continue // Fuzz input fields may intentionally hold weird text
            for (text in node.texts) {
                // Skip full third-party legal license texts (e.g. SIL OFL "null and void").
                if (text.length > 200 && (text.contains("License", ignoreCase = true) || text.contains("Copyright", ignoreCase = true))) {
                    continue
                }
                val match = brokenMathPattern.find(text)
                if (match != null) {
                    violations += InvariantViolation(
                        severity = ViolationSeverity.HIGH.name,
                        ruleId = "P4_NO_BROKEN_PLACEHOLDERS",
                        title = "Broken placeholder or math token rendered in UI",
                        detail = "Text \"$text\" matched forbidden token '${match.value}'",
                        stepIndex = after.stepIndex,
                        screenTag = after.screenTag,
                        nodeKey = node.stableKey,
                        bounds = BoundsDto.from(node.boundsInRoot),
                    )
                }
            }
        }

        // P5: Money values are NEVER truncated (PRODUCT.md: "Money values are never truncated")
        for (node in after.unmergedTexts) {
            if (!isVisibleInViewport(node.boundsInRoot, after)) continue
            if (node.isEditable) continue
            for (text in node.texts) {
                val trimmed = text.trim()
                if (!moneyPattern.matches(trimmed)) continue
                val ellipsized = node.isTextEllipsized == true || trimmed.contains('…') || trimmed.contains("...")
                if (ellipsized) {
                    violations += InvariantViolation(
                        severity = ViolationSeverity.HIGH.name,
                        ruleId = "P5_NO_TRUNCATED_MONEY",
                        title = "Money amount is truncated or visually overflowing",
                        detail = "Amount \"$trimmed\" reported ellipsized/overflow (fontScale=${after.fontScale})",
                        stepIndex = after.stepIndex,
                        screenTag = after.screenTag,
                        nodeKey = node.stableKey,
                        bounds = BoundsDto.from(node.boundsInRoot),
                    )
                }
            }
        }

        // P6: Horizontal viewport clipping on non-horizontally-scrollable elements
        val tolerancePx = 4f * after.density
        for (node in after.visibleNodes) {
            if (node.isInsideHorizontalScrollable || node.isHorizontalScrollable) continue
            if (node.testTag == UiTestTags.AppRoot) continue
            val b = node.boundsInRoot
            if (b.width <= 1f || b.height <= 1f) continue
            // Skip decorative full-bleed backgrounds wider than screen (if no text & not clickable)
            val isImportant = node.isClickable || node.texts.isNotEmpty() || node.isEditable
            if (!isImportant) continue
            if (b.left < -tolerancePx || b.right > after.viewportWidthPx + tolerancePx) {
                violations += InvariantViolation(
                    severity = ViolationSeverity.MEDIUM.name,
                    ruleId = "P6_HORIZONTAL_CLIPPING",
                    title = "Text or control bleeds outside viewport horizontally",
                    detail = "${node.primaryLabel} bounds=[${b.left.toInt()}..${b.right.toInt()}] outside [0..${after.viewportWidthPx}] (fontScale=${after.fontScale})",
                    stepIndex = after.stepIndex,
                    screenTag = after.screenTag,
                    nodeKey = node.stableKey,
                    bounds = BoundsDto.from(b),
                )
            }
        }

        // P7: Non-overlapping distinct clickable siblings on the active surface
        // Focus on the topmost layer (modal subtree if a modal/sheet is open, else main layer).
        val hasModal = after.visibleNodes.any { it.isDialogOrModal }
        val activeClickables = after.visibleNodes.filter { node ->
            node.isClickable &&
                node.isEnabled &&
                node.boundsInRoot.width > 4f &&
                node.boundsInRoot.height > 4f &&
                (!hasModal || node.isInModalSubtree) &&
                // Exclude Material3 ModalBottomSheet's full-viewport backdrop scrim
                !node.contentDescriptions.any { it.equals("Close sheet", ignoreCase = true) }
        }
        val parentMap = after.nodes.associate { it.id to it.parentId }
        fun isAncestor(a: Int, b: Int): Boolean {
            var cur = parentMap[b]
            while (cur != null) {
                if (cur == a) return true
                cur = parentMap[cur]
            }
            return false
        }
        for (i in activeClickables.indices) {
            val a = activeClickables[i]
            for (j in i + 1 until activeClickables.size) {
                val b = activeClickables[j]
                if (a.id == b.id || isAncestor(a.id, b.id) || isAncestor(b.id, a.id)) continue
                val overlap = intersectionArea(a.boundsInRoot, b.boundsInRoot)
                if (overlap <= 0f) continue
                val minArea = min(
                    a.boundsInRoot.width * a.boundsInRoot.height,
                    b.boundsInRoot.width * b.boundsInRoot.height,
                )
                if (minArea > 0f && overlap / minArea > 0.35f) {
                    // Ignore legitimate catalog picker overlay bar on debug catalog launches
                    if (a.testTag == "catalog-data-picker" || b.testTag == "catalog-data-picker") continue
                    violations += InvariantViolation(
                        severity = ViolationSeverity.MEDIUM.name,
                        ruleId = "P7_OVERLAPPING_CONTROLS",
                        title = "Two enabled clickable controls overlap significantly",
                        detail = "\"${a.primaryLabel}\" overlaps \"${b.primaryLabel}\" by ${((overlap / minArea) * 100).toInt()}% (fontScale=${after.fontScale})",
                        stepIndex = after.stepIndex,
                        screenTag = after.screenTag,
                        nodeKey = "${a.stableKey} <> ${b.stableKey}",
                        bounds = BoundsDto.from(a.boundsInRoot),
                    )
                }
            }
        }

        // P8: Temporal — no stuck blocking loading state without active vault search
        val isBlockingLoading = after.screenTag == "unknown" &&
            after.visibleNodes.size <= 3 &&
            !after.wallet.isVaultSearching
        if (isBlockingLoading) {
            consecutiveBlockingLoadingSteps++
            if (consecutiveBlockingLoadingSteps >= 4) {
                violations += InvariantViolation(
                    severity = ViolationSeverity.HIGH.name,
                    ruleId = "P8_STUCK_LOADING",
                    title = "UI appears stuck in an unlabelled or loading screen",
                    detail = "Stuck for $consecutiveBlockingLoadingSteps consecutive steps with ${after.visibleNodes.size} visible nodes",
                    stepIndex = after.stepIndex,
                    screenTag = after.screenTag,
                )
            }
        } else {
            consecutiveBlockingLoadingSteps = 0
        }

        // P9: Temporal — Back recoverability (implies)
        if (action is UiAction.PressBack && before != null) {
            val leftModal = before.modalTag != null && after.modalTag == null
            val changedScreen = before.screenTag != after.screenTag
            val wasSubScreen = before.screenTag in setOf(
                UiTestTags.HistoryScreen,
                UiTestTags.VaultScreen,
                UiTestTags.VaultIntro,
                UiTestTags.SettingsScreen,
                UiTestTags.SettingsThemeScreen,
                UiTestTags.ServerScreen,
            )
            // Pressing Back when an editable text field is visible may first dismiss the IME.
            val hadEditable = before.visibleNodes.any { it.isEditable }
            if (wasSubScreen && !changedScreen && before.modalTag == null && !after.wallet.isVaultSearching && !hadEditable) {
                violations += InvariantViolation(
                    severity = ViolationSeverity.MEDIUM.name,
                    ruleId = "P9_BACK_STUCK",
                    title = "System Back did not navigate away from sub-screen",
                    detail = "Pressed back on ${before.screenTag} and remained on ${after.screenTag}",
                    stepIndex = after.stepIndex,
                    screenTag = after.screenTag,
                )
            }
            if (leftModal && after.screenTag == "unknown") {
                violations += InvariantViolation(
                    severity = ViolationSeverity.HIGH.name,
                    ruleId = "P9_BACK_BLANK_AFTER_MODAL",
                    title = "Dismissing modal via Back left an unknown screen",
                    detail = "Before modal=${before.modalTag}, after screen=${after.screenTag}",
                    stepIndex = after.stepIndex,
                    screenTag = after.screenTag,
                )
            }
        }

        // P10: Frame-budget jank telemetry (Real hardware Pixel 7a)
        val frames = after.framesSinceLastStep
        if (frames.frozenFrames700ms > 0) {
            violations += InvariantViolation(
                severity = ViolationSeverity.HIGH.name,
                ruleId = "P10_FROZEN_FRAME",
                title = "Frozen frame (>=700ms) detected on Pixel 7a",
                detail = "action=${action?.summary ?: "init"}, maxFrame=${"%.1f".format(frames.maxFrameMs)}ms " +
                    "(delay=${"%.1f".format(frames.maxUnknownDelayMs)}ms, layout=${"%.1f".format(frames.maxLayoutMeasureMs)}ms, " +
                    "draw=${"%.1f".format(frames.maxDrawMs)}ms, sync=${"%.1f".format(frames.maxSyncMs)}ms, " +
                    "gpu=${"%.1f".format(frames.maxGpuMs)}ms, anim=${"%.1f".format(frames.maxAnimationMs)}ms)",
                stepIndex = after.stepIndex,
                screenTag = after.screenTag,
            )
        } else if (frames.severeFrames32ms >= 3 && frames.maxFrameMs >= 65.0) {
            violations += InvariantViolation(
                severity = ViolationSeverity.INFO.name,
                ruleId = "P10_JANK_SPIKE",
                title = "Severe frame hitch detected on Pixel 7a",
                detail = "action=${action?.summary ?: "init"}, ${frames.severeFrames32ms}/${frames.frameCount} frames >33ms, " +
                    "p95=${"%.1f".format(frames.p95Ms)}ms, max=${"%.1f".format(frames.maxFrameMs)}ms " +
                    "(delay=${"%.1f".format(frames.maxUnknownDelayMs)}ms, layout=${"%.1f".format(frames.maxLayoutMeasureMs)}ms, " +
                    "draw=${"%.1f".format(frames.maxDrawMs)}ms, sync=${"%.1f".format(frames.maxSyncMs)}ms, " +
                    "gpu=${"%.1f".format(frames.maxGpuMs)}ms, anim=${"%.1f".format(frames.maxAnimationMs)}ms)",
                stepIndex = after.stepIndex,
                screenTag = after.screenTag,
            )
        }

        return violations
    }

    fun identifyScreenTag(nodes: List<ExtractedNode>): Pair<String, String?> {
        val visibleTags = nodes.mapNotNull { it.testTag }
        val modalTag = visibleTags.firstOrNull {
            it.startsWith("felt.sheet.") || it == UiTestTags.SendFeeSpeeds
        }
        val screenTag = visibleTags.firstOrNull { it in knownScreenTags }
            ?: visibleTags.firstOrNull { it.startsWith("felt.screen.") || it.startsWith("felt.vault.") }
            ?: "unknown"
        return screenTag to modalTag
    }

    private fun isVisibleInViewport(b: Rect, snapshot: UiStateSnapshot): Boolean =
        b.width > 1f &&
            b.height > 1f &&
            b.bottom > 0f &&
            b.top < snapshot.viewportHeightPx.toFloat() &&
            b.right > 0f &&
            b.left < snapshot.viewportWidthPx.toFloat()

    private fun intersectionArea(a: Rect, b: Rect): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        return max(0f, right - left) * max(0f, bottom - top)
    }
}
