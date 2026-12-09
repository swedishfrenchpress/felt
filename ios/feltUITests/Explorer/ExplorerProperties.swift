import XCTest

/// One broken property at one moment.
struct ExplorerViolation: Codable, Equatable {
    let property: String
    let severity: String
    let summary: String
    let details: String
    let signature: String

    /// One overlapping pair is one finding, however many steps it shows on.
    var key: String { "\(property)|\(summary)" }
}

/// What must hold for felt's Liquid SHRINCS vault. The general properties
/// (P1 to P8, P11) come from goldberry's catalogue; SH1 to SH8 are the
/// vault's own rules, from DESIGN.md ("SHRINCS vault picture", §6 Leaf
/// unfold) and felt's copy rules. Pure functions of snapshots, so the walk,
/// the sweep and the regression tests share them.
enum ExplorerProperties {
    /// The words under the picture, in the order one spend moves through them.
    static let stageNames = ["Moving in", "Protected", "Signing", "Found it", "Matched key", "Sending", "Confirmed"]
    /// The stages a spend passes through before it is sent: while these
    /// change, nothing under the picture may move.
    static let stillStages: Set<String> = ["Protected", "Signing", "Found it", "Matched key"]
    static let signedStages: Set<String> = ["Found it", "Matched key", "Sending", "Confirmed"]

    /// Controls the vault means to be tapped. Each must reach VoiceOver as one.
    static let tappable = [
        "shrincs-sign", "shrincs-cancel", "shrincs-next", "shrincs-toggle-path", "shrincs-move-in",
        "shrincs-receive", "shrincs-direct-deposit", "shrincs-copy-direct-address",
    ]

    /// The bar holds one button that cross-fades into the next: two stand
    /// together only for the 0.2 s of that fade.
    static let barButtons: Set<String> = ["shrincs-move-in", "shrincs-sign", "shrincs-cancel", "shrincs-next", "shrincs-direct-deposit"]

    private static let placeholder = try! NSRegularExpression(
        pattern: #"\bNaN\b|\bInfinity\b|Optional\(|\(null\)|\bnull\b|\bTODO\b|\bFIXME\b|%@|%lld|%d|\{\d+\}"#
    )
    private static let forbiddenGlyphs = ["·", "→", "←", "↗", "↘", "↖", "↙", "↔", "⇄", "⟶"]
    private static let bracketLabel = try! NSRegularExpression(pattern: #"\[\s*[A-Z][A-Z0-9 ]+\s*\]"#)
    private static let leafNumber = try! NSRegularExpression(pattern: #"\b[Ll]eaf (\d+)\b"#)

    // MARK: - Every snapshot

    static func always(_ s: ExplorerSnapshot) -> [ExplorerViolation] {
        let sig = s.signature
        // P1: the app is alive and in front.
        guard s.isForeground else {
            return [ExplorerViolation(property: "P1", severity: "critical", summary: "App not in the foreground", details: "", signature: sig)]
        }
        guard !s.nodes.isEmpty else { return [] }
        var out: [ExplorerViolation] = []
        let visible = s.visible

        // P2: the screen is not blank.
        if !visible.contains(where: { ($0.isText || $0.isControl || $0.type == .image) && $0.frame.width > 2 && $0.frame.height > 2 }) {
            out.append(.init(property: "P2", severity: "critical", summary: "Blank screen", details: "nodes=\(s.nodes.count)", signature: sig))
        }

        for node in visible {
            let words = node.words
            let range = NSRange(words.startIndex..., in: words)
            // P3: no placeholder or corrupt text.
            if let match = placeholder.firstMatch(in: words, range: range), let r = Range(match.range, in: words) {
                out.append(.init(property: "P3", severity: "critical", summary: "Placeholder text (\(node.summary))",
                                 details: "'\(words[r])' in '\(words.prefix(90))'", signature: sig))
            }
            // SH5: felt's copy rules. No middle dots, arrows or bracketed labels.
            if let glyph = forbiddenGlyphs.first(where: { words.contains($0) }) {
                out.append(.init(property: "SH5", severity: "medium", summary: "Forbidden glyph \(glyph) (\(node.summary))",
                                 details: "'\(words.prefix(120))'", signature: sig))
            }
            if bracketLabel.firstMatch(in: words, range: range) != nil {
                out.append(.init(property: "SH5", severity: "medium", summary: "Bracketed label (\(node.summary))",
                                 details: "'\(words.prefix(90))'", signature: sig))
            }
            // P4: an amount or a time never ends in an ellipsis.
            // A number with its unit, not a word that happens to start with one ("sats…").
            if words.range(of: #"\d (sat|ms)\b"#, options: .regularExpression) != nil,
               words.hasSuffix("…") || words.hasSuffix("...") {
                out.append(.init(property: "P4", severity: "high", summary: "Amount cut short (\(node.summary))",
                                 details: "'\(words.prefix(90))'", signature: sig))
            }
            // P5: nothing runs off the side. Leaves only; containers may be wider.
            if node.isText || node.isControl || node.type == .image, !node.inNavigationBar,
               node.frame.maxX > s.viewport.minX, node.frame.minX < s.viewport.maxX {
                let over = max(node.frame.maxX - s.viewport.maxX, s.viewport.minX - node.frame.minX)
                if over > 2.5 {
                    out.append(.init(property: "P5", severity: "medium", summary: "Clipped off the side (\(node.summary))",
                                     details: "frame=\(node.frame.short) viewport=\(s.viewport.short) over=\(Int(over))pt", signature: sig))
                }
            }
            // P7: a control says what it is.
            if node.isControl, node.label.trimmingCharacters(in: .whitespaces).isEmpty, !node.inNavigationBar {
                out.append(.init(property: "P7", severity: "medium", summary: "Control with no label (\(node.summary))",
                                 details: "frame=\(node.frame.short)", signature: sig))
            }
        }

        // P7: what the vault means to be tapped is announced as a button.
        for id in tappable {
            if let node = s.node(id), !node.isControl {
                out.append(.init(property: "P7", severity: "medium", summary: "Tappable \(id) is not a control",
                                 details: "type=\(node.type.explorerName)", signature: sig))
            }
        }

        // P6: distinct controls do not overlap.
        let controls = Array(visible.filter { $0.isControl && $0.isEnabled && !$0.inNavigationBar }.prefix(80))
        for i in controls.indices {
            for j in controls.indices where j > i {
                let a = controls[i], b = controls[j]
                if s.isAncestor(a, of: b) || s.isAncestor(b, of: a) { continue }
                if barButtons.contains(a.identifier) && barButtons.contains(b.identifier) && a.identifier != b.identifier,
                   a.identifier != "shrincs-direct-deposit" && b.identifier != "shrincs-direct-deposit" { continue }
                if a.frame.equalTo(b.frame) && a.label == b.label { continue }
                // The page scrolls under the bar at the bottom: a row passing
                // behind the bar's button is not two controls on top of each other.
                // The same for the app's floating tab bar.
                if a.inTabBar != b.inTabBar { continue }
                if let scroll = s.node("shrincs-vault-screen"),
                   (barButtons.contains(a.identifier) && s.isAncestor(scroll, of: b))
                    || (barButtons.contains(b.identifier) && s.isAncestor(scroll, of: a)) { continue }
                let overlap = a.frame.intersection(b.frame)
                guard !overlap.isNull else { continue }
                let smaller = min(a.frame.width * a.frame.height, b.frame.width * b.frame.height)
                if overlap.width >= 6, overlap.height >= 6, overlap.width * overlap.height > smaller / 4 {
                    out.append(.init(property: "P6", severity: "high", summary: "Controls overlap (\(a.summary) / \(b.summary))",
                                     details: "a=\(a.frame.short) b=\(b.frame.short)", signature: sig))
                }
            }
        }

        guard s.has("shrincs-vault-screen") else { return out }

        // SH1: one leaf at a time. Every "leaf N" on screen names the same leaf,
        // except that a finished spend says which leaf signs the next one: that
        // one, and only as the leaf after.
        var leaves: [(Int, String)] = []
        var nexts: [Int] = []
        let nextLeaf = try! NSRegularExpression(pattern: #"\bLeaf (\d+) signs the next spend"#)
        for node in visible {
            let full = node.words
            for match in nextLeaf.matches(in: full, range: NSRange(full.startIndex..., in: full)) {
                if let r = Range(match.range(at: 1), in: full), let n = Int(full[r]) { nexts.append(n) }
            }
            let words = nextLeaf.stringByReplacingMatches(in: full, range: NSRange(full.startIndex..., in: full), withTemplate: "")
            for match in leafNumber.matches(in: words, range: NSRange(words.startIndex..., in: words)) {
                if let r = Range(match.range(at: 1), in: words), let n = Int(words[r]) { leaves.append((n, node.summary)) }
            }
        }
        let named = Set(leaves.map(\.0))
        let wrongNext = Set(nexts).filter { named.count != 1 || $0 != named.first! + 1 }
        if named.count > 1 || !wrongNext.isEmpty {
            out.append(.init(property: "SH1", severity: "high", summary: "Two leaves named at once",
                             details: (leaves.map { "\($0.0)@\($0.1)" } + nexts.map { "next \($0)" }).joined(separator: " "), signature: sig))
        }

        let stage = s.stage
        // SH2: once a spend is signed it has been sent, so nothing offers to cancel it.
        if let stage, signedStages.contains(stage), s.has("shrincs-cancel") {
            out.append(.init(property: "SH2", severity: "high", summary: "Cancel offered after signing", details: "stage=\(stage)", signature: sig))
        }
        // SH6: the title names the place and holds still.
        if let title = s.navigationTitle, title != "Quantum vault" {
            out.append(.init(property: "SH6", severity: "medium", summary: "Title is not Quantum vault", details: "title=\(title)", signature: sig))
        }
        // SH7: while a spend is signed, the line under the amount stays the cost to move back.
        if let stage, ["Signing", "Found it", "Matched key"].contains(stage),
           // Anywhere on the page: scrolled down, the line is out of view, not gone.
           !s.nodes.contains(where: { $0.label.hasSuffix("to move back") }) {
            out.append(.init(property: "SH7", severity: "medium", summary: "Line under the amount changed while signing",
                             details: "stage=\(stage)", signature: sig))
        }
        return out
    }

    // MARK: - Across one step

    /// `action` names what happened between the two snapshots. A fresh
    /// launch, or the catalogue's data picker swapping the made-up vault for
    /// another, starts over, so the stage may go anywhere then.
    static func across(_ before: ExplorerSnapshot, _ after: ExplorerSnapshot, action: String) -> [ExplorerViolation] {
        var out: [ExplorerViolation] = []
        let freshStart = action.hasPrefix("relaunch") || action.contains("data:")
        guard let from = before.stage, let to = after.stage, from != to else { return out }

        // SH3: the words move only forward through a spend.
        if !freshStart, let a = stageNames.firstIndex(of: from), let b = stageNames.firstIndex(of: to), b < a {
            let allowed = (from == "Signing" && to == "Protected") // stopped before it was signed
                || (from == "Confirmed" && to == "Protected") // Done
            if !allowed {
                out.append(.init(property: "SH3", severity: "high", summary: "Stage went back \(from) to \(to)",
                                 details: "after \(action)", signature: after.signature))
            }
        }

        // SH9: Done leaves the vault ready on the next leaf, never the one that
        // has just signed and been confirmed.
        if from == "Confirmed", to == "Protected", action.contains("shrincs-next"),
           let spent = before.pictureLeaf, let next = after.pictureLeaf, next != spent + 1 {
            out.append(.init(property: "SH9", severity: "high", summary: "Done left the comb on leaf \(next) after leaf \(spent)",
                             details: "after \(action)", signature: after.signature))
        }

        // SH4 and SH8: while a spend is got ready and signed, the words keep
        // one height and nothing under the picture moves.
        if !freshStart, stillStages.contains(from), stillStages.contains(to),
           let pictureBefore = before.picture, let pictureAfter = after.picture,
           abs(pictureBefore.frame.minY - pictureAfter.frame.minY) < 0.5 {
            if let wordsBefore = before.node("shrincs-stage"), let wordsAfter = after.node("shrincs-stage"),
               abs(wordsBefore.frame.height - wordsAfter.frame.height) > 1 {
                out.append(.init(property: "SH8", severity: "medium", summary: "Words under the picture changed height \(from) to \(to)",
                                 details: "\(Int(wordsBefore.frame.height))pt to \(Int(wordsAfter.frame.height))pt", signature: after.signature))
            }
            if let rowBefore = before.node("shrincs-toggle-path"), let rowAfter = after.node("shrincs-toggle-path"),
               abs(rowBefore.frame.minY - rowAfter.frame.minY) > 1 {
                out.append(.init(property: "SH4", severity: "medium", summary: "Row under the picture moved \(from) to \(to)",
                                 details: "moved \(Int(rowAfter.frame.minY - rowBefore.frame.minY))pt", signature: after.signature))
            }
        }
        return out
    }
}

extension CGRect {
    var short: String { "(\(Int(minX)),\(Int(minY)) \(Int(width))x\(Int(height)))" }
}
