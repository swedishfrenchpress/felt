import Foundation
import XCTest

enum BombadilActionKind: String, Codable {
    case tap
    case doubleTapRace
    case typeText
    case clearAndType
    case swipeUp
    case swipeDown
    case dismissSheet
    case navigateBack
    case switchTab
    case backgroundForeground
    case dismissSystemAlert
}

struct BombadilAction: Codable {
    let kind: BombadilActionKind
    let targetKey: String
    let targetLabel: String
    let pointX: Double?
    let pointY: Double?
    let textInput: String?
    let reason: String
}

/// Context-aware, coverage-guided action generator for felt iOS.
final class BombadilPlanner {
    enum Profile {
        case fundedWallet(network: String)
        case sampleActivity
        case onboardingChaos
    }

    private let profile: Profile
    private var prng: BombadilPRNG
    private var visitedScreenActions: [String: Int] = [:]
    private var visitedScreens: [String: Int] = [:]
    private var stepsOnSameScreen = 0
    private var lastScreenSignature = ""
    private var stepsSinceBgCycle = 0

    /// Destructive identifiers/labels we avoid confirming during normal exploration
    /// so we don't wipe the wallet mid-run.
    private let forbiddenDestructiveLabels: Set<String> = [
        "Delete", "Replace", "Open in Safari", "View transaction in block explorer",
        "View Espresso's public list", "See Espresso's public list"
    ]
    private let forbiddenDestructiveIds: Set<String> = [
        "transaction-detail-explorer", "vault-explorer", "vault-public-list"
    ]

    init(seed: UInt64, profile: Profile) {
        self.prng = BombadilPRNG(seed: seed)
        self.profile = profile
    }

    func recordScreen(_ signature: String) {
        visitedScreens[signature, default: 0] += 1
        if signature == lastScreenSignature {
            stepsOnSameScreen += 1
        } else {
            lastScreenSignature = signature
            stepsOnSameScreen = 0
        }
        stepsSinceBgCycle += 1
    }

    var uniqueScreenCount: Int { visitedScreens.count }

    func nextAction(for snapshot: BombadilViewportSnapshot, step: Int) -> BombadilAction {
        // 1. If a system alert is up, dismiss it cleanly
        if snapshot.hasAlert {
            if let cancel = snapshot.interactiveControls.first(where: {
                let l = $0.displayText.lowercased()
                return l == "cancel" || l == "ok" || l == "not now" || l == "don't allow" || l == "dismiss"
            }) {
                return tapAction(cancel, reason: "dismiss-alert")
            }
        }

        // 2. Periodically exercise background/foreground lifecycle
        if stepsSinceBgCycle >= 18 && !snapshot.hasKeyboard && prng.chance(0.35) {
            stepsSinceBgCycle = 0
            return BombadilAction(
                kind: .backgroundForeground,
                targetKey: "lifecycle:bg-fg",
                targetLabel: "Background/Foreground",
                pointX: nil, pointY: nil, textInput: nil,
                reason: "lifecycle-stress"
            )
        }

        // 3. If stuck on the same screen for several steps, prefer navigation escape/back/dismiss/tab switch
        if stepsOnSameScreen >= 4 {
            if let escape = escapeAction(for: snapshot) {
                recordAction(screen: snapshot.screenSignature, key: escape.targetKey)
                return escape
            }
        }

        // 4. Context-specific smart actions for text fields (Send to, Server, History search, Restore)
        let textFields = snapshot.interactiveControls.filter {
            $0.elementTypeName == "TextField" || $0.elementTypeName == "SearchField"
        }
        if let field = textFields.first, prng.chance(0.55) {
            let input = chooseTextInput(for: field, step: step)
            let key = "type:\(field.actionKey):\(input.prefix(16))"
            if visitedScreenActions["\(snapshot.screenSignature)|\(key)", default: 0] == 0 {
                recordAction(screen: snapshot.screenSignature, key: key)
                return BombadilAction(
                    kind: .clearAndType,
                    targetKey: field.identifier.isEmpty ? field.actionKey : field.identifier,
                    targetLabel: field.displayText,
                    pointX: Double(field.center.x),
                    pointY: Double(field.center.y),
                    textInput: input,
                    reason: "context-text-input"
                )
            }
        }

        // 5. Gather safe interactive controls and rank by novelty (coverage-guided)
        var candidates: [(BombadilAction, Double)] = []
        let controls = snapshot.interactiveControls.filter { node in
            if forbiddenDestructiveIds.contains(node.identifier) { return false }
            if forbiddenDestructiveLabels.contains(node.displayText) { return false }
            // Don't tap the share sheet button endlessly (UIActivityViewController is an external system sheet)
            if node.identifier == "receive-share" && visitedScreenActions["\(snapshot.screenSignature)|\(node.actionKey)", default: 0] >= 1 {
                return false
            }
            // Don't commit real sends accidentally during random walk unless explicitly testing send
            if node.identifier == "send-commit" { return false }
            // Avoid Safari links
            if node.elementTypeName == "Link" { return false }
            // Avoid tiny degenerate rects
            guard node.width >= 10 && node.height >= 10 else { return false }
            return true
        }

        for node in controls {
            let count = visitedScreenActions["\(snapshot.screenSignature)|\(node.actionKey)", default: 0]
            // Higher score for never-tried controls
            var weight = count == 0 ? 10.0 : max(0.4, 3.0 / Double(count + 1))

            // Prioritize felt-identified navigation & flow triggers
            if !node.identifier.isEmpty { weight *= 1.6 }
            if node.inTabBar { weight *= 1.1 }
            if node.identifier == "wallet-settings-button" ||
                node.identifier == "wallet-view-all" ||
                node.identifier == "wallet-vault-row" ||
                node.identifier == "send-continue" ||
                node.identifier == "send-enter-address" ||
                node.identifier == "send-max" ||
                node.identifier == "send-review-fee" ||
                node.identifier == "settings-theme" ||
                node.identifier == "settings-currency" ||
                node.identifier == "settings-server" ||
                node.identifier == "settings-backup" ||
                node.identifier == "settings-app-lock" ||
                node.identifier == "vault-level-72" ||
                node.identifier == "vault-level-80" ||
                node.identifier == "receive-copy" ||
                node.identifier == "receive-new-address" {
                weight *= (count == 0 ? 2.2 : 0.9)
            }
            // During Send keypad entry, tap digits quickly so Continue becomes enabled
            if ["1", "2", "5", "0"].contains(node.displayText) && snapshot.selectedTab == "Send" {
                weight *= 1.4
            }

            // Occasionally inject rapid double-tap race on safe non-destructive buttons
            let isRaceCandidate = node.elementTypeName == "Button" && !node.inTabBar &&
                node.identifier != "settings-delete-wallet" &&
                node.identifier != "receive-share" &&
                prng.chance(0.08)

            let action = isRaceCandidate
                ? BombadilAction(
                    kind: .doubleTapRace,
                    targetKey: node.actionKey,
                    targetLabel: node.displayText,
                    pointX: Double(node.center.x),
                    pointY: Double(node.center.y),
                    textInput: nil,
                    reason: "rapid-double-tap-race"
                )
                : tapAction(node, reason: count == 0 ? "novel-control" : "revisit-control")

            candidates.append((action, weight))
        }

        // 6. Add scroll / sheet dismiss / navigation back actions with balanced weights
        if snapshot.nodes.contains(where: { $0.elementTypeName == "ScrollView" || $0.elementTypeName == "Table" || $0.elementTypeName == "CollectionView" }) {
            let upKey = "gesture:swipeUp"
            let downKey = "gesture:swipeDown"
            let upCount = visitedScreenActions["\(snapshot.screenSignature)|\(upKey)", default: 0]
            let downCount = visitedScreenActions["\(snapshot.screenSignature)|\(downKey)", default: 0]
            candidates.append((
                BombadilAction(kind: .swipeUp, targetKey: upKey, targetLabel: "Scroll down", pointX: nil, pointY: nil, textInput: nil, reason: "scroll-explore"),
                upCount == 0 ? 4.5 : 1.0
            ))
            if upCount > 0 {
                candidates.append((
                    BombadilAction(kind: .swipeDown, targetKey: downKey, targetLabel: "Scroll up", pointX: nil, pointY: nil, textInput: nil, reason: "scroll-explore"),
                    downCount == 0 ? 3.5 : 0.8
                ))
            }
        }

        if let escape = escapeAction(for: snapshot) {
            let escCount = visitedScreenActions["\(snapshot.screenSignature)|\(escape.targetKey)", default: 0]
            candidates.append((escape, escCount == 0 ? 3.0 : 1.5))
        }

        guard !candidates.isEmpty else {
            return BombadilAction(
                kind: .dismissSheet,
                targetKey: "fallback:dismiss",
                targetLabel: "Dismiss",
                pointX: nil, pointY: nil, textInput: nil,
                reason: "no-candidates-fallback"
            )
        }

        let chosen = weightedPick(candidates)
        recordAction(screen: snapshot.screenSignature, key: chosen.targetKey)
        return chosen
    }

    func escapeAction(for snapshot: BombadilViewportSnapshot) -> BombadilAction? {
        if snapshot.hasSheetOrModal {
            // Look for explicit Cancel/Close/Done button first, else swipe down
            if let cancel = snapshot.interactiveControls.first(where: {
                let l = $0.displayText.lowercased()
                return l == "cancel" || l == "close" || l == "done"
            }) {
                return tapAction(cancel, reason: "escape-modal-button")
            }
            return BombadilAction(
                kind: .dismissSheet,
                targetKey: "escape:swipeDownSheet",
                targetLabel: "Swipe down sheet",
                pointX: Double(snapshot.viewport.midX),
                pointY: Double(snapshot.viewport.minY + 120),
                textInput: nil,
                reason: "escape-modal-swipe"
            )
        }
        // Navigation back button in nav bar
        if let back = snapshot.interactiveControls.first(where: {
            $0.inNavigationBar && ($0.displayText.lowercased().contains("back") || $0.frame.minX < 70)
        }) {
            return tapAction(back, reason: "escape-nav-back")
        }
        // Switch to another tab
        let tabs = snapshot.interactiveControls.filter { $0.inTabBar && !$0.isSelected }
        if let otherTab = prng.pick(tabs) {
            return tapAction(otherTab, reason: "escape-switch-tab")
        }
        return nil
    }

    private func tapAction(_ node: BombadilNode, reason: String) -> BombadilAction {
        BombadilAction(
            kind: .tap,
            targetKey: node.actionKey,
            targetLabel: node.displayText,
            pointX: Double(node.center.x),
            pointY: Double(node.center.y),
            textInput: nil,
            reason: reason
        )
    }

    private func chooseTextInput(for field: BombadilNode, step: Int) -> String {
        if field.identifier == "send-to-field" {
            let pool: [String]
            switch profile {
            case .fundedWallet(let network) where network == "regtest":
                pool = [
                    "lnbc1notanaddress\n",
                    "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq\n",
                    "bitcoin:bcrt1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.0001\n",
                    "   \n",
                    "bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080"
                ]
            default:
                pool = [
                    "lnbc1notanaddress\n",
                    "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl",
                    "bitcoin:bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq?amount=0.00021",
                    "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"
                ]
            }
            return pool[step % pool.count]
        }
        if field.identifier == "server-url-field" {
            let pool = ["http://127.0.0.1:1", "not-a-url", "https://example.invalid"]
            return pool[step % pool.count]
        }
        if field.elementTypeName == "SearchField" {
            let pool = ["Bitcoin", "50000", "bc1q", "zzzz_no_match_999", "   "]
            return pool[step % pool.count]
        }
        // Onboarding / Restore seed entry or generic field
        let pool = ["abandon", "zoo", "notabip39word", ""]
        return pool[step % pool.count]
    }

    private func recordAction(screen: String, key: String) {
        visitedScreenActions["\(screen)|\(key)", default: 0] += 1
    }

    private func weightedPick(_ candidates: [(BombadilAction, Double)]) -> BombadilAction {
        let total = candidates.reduce(0.0) { $0 + $1.1 }
        var roll = prng.nextDouble() * total
        for (action, weight) in candidates {
            roll -= weight
            if roll <= 0 { return action }
        }
        return candidates.last!.0
    }
}
