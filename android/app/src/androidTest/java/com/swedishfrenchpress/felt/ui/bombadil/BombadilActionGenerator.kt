package com.swedishfrenchpress.felt.ui.bombadil

import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import kotlin.random.Random

/**
 * Context-aware, coverage-guided Bombadil action generator.
 *
 * Rather than blind coordinate taps, it inspects the live Compose semantics
 * tree, avoids actions that exit felt into external apps or destroy the active
 * regtest wallet mid-run, biases toward under-explored `(screen, control)`
 * transitions, and injects adversarial inputs + lifecycle chaos.
 */
class BombadilActionGenerator(
    private val random: Random,
    private val regtestServerUrl: String = "http://localhost:3000",
    private val validRegtestAddress: String = "bcrt1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqdku202",
    private val allowActivityRecreate: Boolean = true,
) {
    private val actionVisitCounts = mutableMapOf<String, Int>()
    private val screenVisitCounts = mutableMapOf<String, Int>()

    // Controls that open external intents (browser, share sheet, camera permission)
    // or permanently delete the wallet during a non-destructive exploration run.
    private val excludedTextFragments = listOf(
        "View transaction in block explorer",
        "block explorer",
        "Share",
        "Scan QR",
        "Scan",
        "Delete wallet",
        "Delete",
        "Check Espresso",
        "Open source licenses",
        "espresso",
        "Switch network",
    )

    private val excludedTags = setOf(
        UiTestTags.WalletScan,
        UiTestTags.SendScan,
        UiTestTags.SendToScan,
        UiTestTags.VaultExplorer,
        UiTestTags.VaultPublicList,
        UiTestTags.SettingsNetwork, // Stay on regtest during the real-BDK regtest exploration
        "catalog-data-picker",
    )

    private val adversarialAddresses = listOf(
        // Valid regtest address
        validRegtestAddress,
        // Mainnet address on regtest (must show wrong-network error)
        "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f",
        // BIP21 with amount
        "bitcoin:$validRegtestAddress?amount=0.0001",
        // BIP21 with unknown req- parameter (PRODUCT.md: must reject as unsupported)
        "bitcoin:$validRegtestAddress?req-unknown=1",
        // Invalid garbage / Lightning / extreme unbreakable string
        "lnbc100n1p0notbitcoin",
        "not-a-bitcoin-address",
        "   ",
        "x".repeat(220),
    )

    private val adversarialServerUrls = listOf(
        regtestServerUrl,
        "http://127.0.0.1:1",
        "not-a-url",
        "https://mempool.space/api",
    )

    private val adversarialSearchQueries = listOf(
        "",
        "Bitcoin",
        "Receiving",
        "zzznomatch999",
        "50000",
        "[(.*+?)]",
        "🚀⚡₿",
        "a".repeat(120),
    )

    fun nextAction(snapshot: UiStateSnapshot, stepIndex: Int): UiAction {
        screenVisitCounts[snapshot.screenTag] = (screenVisitCounts[snapshot.screenTag] ?: 0) + 1

        val hasModal = snapshot.visibleNodes.any { it.isDialogOrModal }
        val candidates = mutableListOf<Pair<UiAction, Double>>()

        // 1. Editable text inputs get domain-specific adversarial payloads.
        val editables = snapshot.visibleNodes.filter {
            it.isEditable && it.isEnabled && (!hasModal || it.isInModalSubtree)
        }
        for (field in editables) {
            val payload = when (field.testTag) {
                UiTestTags.SendDestination -> adversarialAddresses[random.nextInt(adversarialAddresses.size)]
                UiTestTags.ServerUrl -> adversarialServerUrls[random.nextInt(adversarialServerUrls.size)]
                UiTestTags.HistorySearch -> adversarialSearchQueries[random.nextInt(adversarialSearchQueries.size)]
                else -> "test${random.nextInt(1000)}"
            }
            val action = UiAction.TypeText(
                target = field,
                text = payload,
                replace = true,
                submitIme = field.testTag == UiTestTags.SendDestination,
            )
            val visits = actionVisitCounts["${snapshot.screenTag}|type|${field.stableKey}"] ?: 0
            candidates += action to (6.0 / (1.0 + visits * 0.6))
        }

        // 2. Clickable controls on the active surface.
        val clickables = snapshot.visibleNodes.filter { node ->
            node.isClickable &&
                node.isEnabled &&
                (!hasModal || node.isInModalSubtree) &&
                !isExcluded(node)
        }
        for (node in clickables) {
            val key = "${snapshot.screenTag}|tap|${node.stableKey}"
            val visits = actionVisitCounts[key] ?: 0
            var weight = 5.0 / (1.0 + visits * 1.2)
            // Boost primary navigation controls lightly so we explore across the whole app.
            if (node.testTag?.startsWith("felt.tab.") == true ||
                node.testTag == UiTestTags.WalletSettings ||
                node.testTag == UiTestTags.WalletViewAll ||
                node.testTag == UiTestTags.WalletVaultRow ||
                node.testTag == UiTestTags.SettingsTheme ||
                node.testTag == UiTestTags.SettingsServer ||
                node.testTag == UiTestTags.SendContinue ||
                node.testTag == UiTestTags.SendMax ||
                node.testTag == UiTestTags.SendNetworkFee
            ) {
                weight *= 1.8
            }
            candidates += UiAction.TapNode(node) to weight

            // Occasionally test rapid double-tap race conditions on navigation/submit/buttons!
            if (random.nextFloat() < 0.10f && node.testTag != UiTestTags.SendPaymentSubmit) {
                candidates += UiAction.DoubleTapNode(node) to (weight * 0.25)
            }
        }

        // 3. Scrollable containers (to test LazyColumn scroll & off-screen controls).
        val scrollables = snapshot.visibleNodes.filter {
            it.isScrollable && !it.isHorizontalScrollable && (!hasModal || it.isInModalSubtree)
        }
        for (scrollable in scrollables.take(2)) {
            val forward = random.nextBoolean()
            candidates += UiAction.ScrollVertical(scrollable, forward) to 1.2
        }

        // 4. System Back — only when a modal is open or on a sub-screen / non-welcome onboarding step.
        // Pressing Back on a root tab or the Welcome screen intentionally exits the app to Android launcher.
        val isOnWelcomeStep = snapshot.screenTag == UiTestTags.OnboardingRoot &&
            snapshot.visibleNodes.any { it.testTag == UiTestTags.CreateWallet }
        val isRootTab = snapshot.screenTag in setOf(
            UiTestTags.WalletScreen,
            UiTestTags.ReceiveScreen,
            UiTestTags.SendScreen,
        )
        val backWeight = when {
            hasModal -> 2.8
            !isRootTab && !isOnWelcomeStep -> 2.4
            else -> 0.0
        }
        if (backWeight > 0.0) {
            candidates += UiAction.PressBack() to backWeight
        }

        // 5. Periodic lifecycle chaos: Activity.recreate() mid-flow!
        if (allowActivityRecreate && stepIndex > 3 && stepIndex % 17 == 0) {
            return recordVisit(snapshot.screenTag, UiAction.RecreateActivity())
        }

        // 6. Periodic sync trigger to test live updates arriving during UI navigation.
        if (stepIndex > 0 && stepIndex % 13 == 0) {
            return recordVisit(snapshot.screenTag, UiAction.TriggerSync())
        }

        if (candidates.isEmpty()) {
            return recordVisit(snapshot.screenTag, UiAction.PressBack())
        }

        val totalWeight = candidates.sumOf { it.second }
        var pick = random.nextDouble() * totalWeight
        for ((action, weight) in candidates) {
            pick -= weight
            if (pick <= 0.0) {
                return recordVisit(snapshot.screenTag, action)
            }
        }
        return recordVisit(snapshot.screenTag, candidates.last().first)
    }

    private fun recordVisit(screenTag: String, action: UiAction): UiAction {
        val key = when (action) {
            is UiAction.TapNode -> "$screenTag|tap|${action.target.stableKey}"
            is UiAction.DoubleTapNode -> "$screenTag|dtap|${action.target.stableKey}"
            is UiAction.TypeText -> "$screenTag|type|${action.target.stableKey}"
            else -> "$screenTag|${action.kind}"
        }
        actionVisitCounts[key] = (actionVisitCounts[key] ?: 0) + 1
        return action
    }

    private fun isExcluded(node: ExtractedNode): Boolean {
        if (node.testTag != null && node.testTag in excludedTags) return true
        // Never actually broadcast a real spend during pure random clicking unless desired;
        // dedicated lifecycle test handles real sends & vault spends deterministically.
        if (node.testTag == UiTestTags.SendPaymentSubmit) return true
        if (node.testTag == UiTestTags.VaultMoveOut) return true
        if (node.testTag == UiTestTags.VaultDone) return true
        val combined = (node.texts + node.contentDescriptions).joinToString(" ")
        return excludedTextFragments.any { combined.contains(it, ignoreCase = true) }
    }

    fun coverageSummary(): String =
        screenVisitCounts.entries
            .sortedByDescending { it.value }
            .joinToString(", ") { "${it.key}=${it.value}" }
}
