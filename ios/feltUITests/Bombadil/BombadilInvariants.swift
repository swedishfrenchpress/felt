import Foundation
import XCTest

/// A single invariant violation detected during a Bombadil exploration step.
struct BombadilViolation: Codable, Equatable {
    let property: String   // P1..P9
    let severity: String   // "error" | "warning"
    let summary: String
    let details: String
    let screenSignature: String
}

/// Evaluates continuous Bombadil properties P1-P8 on every captured viewport snapshot.
enum BombadilInvariantChecker {
    private static let containerTypes: Set<String> = [
        "Application", "Window", "Other", "ScrollView", "Table", "CollectionView",
        "Cell", "NavigationBar", "TabBar", "Toolbar", "Keyboard", "Sheet", "Popover", "Alert"
    ]

    /// Regex patterns for P4 sentinel strings (case-sensitive where appropriate).
    private static let p4BadSubstrings = ["NaN", "Infinity", "TODO", "FIXME", "Optional(", "(null)"]

    /// Checks P1-P7 against a single snapshot. P8 (stuck modal/navigation) is checked
    /// across steps by the runner.
    static func check(_ snapshot: BombadilViewportSnapshot) -> [BombadilViolation] {
        var violations: [BombadilViolation] = []

        // P1: App stays alive in foreground
        if snapshot.appState != .runningForeground {
            violations.append(BombadilViolation(
                property: "P1",
                severity: "error",
                summary: "App is not running in foreground (state=\(snapshot.appState.rawValue))",
                details: "App crashed, suspended, or exited unexpectedly.",
                screenSignature: snapshot.screenSignature
            ))
            return violations
        }

        let visible = snapshot.visibleNodes

        // P2: Non-empty rendered viewport
        let meaningfulVisible = visible.filter {
            !$0.inKeyboard && ($0.isInteractive || $0.isText || $0.elementTypeName == "Image") &&
            $0.width > 2 && $0.height > 2
        }
        if meaningfulVisible.isEmpty {
            violations.append(BombadilViolation(
                property: "P2",
                severity: "error",
                summary: "Empty rendered viewport",
                details: "No visible text, images, or interactive controls found inside \(snapshot.viewport).",
                screenSignature: snapshot.screenSignature
            ))
        }

        // P3: No forbidden `·` (U+00B7) or `•` (U+2022) inline copy separators
        for node in visible where !node.inKeyboard {
            guard node.isText || node.isInteractive else { continue }
            guard node.elementTypeName != "SecureTextField" else { continue }
            for text in [node.label, node.value] where !text.isEmpty {
                if containsForbiddenSeparator(text) {
                    violations.append(BombadilViolation(
                        property: "P3",
                        severity: "error",
                        summary: "Forbidden middle-dot or bullet separator in UI copy",
                        details: "\(node.actionKey): \"\(text)\"",
                        screenSignature: snapshot.screenSignature
                    ))
                }
            }
        }

        // P4: No NaN, Infinity, null, TODO, FIXME in visible labels
        for node in visible where !node.inKeyboard {
            guard node.isText || node.isInteractive else { continue }
            for text in [node.label, node.value] where !text.isEmpty {
                if let hit = findCorruptText(text) {
                    violations.append(BombadilViolation(
                        property: "P4",
                        severity: "error",
                        summary: "Corrupt or placeholder text '\(hit)' in visible UI",
                        details: "\(node.actionKey): \"\(text)\"",
                        screenSignature: snapshot.screenSignature
                    ))
                }
            }
        }

        // P5: Money values never truncated (`…` / `...`)
        for node in visible where !node.inKeyboard {
            guard node.isText || node.isInteractive else { continue }
            for text in [node.label, node.value] where !text.isEmpty {
                if isTruncatedMoneyValue(text) {
                    violations.append(BombadilViolation(
                        property: "P5",
                        severity: "error",
                        summary: "Money value appears truncated",
                        details: "\(node.actionKey): \"\(text)\"",
                        screenSignature: snapshot.screenSignature
                    ))
                }
            }
        }

        // P6: No visible interactive controls or text clipping horizontally outside viewport bounds
        let vp = snapshot.viewport
        let hTolerance: CGFloat = 2.5
        for node in visible where !node.inKeyboard && !node.inHorizontalScrollView {
            guard !containerTypes.contains(node.elementTypeName) else { continue }
            guard node.isInteractive || node.isText else { continue }
            // Ignore elements that are purely vertical-scroll offscreen slivers
            let f = node.frame
            guard f.height > 4 && f.width > 4 else { continue }
            guard f.maxY > vp.minY + 4 && f.minY < vp.maxY - 4 else { continue }
            // Ignore hidden off-canvas accessibility placeholders (completely outside viewport horizontally)
            guard f.maxX > vp.minX + 2 && f.minX < vp.maxX - 2 else { continue }
            // Skip Apple system share sheet / activity sheet internals if present
            if snapshot.hasAlert { continue }
            if node.inNavigationBar && node.identifier.isEmpty && node.label.isEmpty { continue }

            let leftOverflow = vp.minX - f.minX
            let rightOverflow = f.maxX - vp.maxX
            if leftOverflow > hTolerance || rightOverflow > hTolerance {
                violations.append(BombadilViolation(
                    property: "P6",
                    severity: "error",
                    summary: "Horizontal clipping outside viewport (\(node.actionKey))",
                    details: "frame=\(formatRect(f)) viewport=\(formatRect(vp)) leftOverflow=\(String(format: "%.1f", leftOverflow)) rightOverflow=\(String(format: "%.1f", rightOverflow)) text=\"\(node.displayText)\"",
                    screenSignature: snapshot.screenSignature
                ))
            }
        }

        // P7: No significant unintended overlap between distinct enabled interactive sibling controls
        let candidates = snapshot.interactiveControls.filter { node in
            !node.inTabBar &&
            !node.inSegmentedControl &&
            !node.inNavigationBar &&
            node.elementTypeName != "SegmentedControl" &&
            node.elementTypeName != "Tab" &&
            node.width > 8 && node.height > 8 &&
            // Must be substantially inside viewport vertically
            node.frame.minY >= vp.minY + 2 && node.frame.maxY <= vp.maxY - 2
        }

        if candidates.count >= 2 && candidates.count <= 80 {
            var ancestorMap: [Int: Set<Int>] = [:]
            for c in candidates {
                ancestorMap[c.id] = snapshot.ancestorIds(of: c.id)
            }

            var reportedPairs: Set<String> = []
            for i in 0..<candidates.count {
                let a = candidates[i]
                for j in (i + 1)..<candidates.count {
                    let b = candidates[j]
                    // Ignore ancestor/descendant relationships
                    if ancestorMap[a.id]?.contains(b.id) == true || ancestorMap[b.id]?.contains(a.id) == true {
                        continue
                    }
                    // Ignore exact SwiftUI duplicate accessibility wrappers with identical frame and label/id
                    if framesNearlyEqual(a.frame, b.frame) && (a.identifier == b.identifier || a.displayText == b.displayText) {
                        continue
                    }
                    // Ignore sheet-over-background overlap if one is in a sheet and the other isn't
                    if a.inSheet != b.inSheet { continue }

                    let intersection = a.frame.intersection(b.frame)
                    guard !intersection.isNull && intersection.width > 6 && intersection.height > 6 else {
                        continue
                    }
                    let interArea = Double(intersection.width * intersection.height)
                    let minArea = min(a.area, b.area)
                    guard minArea > 0 else { continue }
                    let overlapRatio = interArea / minArea
                    if overlapRatio > 0.25 {
                        let pairKey = [a.actionKey, b.actionKey].sorted().joined(separator: "<->")
                        if reportedPairs.insert(pairKey).inserted {
                            violations.append(BombadilViolation(
                                property: "P7",
                                severity: "error",
                                summary: "Interactive controls overlap (\(Int(overlapRatio * 100))%): \(a.actionKey) vs \(b.actionKey)",
                                details: "A=\(a.actionKey) \(formatRect(a.frame)) | B=\(b.actionKey) \(formatRect(b.frame)) | intersection=\(formatRect(intersection))",
                                screenSignature: snapshot.screenSignature
                            ))
                        }
                    }
                }
            }
        }

        return violations
    }

    // MARK: - Helpers

    static func containsForbiddenSeparator(_ text: String) -> Bool {
        // Middle dot U+00B7 is always forbidden in UI copy.
        if text.contains("\u{00B7}") { return true }
        // Bullet U+2022 is forbidden as an inline separator, but allowed as masked seed-word dots ("••••••").
        if text.contains("\u{2022}") {
            // Strip runs of 3+ bullets (masked words / PINs / hidden dots)
            let stripped = text.replacingOccurrences(of: "•••+", with: "", options: .regularExpression)
            if stripped.contains("\u{2022}") { return true }
        }
        return false
    }

    static func findCorruptText(_ text: String) -> String? {
        for bad in p4BadSubstrings where text.contains(bad) {
            return bad
        }
        // Word-boundary check for standalone "null"
        if text.range(of: #"\bnull\b"#, options: .regularExpression) != nil {
            return "null"
        }
        return nil
    }

    static func isTruncatedMoneyValue(_ text: String) -> Bool {
        // Check comma-separated clauses independently so a truncated address/txid
        // next to a valid amount in a combined accessibility label doesn't false-positive.
        let clauses = text.components(separatedBy: CharacterSet(charactersIn: ",\n"))
        for rawClause in clauses {
            let clause = rawClause.trimmingCharacters(in: .whitespaces)
            guard clause.contains("…") || clause.contains("...") else { continue }
            // Skip known opaque truncated address/txid forms ("bc1q…", "tb1q…", "bcrt1q…", hex)
            if clause.range(of: #"(bc1|tb1|bcrt1|0x)[a-zA-Z0-9]{2,}[…\.]{1,3}"#, options: .regularExpression) != nil {
                continue
            }
            // Check if this clause represents a monetary value
            let hasMoneyMarker =
                clause.contains("₿") ||
                clause.contains("$") ||
                clause.contains("€") ||
                clause.contains("£") ||
                clause.contains("¥") ||
                clause.range(of: #"\b(sat|sats|BTC)\b"#, options: .regularExpression) != nil
            if hasMoneyMarker {
                return true
            }
        }
        return false
    }

    private static func framesNearlyEqual(_ a: CGRect, _ b: CGRect) -> Bool {
        abs(a.minX - b.minX) < 2 &&
        abs(a.minY - b.minY) < 2 &&
        abs(a.width - b.width) < 2 &&
        abs(a.height - b.height) < 2
    }

    private static func formatRect(_ r: CGRect) -> String {
        String(format: "(%.1f,%.1f %.1fx%.1f)", r.origin.x, r.origin.y, r.size.width, r.size.height)
    }
}
