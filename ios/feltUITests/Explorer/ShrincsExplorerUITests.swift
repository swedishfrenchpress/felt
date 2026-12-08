import XCTest

/// Goldberry's explorer for the Liquid SHRINCS vault: a seeded random walk
/// over the real app, checking `ExplorerProperties` after every step, plus a
/// sweep of every catalogue page and data set, the moments where something
/// might move under the user, and what the picture costs at rest.
///
/// Long and chaotic on purpose, so it runs only when asked:
///
///     TEST_RUNNER_FELT_RUN_EXPLORER=1 \
///     TEST_RUNNER_FELT_EXPLORER_SEEDS=101,202,303 TEST_RUNNER_FELT_EXPLORER_STEPS=60 \
///     TEST_RUNNER_FELT_EXPLORER_OUT=<a folder outside the repository> \
///     xcodebuild test-without-building … -only-testing:feltUITests/ShrincsExplorerUITests/testWalk
///
/// Other switches: `FELT_EXPLORER_PAGES` (comma separated catalogue pages),
/// `FELT_EXPLORER_DATA` (demo, worst, empty, one, many), `FELT_EXPLORER_TEXT`
/// (a content size category such as UICTContentSizeCategoryAccessibilityXXXL),
/// `FELT_EXPLORER_THEME` (blocks or tulip), `FELT_EXPLORER_ANIMATIONS=1`, and
/// `FELT_EXPLORER_LABEL` to name the output folder. The regression tests the
/// walk led to live in `ShrincsVaultUITests` and run every time.
final class ShrincsExplorerUITests: XCTestCase {
    private var config: ExplorerConfig!

    override func setUpWithError() throws {
        guard ProcessInfo.processInfo.environment["FELT_RUN_EXPLORER"] == "1" else {
            throw XCTSkip("Set TEST_RUNNER_FELT_RUN_EXPLORER=1 to run the explorer.")
        }
        continueAfterFailure = true
        config = ExplorerConfig.fromEnvironment()
    }

    private func runId(_ kind: String) -> String {
        "\(kind)-\(config.label)-\(Int(Date().timeIntervalSince1970))"
    }

    // MARK: - The walk

    /// The seeded random walk over the catalogue's vault pages, one walk per
    /// seed and page. Nothing here is live: the catalogue's vault is made up.
    func testWalk() {
        let app = XCUIApplication()
        let runner = ExplorerRunner(app: app, config: config, runId: runId("walk"))
        for page in config.pages {
            for seed in config.seeds {
                runner.launchCatalogue(page: page, data: config.data)
                runner.walk(
                    seed: seed, steps: config.steps,
                    allowsSpending: { _ in true }, allowsDataPicker: true,
                    // The signing page holds a spend at one step on purpose.
                    exemptStuck: page == "vault-shrincs-signing",
                    reopen: { runner.launchCatalogue(page: page, data: self.config.data) }
                )
            }
        }
        runner.finish()
    }

    /// The real vault on Liquid Testnet, reached as a person reaches it: the
    /// wallet, its vault row, then Liquid SHRINCS in the picker. Real faucet
    /// coins and real signing, on the test network only. If the screen does
    /// not say Liquid Testnet, nothing that moves money is pressed.
    func testLiveWalk() throws {
        let app = XCUIApplication()
        let runner = ExplorerRunner(app: app, config: config, runId: runId("live"))
        var firstLaunch = true
        func openVault() {
            var s = ExplorerSnapshot.capture(app)
            if s.has("shrincs-vault-screen") { return }
            if !s.has("wallet-vault-row") && !s.has("vault-rail-picker") {
                app.terminate()
                app.launchEnvironment = [
                    "CI_INTEGRATION_TEST": "1",
                    "UITEST_SEED_WALLET": "1",
                    "UITEST_NETWORK": "signet",
                ]
                if firstLaunch { app.launchEnvironment["RESET_WALLET"] = "1" }
                firstLaunch = false
                runner.applyLookAndText()
                app.launch()
                runner.waitFor(timeout: 30) { ExplorerSnapshot.capture(app).has("wallet-vault-row") }
                s = ExplorerSnapshot.capture(app)
            }
            if s.has("wallet-vault-row") {
                app.buttons["wallet-vault-row"].tap()
                runner.waitFor(timeout: 10) { ExplorerSnapshot.capture(app).has("vault-rail-picker") }
            }
            let shrincs = app.segmentedControls["vault-rail-picker"].buttons["Liquid SHRINCS"]
            if shrincs.waitForExistence(timeout: 5) { shrincs.tap() }
            runner.waitFor(timeout: 20) { ExplorerSnapshot.capture(app).has("shrincs-vault-screen") }
        }
        openVault()
        try XCTSkipUnless(ExplorerSnapshot.capture(app).has("shrincs-vault-screen"), "The wallet offers the Liquid vault")
        for seed in config.seeds {
            runner.walk(
                seed: seed, steps: config.steps,
                allowsSpending: { s in
                    // Spending is allowed only where the screen says Liquid Testnet.
                    let words = s.nodes.map(\.label)
                    return words.contains { $0.contains("Liquid Testnet") }
                        && !words.contains { $0.contains("Mainnet") || $0.contains("SideSwap") }
                },
                allowsDataPicker: false, exemptStuck: false, reopen: openVault
            )
        }
        runner.finish()
    }

    // MARK: - The sweep

    /// Every page and data set: at rest, scrolled to the end, with the bank
    /// of sheets and toggles it offers, and played through a whole spend,
    /// checked at each beat.
    func testSweep() {
        let app = XCUIApplication()
        let runner = ExplorerRunner(app: app, config: config, runId: runId("sweep"))
        var step = 0
        func check(_ action: String, before: ExplorerSnapshot? = nil) -> ExplorerSnapshot {
            let s = ExplorerSnapshot.capture(app)
            let across = before.map { ExplorerProperties.across($0, s, action: action) } ?? []
            runner.record(step: step, seed: 0, action: action, snapshot: s, violations: ExplorerProperties.always(s) + across)
            step += 1
            return s
        }
        func drag(_ from: CGFloat, _ to: CGFloat) {
            let origin = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: from))
            origin.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: to)))
        }
        // Every page and data set, unless the run names some.
        let env = ProcessInfo.processInfo.environment
        let pages = config.pages
        let datas = env["FELT_EXPLORER_DATA"].map { $0.split(separator: ",").map(String.init) }
            ?? ["demo", "worst", "empty", "one", "many"]
        for page in pages {
            for data in datas {
                runner.launchCatalogue(page: page, data: data)
                Thread.sleep(forTimeInterval: 0.9)
                let rest = check("sweep \(page) \(data)")
                _ = runner.screenshot(name: "sweep-\(page)-\(data)")
                for _ in 0..<3 { drag(0.75, 0.25) }
                Thread.sleep(forTimeInterval: 0.5)
                _ = check("sweep \(page) \(data) scrolled")
                _ = runner.screenshot(name: "sweep-\(page)-\(data)-end")
                for _ in 0..<4 { drag(0.25, 0.8) }
                Thread.sleep(forTimeInterval: 0.5)

                // The direct deposit sheet, where the vault offers one.
                if rest.has("shrincs-direct-deposit") {
                    app.buttons["shrincs-direct-deposit"].tap()
                    Thread.sleep(forTimeInterval: 1)
                    _ = check("sweep \(page) \(data) deposit sheet")
                    _ = runner.screenshot(name: "sweep-\(page)-\(data)-deposit")
                    drag(0.3, 0.95)
                    Thread.sleep(forTimeInterval: 0.8)
                }

                // A page that opens on a confirmed spend: Done first.
                var before = ExplorerSnapshot.capture(app)
                if before.has("shrincs-next") {
                    app.buttons["shrincs-next"].tap()
                    Thread.sleep(forTimeInterval: 0.6)
                    before = check("sweep \(page) \(data) tap shrincs-next", before: before)
                }

                // Play a spend through, where there is one to play.
                let start = before.node("shrincs-sign") ?? before.node("shrincs-move-in")
                guard let start else { continue }
                let action = start.identifier
                app.buttons[action].tap()
                let began = Date()
                while Date().timeIntervalSince(began) < 12 {
                    let after = check("sweep \(page) \(data) playing", before: before)
                    before = after
                    if after.stage == "Confirmed" || (action == "shrincs-move-in" && after.stage == "Protected") { break }
                }
                if before.has("shrincs-next") {
                    _ = runner.screenshot(name: "sweep-\(page)-\(data)-confirmed")
                    app.buttons["shrincs-next"].tap()
                    Thread.sleep(forTimeInterval: 0.6)
                    let done = check("sweep \(page) \(data) tap shrincs-next", before: before)
                    _ = runner.screenshot(name: "sweep-\(page)-\(data)-done")
                    _ = done
                }
            }
        }
        runner.finish()
    }

    // MARK: - Moments where something might move under the user

    /// Nothing moves unless the user moved it (P10): the moments where the
    /// vault's words change under the picture. Each records the frames of
    /// what sits around them before and after.
    func testLayoutShiftMoments() {
        let app = XCUIApplication()
        let runner = ExplorerRunner(app: app, config: config, runId: runId("shift"))
        func frames(_ s: ExplorerSnapshot) -> [String: CGRect] {
            var out: [String: CGRect] = [:]
            for id in ["shrincs-stage", "shrincs-toggle-path", "shrincs-sign", "shrincs-cancel"] {
                if let node = s.node(id) { out[id] = node.frame }
            }
            if let picture = s.picture { out["picture"] = picture.frame }
            if let footprint = s.nodes.first(where: { $0.label == "Signature footprint" }) { out["footprint"] = footprint.frame }
            if let row = s.node("shrincs-toggle-path") { out["row-top"] = CGRect(x: row.frame.minX, y: row.frame.minY, width: 0, height: 0) }
            return out
        }
        /// Taps near the top of a control, which is on screen even when the
        /// control is taller than the space left for it.
        func tap(_ node: ExplorerNode) {
            app.coordinate(withNormalizedOffset: .zero)
                .withOffset(CGVector(dx: node.frame.midX, dy: node.frame.minY + min(22, node.frame.height / 2))).tap()
        }
        /// Scrolls until the control's top stands in the open part of the
        /// screen, below the bar at the top and above the one at the bottom.
        func bringIntoView(_ id: String) -> ExplorerSnapshot {
            var s = ExplorerSnapshot.capture(app)
            for _ in 0..<12 {
                guard let node = s.node(id) else { return s }
                let top = s.viewport.minY + 100, bottom = s.viewport.maxY - 200
                if node.frame.minY > top, node.frame.minY < bottom { return s }
                // A short drag, the right way, so it never runs past.
                let (from, to): (CGFloat, CGFloat) = node.frame.minY >= bottom ? (0.6, 0.45) : (0.45, 0.6)
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: from))
                    .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: to)))
                Thread.sleep(forTimeInterval: 0.6)
                s = ExplorerSnapshot.capture(app)
            }
            return s
        }
        func compare(_ moment: String, _ a: ExplorerSnapshot, _ b: ExplorerSnapshot, keys: [String]) {
            let fa = frames(a), fb = frames(b)
            var details: [String] = []
            for key in keys {
                guard let x = fa[key], let y = fb[key] else { continue }
                if abs(x.minY - y.minY) > 1 || abs(x.height - y.height) > 1 {
                    details.append("\(key) \(x.short) to \(y.short)")
                }
            }
            let violations = details.isEmpty ? [] : [ExplorerViolation(
                property: "P10", severity: "medium", summary: "Moved during \(moment)",
                details: details.joined(separator: "; "), signature: b.signature
            )]
            runner.record(step: 0, seed: 0, action: moment, snapshot: b, violations: violations)
        }

        for data in ["demo", "one", "worst"] {
            // The signing path row flips between the live leaf and the fallback:
            // the row the finger is on stays where it is.
            runner.launchCatalogue(page: "vault-shrincs", data: data)
            Thread.sleep(forTimeInterval: 0.8)
            var a = bringIntoView("shrincs-toggle-path")
            if let row = a.node("shrincs-toggle-path") {
                // Tapped where it stands: XCUITest's own tap would scroll it into view first.
                tap(row)
                Thread.sleep(forTimeInterval: 0.8)
                let b = ExplorerSnapshot.capture(app)
                // The row itself may grow with its new words; what is above it may not move.
                compare("path toggle \(data)", a, b, keys: ["picture", "shrincs-stage", "row-top"])
                tap(row)
                Thread.sleep(forTimeInterval: 0.8)
                a = ExplorerSnapshot.capture(app)
            }
            // A spend is started, then stopped before it is signed.
            if a.has("shrincs-sign") {
                app.buttons["shrincs-sign"].tap()
                let b = ExplorerSnapshot.capture(app)
                compare("signing \(data)", a, b, keys: ["picture", "shrincs-stage", "shrincs-toggle-path", "footprint"])
                if b.has("shrincs-cancel") {
                    app.buttons["shrincs-cancel"].tap()
                    Thread.sleep(forTimeInterval: 0.5)
                    let c = ExplorerSnapshot.capture(app)
                    compare("cancel \(data)", b, c, keys: ["picture", "shrincs-stage", "shrincs-toggle-path", "footprint"])
                }
            }
        }
        runner.finish()
    }

    // MARK: - What the picture costs

    /// The picture's one drawn clock runs only while something moves. At
    /// rest, and held with the chains out and still, the app should do
    /// almost nothing. Animations are on here. Simulator numbers: compare
    /// before and after on one machine, not as absolute truth.
    func testIdleCostAtRest() { measureIdle(page: "vault-shrincs", data: "demo") }

    /// Held with the chains out, getting ready: they stand still.
    func testIdleCostChainsOut() { measureIdle(page: "vault-shrincs-signing", data: "empty") }

    /// Held signed, once the fold has played: still.
    func testIdleCostSigned() { measureIdle(page: "vault-shrincs-signing", data: "one") }

    /// Held with the signer running: flickers by design, for comparison.
    func testIdleCostGrinding() { measureIdle(page: "vault-shrincs-signing", data: "demo") }

    private func measureIdle(page: String, data: String) {
        let app = XCUIApplication()
        app.launchEnvironment = [
            "CI_INTEGRATION_TEST": "1",
            "SHOW_COMPONENT_CATALOG": page,
            "CATALOG_DATA": data,
        ]
        app.launch()
        XCTAssertTrue(app.descendants(matching: .any)["shrincs-vault-screen"].waitForExistence(timeout: 15))
        // Let the arrival and any fold play out.
        Thread.sleep(forTimeInterval: 4)
        let options = XCTMeasureOptions()
        options.iterationCount = 3
        measure(metrics: [XCTCPUMetric(application: app), XCTClockMetric()], options: options) {
            Thread.sleep(forTimeInterval: 3)
        }
    }
}
