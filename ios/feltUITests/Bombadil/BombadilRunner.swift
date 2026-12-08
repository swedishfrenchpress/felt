import Foundation
import XCTest

struct BombadilTraceEntry: Codable {
    let runId: String
    let seed: UInt64
    let step: Int
    let timestamp: String
    let screenSignature: String
    let navTitle: String?
    let selectedTab: String?
    let elementCount: Int
    let extractionMs: Double
    let action: BombadilAction?
    let violations: [BombadilViolation]
    let screenshot: String?
}

struct BombadilRunSummary {
    let runId: String
    let seed: UInt64
    let stepsCompleted: Int
    let uniqueScreens: Int
    let violations: [BombadilViolation]
    let tracePath: String
    let screenshotsSaved: [String]
}

/// Executes a Bombadil exploration run, continuously asserting invariants P1-P8,
/// saving JSONL traces and screenshots of violations and newly discovered screens.
final class BombadilRunner {
    static let defaultOutputDir =
        (NSTemporaryDirectory() as NSString).appendingPathComponent("felt-bombadil")

    let app: XCUIApplication
    let runId: String
    let seed: UInt64
    let outputDir: URL
    private let planner: BombadilPlanner
    private let iso = ISO8601DateFormatter()
    private var savedScreenSignatures: Set<String> = []
    private var screenshotsSaved: [String] = []

    init(
        app: XCUIApplication,
        runId: String,
        seed: UInt64,
        profile: BombadilPlanner.Profile,
        outputDir: String? = nil
    ) {
        self.app = app
        self.runId = runId
        self.seed = seed
        let dir = outputDir ?? ProcessInfo.processInfo.environment["FELT_BOMBADIL_OUT_DIR"] ?? Self.defaultOutputDir
        self.outputDir = URL(fileURLWithPath: dir, isDirectory: true)
        self.planner = BombadilPlanner(seed: seed, profile: profile)
        try? FileManager.default.createDirectory(at: self.outputDir, withIntermediateDirectories: true)
    }

    func run(steps: Int) -> BombadilRunSummary {
        let traceURL = outputDir.appendingPathComponent("\(runId)_seed\(seed).jsonl")
        FileManager.default.createFile(atPath: traceURL.path, contents: nil)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]

        var allViolations: [BombadilViolation] = []
        var completed = 0
        var stuckModalAttempts = 0
        var lastModalSignature = ""

        for step in 0..<steps {
            let snapshot = BombadilSnapshotExtractor.capture(app: app)
            planner.recordScreen(snapshot.screenSignature)

            var stepViolations = BombadilInvariantChecker.check(snapshot)

            // P8: Modal / navigation recoverability tracking
            if snapshot.hasSheetOrModal {
                if snapshot.screenSignature == lastModalSignature {
                    stuckModalAttempts += 1
                } else {
                    lastModalSignature = snapshot.screenSignature
                    stuckModalAttempts = 0
                }
                if stuckModalAttempts >= 8 {
                    stepViolations.append(BombadilViolation(
                        property: "P8",
                        severity: "error",
                        summary: "Possibly stuck on modal/sheet for \(stuckModalAttempts) consecutive steps",
                        details: "screenSignature=\(snapshot.screenSignature)",
                        screenSignature: snapshot.screenSignature
                    ))
                    stuckModalAttempts = 0
                }
            } else {
                stuckModalAttempts = 0
                lastModalSignature = ""
            }

            var screenshotPath: String?
            if !stepViolations.isEmpty {
                screenshotPath = saveScreenshot(name: "\(runId)_s\(seed)_step\(step)_VIOLATION_\(stepViolations[0].property)")
            } else if savedScreenSignatures.insert(snapshot.screenSignature).inserted && screenshotsSaved.count < 24 {
                screenshotPath = saveScreenshot(name: "\(runId)_s\(seed)_step\(step)_\(sanitize(snapshot.navTitle ?? snapshot.selectedTab ?? "screen"))")
            }

            allViolations.append(contentsOf: stepViolations)

            // Stop early if P1 crashed
            if snapshot.appState != .runningForeground {
                appendTrace(
                    BombadilTraceEntry(
                        runId: runId, seed: seed, step: step,
                        timestamp: iso.string(from: snapshot.timestamp),
                        screenSignature: snapshot.screenSignature,
                        navTitle: snapshot.navTitle, selectedTab: snapshot.selectedTab,
                        elementCount: snapshot.nodes.count, extractionMs: snapshot.extractionMs,
                        action: nil, violations: stepViolations, screenshot: screenshotPath
                    ),
                    to: traceURL, encoder: encoder
                )
                break
            }

            let action: BombadilAction? = (step < steps - 1)
                ? planner.nextAction(for: snapshot, step: step)
                : nil

            appendTrace(
                BombadilTraceEntry(
                    runId: runId, seed: seed, step: step,
                    timestamp: iso.string(from: snapshot.timestamp),
                    screenSignature: snapshot.screenSignature,
                    navTitle: snapshot.navTitle, selectedTab: snapshot.selectedTab,
                    elementCount: snapshot.nodes.count, extractionMs: snapshot.extractionMs,
                    action: action, violations: stepViolations, screenshot: screenshotPath
                ),
                to: traceURL, encoder: encoder
            )

            if let action {
                execute(action)
                // Brief settle pause so SwiftUI state/navigation catches up
                RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.25))
            }
            completed = step + 1
        }

        return BombadilRunSummary(
            runId: runId,
            seed: seed,
            stepsCompleted: completed,
            uniqueScreens: planner.uniqueScreenCount,
            violations: allViolations,
            tracePath: traceURL.path,
            screenshotsSaved: screenshotsSaved
        )
    }

    /// Evaluates invariants P1-P7 on the current screen right now, saving a screenshot
    /// and returning any violations found. Useful for deterministic catalog / journey audits.
    @discardableResult
    func auditCurrentScreen(tag: String, alwaysSaveScreenshot: Bool = true) -> [BombadilViolation] {
        let snapshot = BombadilSnapshotExtractor.capture(app: app)
        let violations = BombadilInvariantChecker.check(snapshot)
        var shotPath: String?
        if alwaysSaveScreenshot || !violations.isEmpty {
            let suffix = violations.isEmpty ? "" : "_VIOLATION_\(violations[0].property)"
            shotPath = saveScreenshot(name: "\(runId)_\(sanitize(tag))\(suffix)")
        }
        let traceURL = outputDir.appendingPathComponent("\(runId)_audit.jsonl")
        if !FileManager.default.fileExists(atPath: traceURL.path) {
            FileManager.default.createFile(atPath: traceURL.path, contents: nil)
        }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        appendTrace(
            BombadilTraceEntry(
                runId: runId, seed: seed, step: 0,
                timestamp: iso.string(from: snapshot.timestamp),
                screenSignature: "\(tag)|\(snapshot.screenSignature)",
                navTitle: snapshot.navTitle, selectedTab: snapshot.selectedTab,
                elementCount: snapshot.nodes.count, extractionMs: snapshot.extractionMs,
                action: nil, violations: violations, screenshot: shotPath
            ),
            to: traceURL, encoder: encoder
        )
        return violations
    }

    func saveScreenshot(name: String) -> String {
        let filename = "\(name).png"
        let url = outputDir.appendingPathComponent(filename)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: url)
        screenshotsSaved.append(url.path)
        return url.path
    }

    // MARK: - Action Execution

    private func execute(_ action: BombadilAction) {
        switch action.kind {
        case .tap:
            if let x = action.pointX, let y = action.pointY {
                tapCoordinate(x: x, y: y)
            }
        case .doubleTapRace:
            if let x = action.pointX, let y = action.pointY {
                let coord = coordinate(x: x, y: y)
                coord.tap()
                coord.tap()
            }
        case .typeText, .clearAndType:
            if let x = action.pointX, let y = action.pointY {
                tapCoordinate(x: x, y: y)
                RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.2))
            }
            let text = action.textInput ?? ""
            // Try matching identifier first, then focused field
            let field = app.textFields[action.targetKey].exists
                ? app.textFields[action.targetKey]
                : (app.searchFields.firstMatch.exists ? app.searchFields.firstMatch : app.textFields.firstMatch)
            if field.exists && field.isHittable {
                if action.kind == .clearAndType, let existing = field.value as? String, !existing.isEmpty,
                   existing != field.placeholderValue {
                    field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: min(existing.count, 80)))
                }
                if !text.isEmpty {
                    field.typeText(text)
                }
            }
        case .swipeUp:
            app.swipeUp(velocity: .default)
        case .swipeDown:
            app.swipeDown(velocity: .default)
        case .dismissSheet:
            let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.22))
            let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.92))
            start.press(forDuration: 0.02, thenDragTo: end)
        case .navigateBack:
            let navBack = app.navigationBars.buttons.firstMatch
            if navBack.exists && navBack.isHittable {
                navBack.tap()
            } else {
                let left = app.coordinate(withNormalizedOffset: CGVector(dx: 0.02, dy: 0.5))
                let right = app.coordinate(withNormalizedOffset: CGVector(dx: 0.65, dy: 0.5))
                left.press(forDuration: 0.02, thenDragTo: right)
            }
        case .switchTab:
            if let x = action.pointX, let y = action.pointY {
                tapCoordinate(x: x, y: y)
            }
        case .backgroundForeground:
            XCUIDevice.shared.press(.home)
            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.8))
            app.activate()
            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.5))
        case .dismissSystemAlert:
            let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
            let ok = springboard.alerts.buttons.firstMatch
            if ok.exists { ok.tap() }
        }
    }

    private func coordinate(x: Double, y: Double) -> XCUICoordinate {
        let origin = app.coordinate(withNormalizedOffset: .zero)
        return origin.withOffset(CGVector(dx: x, dy: y))
    }

    private func tapCoordinate(x: Double, y: Double) {
        coordinate(x: x, y: y).tap()
    }

    private func appendTrace(_ entry: BombadilTraceEntry, to url: URL, encoder: JSONEncoder) {
        guard let data = try? encoder.encode(entry),
              var line = String(data: data, encoding: .utf8) else { return }
        line.append("\n")
        guard let lineData = line.data(using: .utf8) else { return }
        if let handle = try? FileHandle(forWritingTo: url) {
            defer { try? handle.close() }
            _ = try? handle.seekToEnd()
            try? handle.write(contentsOf: lineData)
        }
    }

    private func sanitize(_ raw: String) -> String {
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-_"))
        let cleaned = raw.unicodeScalars.map { allowed.contains($0) ? Character($0) : "_" }
        return String(cleaned.prefix(32))
    }
}
