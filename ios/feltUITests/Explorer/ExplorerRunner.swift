import XCTest

/// How the explorer is set up for one run, read from the test runner's
/// environment (pass each to xcodebuild with a `TEST_RUNNER_` prefix).
struct ExplorerConfig {
    var seeds: [UInt64]
    var steps: Int
    var pages: [String]
    var data: String
    /// A content size category, such as `UICTContentSizeCategoryAccessibilityXXXL`.
    var textSize: String?
    var theme: String?
    var animations: Bool
    var output: URL
    var label: String

    static func fromEnvironment() -> ExplorerConfig {
        let env = ProcessInfo.processInfo.environment
        func value(_ key: String) -> String? { env[key].flatMap { $0.isEmpty ? nil : $0 } }
        let seeds = (value("FELT_EXPLORER_SEEDS") ?? "101,202,303")
            .split(separator: ",").compactMap { UInt64($0.trimmingCharacters(in: .whitespaces)) }
        let output = value("FELT_EXPLORER_OUT").map { URL(fileURLWithPath: $0) }
            ?? URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("goldberry")
        return ExplorerConfig(
            seeds: seeds.isEmpty ? [101] : seeds,
            steps: value("FELT_EXPLORER_STEPS").flatMap(Int.init) ?? 60,
            pages: (value("FELT_EXPLORER_PAGES") ?? "vault-shrincs,vault-shrincs-signing,vault-shrincs-stateless")
                .split(separator: ",").map(String.init),
            data: value("FELT_EXPLORER_DATA") ?? "demo",
            textSize: value("FELT_EXPLORER_TEXT"),
            theme: value("FELT_EXPLORER_THEME"),
            animations: value("FELT_EXPLORER_ANIMATIONS") == "1",
            output: output,
            label: value("FELT_EXPLORER_LABEL") ?? "default"
        )
    }
}

/// Appends one JSON line per step and flushes it, so a crash still leaves
/// the trace up to the step that caused it.
final class ExplorerTrace {
    let directory: URL
    private let handle: FileHandle?

    init(directory: URL) {
        self.directory = directory
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let file = directory.appendingPathComponent("trace.jsonl")
        FileManager.default.createFile(atPath: file.path, contents: nil)
        handle = try? FileHandle(forWritingTo: file)
    }

    deinit { try? handle?.close() }

    func write(_ record: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: record, options: [.sortedKeys]) else { return }
        handle?.write(data)
        handle?.write(Data("\n".utf8))
        try? handle?.synchronize()
    }
}

/// The loop: snapshot, check, pick, record, act, settle.
final class ExplorerRunner {
    let app: XCUIApplication
    let config: ExplorerConfig
    let trace: ExplorerTrace
    let runId: String
    /// Every finding key seen in this run, and every screen.
    private(set) var seen = Set<String>()
    private(set) var findings: [ExplorerViolation] = []
    private var tried: [String: Int] = [:]
    private var screenshotCount = 0

    init(app: XCUIApplication, config: ExplorerConfig, runId: String) {
        self.app = app
        self.config = config
        self.runId = runId
        trace = ExplorerTrace(directory: config.output.appendingPathComponent(runId))
    }

    // MARK: - Launching

    /// A fresh launch straight into a catalogue page with made-up data.
    func launchCatalogue(page: String, data: String) {
        app.terminate()
        app.launchEnvironment = [
            "CI_INTEGRATION_TEST": "1",
            "SHOW_COMPONENT_CATALOG": page,
            "CATALOG_DATA": data,
        ]
        applyLookAndText()
        app.launch()
        waitFor(timeout: 15) { ExplorerSnapshot.capture(self.app).has("shrincs-vault-screen") }
    }

    func applyLookAndText() {
        if !config.animations { app.launchEnvironment["UITEST_DISABLE_ANIMATIONS"] = "1" }
        if let theme = config.theme { app.launchEnvironment["UITEST_THEME"] = theme }
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        if let textSize = config.textSize {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", textSize]
        }
    }

    @discardableResult
    func waitFor(timeout: TimeInterval, _ condition: () -> Bool) -> Bool {
        let end = Date().addingTimeInterval(timeout)
        while Date() < end {
            if condition() { return true }
            Thread.sleep(forTimeInterval: 0.25)
        }
        return false
    }

    // MARK: - Recording

    func record(step: Int, seed: UInt64, action: String, snapshot: ExplorerSnapshot, violations: [ExplorerViolation]) {
        let fresh = violations.filter { seen.insert($0.key).inserted }
        findings += fresh
        let firstVisit = seen.insert("screen|\(snapshot.signature)").inserted
        var shot: String?
        if !fresh.isEmpty || firstVisit {
            shot = screenshot(name: String(format: "step-%04d", step))
        }
        var record: [String: Any] = [
            "run": runId, "seed": seed, "step": step, "signature": snapshot.signature,
            "t": snapshot.takenAt.timeIntervalSince1970,
            "action": action, "stage": snapshot.stage ?? "",
            "violations": violations.map { ["property": $0.property, "severity": $0.severity, "summary": $0.summary, "details": $0.details] },
            "fresh": fresh.count,
        ]
        if let shot { record["screenshot"] = shot }
        trace.write(record)
        for v in fresh {
            print("GOLDBERRY \(v.property) \(v.severity) \(v.summary) :: \(v.details) @ \(v.signature) [step \(step) seed \(seed)]")
        }
    }

    func screenshot(name: String) -> String? {
        // Screenshots only for violations and first visits, and a few hundred at most.
        guard screenshotCount < 400 else { return nil }
        screenshotCount += 1
        let file = trace.directory.appendingPathComponent("\(name).png")
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: file)
        return file.lastPathComponent
    }

    func finish() {
        let real = findings.filter { !$0.key.hasPrefix("screen|") }
        let summary: [String: Any] = [
            "run": runId,
            "findings": real.map { ["property": $0.property, "severity": $0.severity, "summary": $0.summary, "details": $0.details, "signature": $0.signature] },
            "screens": seen.filter { $0.hasPrefix("screen|") }.count,
        ]
        if let data = try? JSONSerialization.data(withJSONObject: summary, options: [.prettyPrinted, .sortedKeys]) {
            try? data.write(to: trace.directory.appendingPathComponent("summary.json"))
        }
        print("GOLDBERRY done \(runId) findings=\(real.count) screens=\(summary["screens"] ?? 0) out=\(trace.directory.path)")
    }

    // MARK: - Acting

    private func tap(at point: CGPoint) {
        app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: point.x, dy: point.y)).tap()
    }

    private func name(_ node: ExplorerNode) -> String {
        if node.inDataPicker { return "data:\(node.label)" }
        return node.identifier.isEmpty ? String(node.label.prefix(28)) : node.identifier
    }

    /// Never pressed by the walk: anything that leaves the app (a link to a
    /// browser), and, when `allowsSpending` is false, anything that moves
    /// money. Those are walked on purpose in scripted tests instead.
    private func denied(_ node: ExplorerNode, allowsSpending: Bool) -> Bool {
        let words = node.words.lowercased()
        if node.type == .link || words.contains("explorer") || words.contains("blockstream.info") || words.contains("json") { return true }
        // The navigation bar's Back, the tab bar and the other vault leave this one.
        if node.inNavigationBar || node.inTabBar || node.label == "Bitcoin PQSB" { return true }
        if !allowsSpending, ["shrincs-sign", "shrincs-move-in", "shrincs-direct-deposit", "shrincs-next"].contains(node.identifier) {
            return true
        }
        return false
    }

    /// Picks the next action: untried controls first, an escape when stuck,
    /// and the awkward things people do.
    func plan(_ s: ExplorerSnapshot, random: inout ExplorerPRNG, stuckFor: Int, allowsSpending: Bool,
              allowsDataPicker: Bool) -> (String, () -> Void) {
        let roll = random.nextDouble()
        let viewport = s.viewport
        let middle = CGPoint(x: viewport.midX, y: viewport.midY)
        func drag(from: CGFloat, to: CGFloat) {
            let start = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: middle.x, dy: viewport.height * from))
            let end = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: middle.x, dy: viewport.height * to))
            start.press(forDuration: 0.05, thenDragTo: end)
        }
        if s.hasSheet, stuckFor > 2 || roll < 0.15 {
            return ("dismiss sheet", { drag(from: 0.35, to: 0.95) })
        }
        switch roll {
        case ..<0.16:
            let ms = random.int(in: 200...2_600)
            return ("wait \(ms)", { Thread.sleep(forTimeInterval: Double(ms) / 1_000) })
        case ..<0.22:
            return ("scroll down", { drag(from: 0.72, to: 0.3) })
        case ..<0.26:
            return ("scroll up", { drag(from: 0.3, to: 0.72) })
        case ..<0.29:
            return ("pull to refresh", { drag(from: 0.25, to: 0.7) })
        case ..<0.32:
            return ("background", {
                XCUIDevice.shared.press(.home)
                Thread.sleep(forTimeInterval: 1)
                self.app.activate()
            })
        default:
            break
        }
        let controls = s.nodes.filter { node in
            node.isControl && node.isEnabled && !node.inKeyboard && !denied(node, allowsSpending: allowsSpending)
                && (allowsDataPicker || !node.inDataPicker)
                && node.frame.width > 1 && node.frame.height > 1
                && viewport.contains(CGPoint(x: node.frame.midX, y: node.frame.midY))
        }
        if controls.isEmpty || (stuckFor > 6 && random.chance(0.5)) {
            return ("wait 1500", { Thread.sleep(forTimeInterval: 1.5) })
        }
        let weights = controls.map { node -> Double in
            let key = "\(s.stage ?? "-")|\(name(node))"
            let count = tried[key] ?? 0
            let base = count == 0 ? 8.0 : 1.0 / Double(1 + count)
            // The data picker starts the page over; useful, but not every step.
            return node.inDataPicker ? base * 0.05 : base
        }
        guard let node = random.pick(controls, weights: weights) else { return ("wait 500", { Thread.sleep(forTimeInterval: 0.5) }) }
        let label = name(node)
        tried["\(s.stage ?? "-")|\(label)", default: 0] += 1
        let point = CGPoint(x: node.frame.midX, y: node.frame.midY)
        if random.chance(0.12) {
            return ("double-tap \(label)", {
                self.tap(at: point)
                self.tap(at: point)
            })
        }
        return ("tap \(label)", { self.tap(at: point) })
    }

    // MARK: - The walk

    /// One seeded walk. `reopen` brings the vault back when a step has left it.
    func walk(seed: UInt64, steps: Int, allowsSpending: (ExplorerSnapshot) -> Bool, allowsDataPicker: Bool,
              exemptStuck: Bool, reopen: () -> Void) {
        var random = ExplorerPRNG(seed: seed)
        var before = ExplorerSnapshot.capture(app)
        record(step: 0, seed: seed, action: "start", snapshot: before, violations: ExplorerProperties.always(before))
        var stuckFor = 0
        var loadingFor = 0
        for step in 1...max(steps, 1) {
            var (action, act) = plan(before, random: &random, stuckFor: stuckFor,
                                     allowsSpending: allowsSpending(before), allowsDataPicker: allowsDataPicker)
            act()
            Thread.sleep(forTimeInterval: 0.35)
            var after = ExplorerSnapshot.capture(app)
            var extra: [ExplorerViolation] = []
            if !after.isForeground, app.state != .runningForeground, app.state != .runningBackground {
                // P1: the process has gone. Nothing after a crash means anything.
                extra.append(.init(property: "P1", severity: "critical", summary: "App died", details: "after \(action)", signature: before.signature))
                record(step: step, seed: seed, action: action, snapshot: after, violations: extra)
                return
            }
            if !after.isForeground {
                app.activate()
                Thread.sleep(forTimeInterval: 0.5)
                after = ExplorerSnapshot.capture(app)
                action += " (brought back)"
            }
            if action.hasPrefix("tap data:") || action.hasPrefix("double-tap data:") {
                // The page has been rebuilt with other data: let it settle.
                Thread.sleep(forTimeInterval: 0.6)
                after = ExplorerSnapshot.capture(app)
            }
            if !after.has("shrincs-vault-screen") && !after.hasSheet {
                reopen()
                // Let the screen's own transition finish before judging it.
                Thread.sleep(forTimeInterval: 0.7)
                after = ExplorerSnapshot.capture(app)
                action = "relaunch after \(action)"
            }
            // P8: a blocking loading state ends.
            loadingFor = after.visible.contains { $0.label.hasPrefix("Preparing") } ? loadingFor + 1 : 0
            if loadingFor > 4, !exemptStuck {
                extra.append(.init(property: "P8", severity: "high", summary: "Stuck preparing", details: "\(loadingFor) steps", signature: after.signature))
            }
            stuckFor = after.signature == before.signature ? stuckFor + 1 : 0
            if after.hasSheet, stuckFor > 8 {
                extra.append(.init(property: "P8", severity: "high", summary: "Sheet stuck", details: "\(stuckFor) steps", signature: after.signature))
            }
            let violations = ExplorerProperties.always(after) + ExplorerProperties.across(before, after, action: action) + extra
            record(step: step, seed: seed, action: action, snapshot: after, violations: violations)
            before = after
        }
    }
}
