import XCTest

/// Reusable Bombadil-inspired property-based XCUITest explorer & audit suite for felt iOS.
///
/// Skipped by default in normal PR runs; enable with:
///
///     TEST_RUNNER_FELT_RUN_BOMBADIL=1 \
///     xcodebuild test -project felt.xcodeproj -scheme felt \
///       -destination 'platform=iOS Simulator,id=<UDID>' \
///       -only-testing:feltUITests/BombadilExplorerUITests
///
/// Optional environment variables:
///   - `TEST_RUNNER_FELT_BOMBADIL_SEEDS`: comma-separated seeds (default `"101,202,303"`)
///   - `TEST_RUNNER_FELT_BOMBADIL_STEPS`: steps per seed (default `"30"`)
///   - `TEST_RUNNER_FELT_BOMBADIL_OUT_DIR`: trace & screenshot output directory
///   - `TEST_RUNNER_FELT_REGTEST_SEED`: 12-word regtest seed
///   - `TEST_RUNNER_FELT_REGTEST_SERVER`: regtest Esplora URL (default `http://localhost:3000`)
///   - `TEST_RUNNER_FELT_BOMBADIL_THEME`: `blocks` or `tulip`
///   - `TEST_RUNNER_FELT_BOMBADIL_TEXT_SIZE`: e.g. `L`, `AccessibilityXL`, `AccessibilityXXXL`
///   - `TEST_RUNNER_FELT_BOMBADIL_APPEARANCE`: `light` or `dark`
///   - `TEST_RUNNER_FELT_BOMBADIL_SAMPLE`: `worst`, `huge`, `empty`, `demo`
///   - `TEST_RUNNER_FELT_BOMBADIL_DEVICE_TAG`: filename tag e.g. `iphone17pro` or `iphone16e`
final class BombadilExplorerUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }
    override var launchesAppAutomatically: Bool { false }

    private var env: [String: String] { ProcessInfo.processInfo.environment }

    private func requireBombadilEnabled() throws {
        guard env["FELT_RUN_BOMBADIL"] == "1" else {
            throw XCTSkip("Set TEST_RUNNER_FELT_RUN_BOMBADIL=1 to run Bombadil exploration audits.")
        }
    }

    private var deviceTag: String {
        env["FELT_BOMBADIL_DEVICE_TAG"] ?? "sim"
    }

    private var parsedSeeds: [UInt64] {
        let raw = env["FELT_BOMBADIL_SEEDS"] ?? "101,202"
        let seeds = raw.split(separator: ",").compactMap { UInt64($0.trimmingCharacters(in: .whitespaces)) }
        return seeds.isEmpty ? [101] : seeds
    }

    private var stepsPerSeed: Int {
        Int(env["FELT_BOMBADIL_STEPS"] ?? "") ?? 28
    }

    private func configureCommonVisualArgs(
        textSize: String? = nil,
        theme: String? = nil,
        useBitcoinSymbol: Bool? = nil
    ) {
        if let ts = textSize ?? env["FELT_BOMBADIL_TEXT_SIZE"], !ts.isEmpty {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategory\(ts)"]
        }
        if let t = theme ?? env["FELT_BOMBADIL_THEME"], !t.isEmpty {
            app.launchEnvironment["UITEST_THEME"] = t
        }
        if let sym = useBitcoinSymbol {
            app.launchArguments += ["-useBitcoinSymbol", sym ? "YES" : "NO"]
        }
    }

    // MARK: - 1. Multi-seed Funded Regtest Wallet Exploration

    func testExploreRegtestFundedWallet() throws {
        try requireBombadilEnabled()
        guard let mnemonic = env["FELT_REGTEST_SEED"], !mnemonic.isEmpty else {
            throw XCTSkip("Set TEST_RUNNER_FELT_REGTEST_SEED to explore a funded Regtest wallet.")
        }
        let server = env["FELT_REGTEST_SERVER"] ?? "http://localhost:3000"

        var totalViolations: [BombadilViolation] = []
        for seed in parsedSeeds {
            app.terminate()
            app.launchEnvironment = launchEnvironment(for: .seededWallet)
            app.launchEnvironment["UITEST_SEED_MNEMONIC"] = mnemonic
            app.launchEnvironment["UITEST_NETWORK"] = "regtest"
            app.launchEnvironment["UITEST_SERVER_URL"] = server
            app.launchEnvironment["UITEST_SEED_SCAN"] = "1"
            app.launchEnvironment["UITEST_LIVE_SYNC"] = "1"
            configureCommonVisualArgs()
            app.launch()
            waitForMainTab(timeout: 25)
            // Wait briefly for initial regtest scan to settle balance
            _ = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bitcoin'")).firstMatch.waitForExistence(timeout: 20)

            let runner = BombadilRunner(
                app: app,
                runId: "regtest_\(deviceTag)",
                seed: seed,
                profile: .fundedWallet(network: "regtest")
            )
            let summary = runner.run(steps: stepsPerSeed)
            print("BOMBADIL_SUMMARY run=\(summary.runId) seed=\(seed) steps=\(summary.stepsCompleted) uniqueScreens=\(summary.uniqueScreens) violations=\(summary.violations.count) trace=\(summary.tracePath)")
            for v in summary.violations {
                print("BOMBADIL_VIOLATION [\(v.property)] \(v.summary) :: \(v.details)")
            }
            totalViolations.append(contentsOf: summary.violations)
        }

        if !totalViolations.isEmpty {
            let summaryText = totalViolations.prefix(12).map { "[\($0.property)] \($0.summary) :: \($0.details)" }.joined(separator: "\n")
            XCTFail("Bombadil Regtest exploration found \(totalViolations.count) violation(s):\n\(summaryText)")
        }
    }

    // MARK: - 2. Sample Activity Matrix Exploration (worst / huge / empty / demo)

    func testExploreSampleActivityMatrix() throws {
        try requireBombadilEnabled()
        let sample = env["FELT_BOMBADIL_SAMPLE"] ?? "worst"
        let textSize = env["FELT_BOMBADIL_TEXT_SIZE"] ?? "L"
        let theme = env["FELT_BOMBADIL_THEME"] ?? "blocks"
        let tag = "\(deviceTag)_\(sample)_\(theme)_\(textSize)"

        var totalViolations: [BombadilViolation] = []
        for seed in parsedSeeds {
            app.terminate()
            app.launchEnvironment = launchEnvironment(for: .seededWallet)
            app.launchEnvironment["UITEST_SAMPLE_ACTIVITY"] = sample
            configureCommonVisualArgs(textSize: textSize, theme: theme)
            app.launch()
            waitForMainTab(timeout: 20)

            let runner = BombadilRunner(
                app: app,
                runId: "sample_\(tag)",
                seed: seed,
                profile: .sampleActivity
            )

            // First walk canonical screens deterministically so worst-case data is always audited
            totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "wallet"))

            // Tap balance to test fiat/hidden cycling
            let balance = app.buttons["wallet-balance"]
            if balance.exists && balance.isHittable {
                balance.tap()
                RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.2))
                totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "wallet_cycle1", alwaysSaveScreenshot: false))
                balance.tap()
                RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.2))
                balance.tap()
                RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.2))
            }

            // Open History if View all exists
            let viewAll = app.buttons["wallet-view-all"]
            if viewAll.waitForExistence(timeout: 2) && viewAll.isHittable {
                viewAll.tap()
                if app.navigationBars["History"].waitForExistence(timeout: 5) {
                    totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "history"))
                    // Open first transaction detail receipt
                    let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bitcoin' OR label BEGINSWITH 'Receiving' OR label BEGINSWITH 'Sent to'")).firstMatch
                    if row.waitForExistence(timeout: 3) && row.isHittable {
                        row.tap()
                        if screen("transaction-detail").waitForExistence(timeout: 5) {
                            totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "receipt"))
                            app.swipeDown(velocity: .fast)
                            _ = screen("transaction-detail").waitForNonExistence(timeout: 5)
                        }
                    }
                    app.navigationBars["History"].buttons.firstMatch.tap()
                }
            }

            // Check Receive tab
            tapTab("Receive")
            _ = app.buttons["receive-address"].waitForExistence(timeout: 10)
            totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "receive"))

            // Check Send tab: the window, then the amount with Max on
            tapTab("Send")
            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.4))
            totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "send"))
            if app.buttons["send-enter-address"].exists {
                enterSendAddress()
                totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "send_amount"))
            }
            let maxBtn = app.buttons["send-max"]
            if maxBtn.exists && maxBtn.isHittable {
                maxBtn.tap()
                RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.3))
                totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "send_max"))
            }

            // Then run property-based random walk from this state
            let summary = runner.run(steps: stepsPerSeed)
            print("BOMBADIL_SUMMARY run=\(summary.runId) seed=\(seed) steps=\(summary.stepsCompleted) uniqueScreens=\(summary.uniqueScreens) violations=\(summary.violations.count) trace=\(summary.tracePath)")
            totalViolations.append(contentsOf: summary.violations)
        }

        for v in totalViolations {
            print("BOMBADIL_VIOLATION [\(v.property)] \(v.summary) :: \(v.details)")
        }
        if !totalViolations.isEmpty {
            let text = totalViolations.prefix(15).map { "[\($0.property)] \($0.summary) :: \($0.details)" }.joined(separator: "\n")
            XCTFail("Sample matrix (\(tag)) found \(totalViolations.count) violation(s):\n\(text)")
        }
    }

    // MARK: - 3. Component & Vault Catalog Audit

    func testExploreCatalogPages() throws {
        try requireBombadilEnabled()
        let catalogData = env["FELT_BOMBADIL_CATALOG_DATA"] ?? "worst"
        let textSize = env["FELT_BOMBADIL_TEXT_SIZE"] ?? "L"
        let theme = env["FELT_BOMBADIL_THEME"] ?? "blocks"
        let defaultPages = [
            "send-review", "send-insufficient", "send-sent", "send-failed", "fee-speeds",
            "receive-pending", "receive-received", "receipt-received", "receipt-sending",
            "empty-wallet", "empty-send", "theme", "settings",
            "vault-row", "vault-intro", "vault-moving-in", "vault-protected",
            "vault-guarding", "vault-opening", "vault-moving-out", "vault-moved-out",
            "vault-settled", "vault-espresso"
        ]
        let pages: [String]
        if let custom = env["FELT_BOMBADIL_CATALOG_PAGES"], !custom.isEmpty {
            pages = custom.split(separator: ",").map { String($0.trimmingCharacters(in: .whitespaces)) }
        } else {
            pages = defaultPages
        }

        let tag = "catalog_\(deviceTag)_\(catalogData)_\(theme)_\(textSize)"
        var allViolations: [BombadilViolation] = []

        for page in pages {
            app.terminate()
            app.launchEnvironment = [
                "CI_INTEGRATION_TEST": "1",
                "UITEST_DISABLE_ANIMATIONS": "1",
                "SHOW_COMPONENT_CATALOG": page,
                "CATALOG_DATA": catalogData,
                "UITEST_THEME": theme,
            ]
            app.launchArguments = [
                "-AppleLanguages", "(en)",
                "-AppleLocale", "en_US",
                "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategory\(textSize)"
            ]
            app.launch()
            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.8))

            let runner = BombadilRunner(app: app, runId: tag, seed: 0, profile: .sampleActivity)
            let v = runner.auditCurrentScreen(tag: page, alwaysSaveScreenshot: true)
            for violation in v {
                print("BOMBADIL_VIOLATION page=\(page) [\(violation.property)] \(violation.summary) :: \(violation.details)")
            }
            allViolations.append(contentsOf: v)
        }

        print("BOMBADIL_CATALOG_DONE tag=\(tag) pages=\(pages.count) violations=\(allViolations.count)")
        if !allViolations.isEmpty {
            let text = allViolations.prefix(20).map { "[\($0.property)] \($0.summary) :: \($0.details)" }.joined(separator: "\n")
            XCTFail("Catalog audit (\(tag)) found \(allViolations.count) violation(s):\n\(text)")
        }
    }

    // MARK: - 4. Onboarding & Restore Chaos

    func testExploreOnboardingAndRestoreChaos() throws {
        try requireBombadilEnabled()
        var totalViolations: [BombadilViolation] = []

        // Phase A: Onboarding Welcome -> Restore -> Invalid words -> Back -> Create Wallet -> Seed ack -> Main tab
        app.terminate()
        app.launchEnvironment = launchEnvironment(for: .emptyWallet)
        configureCommonVisualArgs()
        app.launch()

        let runner = BombadilRunner(
            app: app,
            runId: "onboarding_\(deviceTag)",
            seed: 404,
            profile: .onboardingChaos
        )

        XCTAssertTrue(app.buttons["onboarding-create-wallet"].waitForExistence(timeout: 20))
        totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "welcome"))

        // Tap Restore Wallet -> Use Seed Phrase -> chaos typing & back navigation
        let restoreBtn = app.buttons["Restore Wallet"]
        if restoreBtn.waitForExistence(timeout: 5) {
            restoreBtn.tap()
            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.4))
            totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "restore_method"))

            let useSeed = app.buttons["Use Seed Phrase"]
            if useSeed.waitForExistence(timeout: 5) {
                useSeed.tap()
                RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.4))
                totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "restore_input"))

                // Run short Bombadil chaos inside restore input & back/forward
                let chaos = runner.run(steps: 14)
                totalViolations.append(contentsOf: chaos.violations)
            }
        }

        // Phase B: Fresh launch -> Create wallet -> reveal & acknowledge seed -> enter main app
        app.terminate()
        app.launchEnvironment = launchEnvironment(for: .emptyWallet)
        configureCommonVisualArgs()
        app.launch()
        XCTAssertTrue(app.buttons["onboarding-create-wallet"].waitForExistence(timeout: 20))
        app.buttons["onboarding-create-wallet"].tap()
        let ack = app.buttons["onboarding-ack-seed"]
        XCTAssertTrue(ack.waitForExistence(timeout: 15))
        totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "seed_hidden"))
        ack.tap()
        RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.3))
        totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "seed_ack"))
        let saved = app.buttons["onboarding-saved-seed"]
        if saved.waitForExistence(timeout: 5) && saved.isEnabled {
            saved.tap()
            waitForMainTab(timeout: 15)
            totalViolations.append(contentsOf: runner.auditCurrentScreen(tag: "post_onboarding_wallet"))
        }

        for v in totalViolations {
            print("BOMBADIL_VIOLATION [\(v.property)] \(v.summary) :: \(v.details)")
        }
        if !totalViolations.isEmpty {
            let text = totalViolations.prefix(15).map { "[\($0.property)] \($0.summary) :: \($0.details)" }.joined(separator: "\n")
            XCTFail("Onboarding chaos found \(totalViolations.count) violation(s):\n\(text)")
        }
    }

    // MARK: - 5. P9: "Nothing moves unless you moved it" Layout Shift Invariants

    func testNothingMovesUnlessYouMovedItInvariants() throws {
        try requireBombadilEnabled()
        let sample = env["FELT_BOMBADIL_SAMPLE"] ?? "demo"
        let textSize = env["FELT_BOMBADIL_TEXT_SIZE"] ?? "L"

        app.terminate()
        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        app.launchEnvironment["UITEST_SAMPLE_ACTIVITY"] = sample
        configureCommonVisualArgs(textSize: textSize)
        app.launch()
        waitForMainTab(timeout: 20)

        let runner = BombadilRunner(app: app, runId: "p9_\(deviceTag)_\(sample)_\(textSize)", seed: 9, profile: .sampleActivity)
        var violations: [BombadilViolation] = []

        // Check 9A: the Send amount holds its place when Continue trades the keypad for the review
        tapTab("Send")
        enterSendAddress()
        let sendAmount = screen("send-amount")
        XCTAssertTrue(sendAmount.waitForExistence(timeout: 10))
        let continueBtn = app.buttons["send-continue"]

        // Check 9B: turning Max on does not move the amount or the keypad
        let maxBtn = app.buttons["send-max"]
        let firstKey = app.buttons["1"]
        if maxBtn.waitForExistence(timeout: 5) && firstKey.exists {
            let beforeAmountY = sendAmount.frame.minY
            let beforeKeyY = firstKey.frame.minY
            maxBtn.tap()
            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.35))
            let amountShift = abs(beforeAmountY - sendAmount.frame.minY)
            let keyShift = abs(beforeKeyY - firstKey.frame.minY)
            print("P9_CHECK maxShift amountDeltaY=\(amountShift) keyDeltaY=\(keyShift) max=\(maxBtn.frame)")
            if amountShift > 2.0 || keyShift > 2.0 {
                let shot = runner.saveScreenshot(name: "p9_max_shift")
                violations.append(BombadilViolation(
                    property: "P9",
                    severity: "error",
                    summary: "The amount or the keypad moved when Max was turned on (amount dy=\(String(format: "%.1f", amountShift)), keypad dy=\(String(format: "%.1f", keyShift)))",
                    details: "screenshot=\(shot)",
                    screenSignature: "P9:SendMax"
                ))
            }
            violations.append(contentsOf: runner.auditCurrentScreen(tag: "p9_after_max", alwaysSaveScreenshot: true))
            // Off again: the amount is cleared.
            maxBtn.tap()
            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.3))
        }

        // Check 9C: Send exceeding balance note ("Not enough bitcoin") does not move Send keypad/Continue
        if continueBtn.exists {
            let beforeContinueY = continueBtn.frame.minY
            for key in ["9", "9", "9", "9", "9", "9", "9", "9", "9", "9", "9", "9", "9", "9", "9", "9"] {
                let k = app.buttons[key]
                if k.exists && k.isHittable { k.tap() }
            }
            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.3))
            let afterContinueY = continueBtn.frame.minY
            let delta = abs(beforeContinueY - afterContinueY)
            print("P9_CHECK sendOverBalance continueDeltaY=\(delta)")
            if delta > 2.0 {
                let shot = runner.saveScreenshot(name: "p9_overbalance_shift")
                violations.append(BombadilViolation(
                    property: "P9",
                    severity: "error",
                    summary: "Send Continue button shifted vertically by \(String(format: "%.1f", delta))pt when over-balance note appeared",
                    details: "beforeY=\(beforeContinueY) afterY=\(afterContinueY) screenshot=\(shot)",
                    screenSignature: "P9:SendOverBalance"
                ))
            }
            // Reset via Delete long press or taps
            for _ in 0..<18 {
                let del = app.buttons["Delete"]
                if del.exists && del.isHittable { del.tap() }
            }
        }

        // Check 9A, measured: the amount is where it was once the review is up
        if app.buttons["2"].exists {
            app.buttons["2"].tap()
            app.buttons["1"].tap()
            app.buttons["0"].tap()
            app.buttons["0"].tap()
            let amountY = sendAmount.frame.minY
            if continueBtn.isEnabled {
                continueBtn.tap()
                _ = app.navigationBars["Review"].waitForExistence(timeout: 5)
                RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.4))
                let heroDelta = abs(amountY - sendAmount.frame.minY)
                print("P9_CHECK reviewAmountDeltaY=\(heroDelta)")
                if heroDelta > 2.0 {
                    let shot = runner.saveScreenshot(name: "p9_review_amount_shift")
                    violations.append(BombadilViolation(
                        property: "P9",
                        severity: "error",
                        summary: "The amount moved by \(String(format: "%.1f", heroDelta))pt between the keypad and the review",
                        details: "screenshot=\(shot)",
                        screenSignature: "P9:SendReview"
                    ))
                }
                violations.append(contentsOf: runner.auditCurrentScreen(tag: "p9_send_review", alwaysSaveScreenshot: true))
                // Back to the keypad, then to the window.
                let back = app.buttons["send-back"]
                if back.exists { back.tap() }
                RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.3))
                if back.exists { back.tap() }
            }
        }

        // Check 9D: the typed-address error line ("Not a Bitcoin address") doesn't shift the address field
        let enterAddress = app.buttons["send-enter-address"]
        if enterAddress.waitForExistence(timeout: 5) {
            enterAddress.tap()
            let field = app.textFields["send-to-field"]
            if field.waitForExistence(timeout: 5) {
                let beforeFieldY = field.frame.minY
                focusTextField(field)
                field.typeText("lnbc1invalid\n")
                _ = app.staticTexts["Not a Bitcoin address"].waitForExistence(timeout: 5)
                let afterFieldY = field.frame.minY
                print("P9_CHECK sendToError fieldDeltaY=\(abs(beforeFieldY - afterFieldY))")
                if abs(beforeFieldY - afterFieldY) > 2.0 {
                    let shot = runner.saveScreenshot(name: "p9_sendto_error_shift")
                    violations.append(BombadilViolation(
                        property: "P9",
                        severity: "error",
                        summary: "The address field moved when the error notice appeared",
                        details: "fieldY \(beforeFieldY)->\(afterFieldY) screenshot=\(shot)",
                        screenSignature: "P9:SendToError"
                    ))
                }
                violations.append(contentsOf: runner.auditCurrentScreen(tag: "p9_sendto_error", alwaysSaveScreenshot: true))
                app.swipeDown(velocity: .fast)
            }
        }

        // Check 9E: Settings -> Server error line doesn't shift Save / Use default buttons
        tapTab("Wallet")
        let settingsBtn = app.buttons["wallet-settings-button"]
        if settingsBtn.waitForExistence(timeout: 5) {
            settingsBtn.tap()
            let serverRow = app.buttons["settings-server"]
            if serverRow.waitForExistence(timeout: 5) {
                serverRow.tap()
                let urlField = app.textFields["server-url-field"]
                let saveBtn = app.buttons["server-save"]
                if urlField.waitForExistence(timeout: 5) && saveBtn.waitForExistence(timeout: 5) {
                    let beforeSaveY = saveBtn.frame.minY
                    focusTextField(urlField)
                    if let cur = urlField.value as? String {
                        urlField.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: cur.count))
                    }
                    urlField.typeText("http://127.0.0.1:1\n")
                    _ = app.staticTexts["Couldn't connect to this server"].waitForExistence(timeout: 15)
                    let afterSaveY = saveBtn.frame.minY
                    print("P9_CHECK serverError saveDeltaY=\(abs(beforeSaveY - afterSaveY))")
                    if abs(beforeSaveY - afterSaveY) > 2.0 {
                        let shot = runner.saveScreenshot(name: "p9_server_error_shift")
                        violations.append(BombadilViolation(
                            property: "P9",
                            severity: "error",
                            summary: "Server Save button shifted vertically by \(String(format: "%.1f", abs(beforeSaveY - afterSaveY)))pt when error appeared",
                            details: "beforeY=\(beforeSaveY) afterY=\(afterSaveY) screenshot=\(shot)",
                            screenSignature: "P9:ServerError"
                        ))
                    }
                    violations.append(contentsOf: runner.auditCurrentScreen(tag: "p9_server_error", alwaysSaveScreenshot: true))
                }
            }
        }

        for v in violations {
            print("BOMBADIL_VIOLATION [\(v.property)] \(v.summary) :: \(v.details)")
        }
        if !violations.isEmpty {
            let text = violations.map { "[\($0.property)] \($0.summary) :: \($0.details)" }.joined(separator: "\n")
            XCTFail("P9 layout-shift invariants failed (\(violations.count)):\n\(text)")
        }
    }

    // MARK: - 6. Scroll & Transition Jank / Performance Metrics

    func testScrollAndTransitionPerformanceMetrics() throws {
        try requireBombadilEnabled()
        app.terminate()
        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        // Enable animations so real scroll deceleration & transitions are measured
        app.launchEnvironment["UITEST_DISABLE_ANIMATIONS"] = "0"
        app.launchEnvironment["UITEST_SAMPLE_ACTIVITY"] = "huge"
        app.launch()
        waitForMainTab(timeout: 20)

        // Open History with 1,500 transactions (scroll to View all first)
        let viewAll = app.buttons["wallet-view-all"]
        scrollToButton(viewAll)
        tapWhenReady(viewAll, timeout: 10)
        XCTAssertTrue(app.navigationBars["History"].waitForExistence(timeout: 10))

        let scrollMetrics: [XCTMetric] = [
            XCTOSSignpostMetric.scrollDecelerationMetric,
            XCTCPUMetric(application: app),
            XCTMemoryMetric(application: app),
            XCTClockMetric()
        ]
        let options = XCTMeasureOptions()
        options.iterationCount = 3

        measure(metrics: scrollMetrics, options: options) {
            for _ in 0..<5 {
                app.swipeUp(velocity: .fast)
            }
            for _ in 0..<5 {
                app.swipeDown(velocity: .fast)
            }
        }
    }

    func testNavigationTransitionPerformanceMetrics() throws {
        try requireBombadilEnabled()
        app.terminate()
        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        app.launchEnvironment["UITEST_DISABLE_ANIMATIONS"] = "0"
        app.launchEnvironment["UITEST_SAMPLE_ACTIVITY"] = "huge"
        app.launch()
        waitForMainTab(timeout: 20)

        let navMetrics: [XCTMetric] = [
            XCTOSSignpostMetric.navigationTransitionMetric,
            XCTCPUMetric(application: app),
            XCTClockMetric()
        ]
        let options = XCTMeasureOptions()
        options.iterationCount = 3

        measure(metrics: navMetrics, options: options) {
            tapWhenReady(app.buttons["wallet-settings-button"], timeout: 10)
            XCTAssertTrue(app.navigationBars["Settings"].waitForExistence(timeout: 10))
            app.navigationBars["Settings"].buttons.firstMatch.tap()
            XCTAssertTrue(app.buttons["wallet-settings-button"].waitForExistence(timeout: 10))
        }
    }

    // MARK: - 7. Vault Level 72 & Level 80 Selector + Search Pause/Resume Audit

    func testVaultLevel72And80InteractiveAudit() throws {
        try requireBombadilEnabled()
        app.terminate()
        app.launchEnvironment = [
            "CI_INTEGRATION_TEST": "1",
            "UITEST_DISABLE_ANIMATIONS": "1",
            "SHOW_COMPONENT_CATALOG": "vault-demo"
        ]
        app.launch()

        let runner = BombadilRunner(app: app, runId: "vault_levels_\(deviceTag)", seed: 80, profile: .sampleActivity)
        let level72 = app.buttons["vault-level-72"]
        let level80 = app.buttons["vault-level-80"]
        XCTAssertTrue(level72.waitForExistence(timeout: 15))
        XCTAssertTrue(level80.waitForExistence(timeout: 5))

        var violations: [BombadilViolation] = []
        violations.append(contentsOf: runner.auditCurrentScreen(tag: "intro_l72", alwaysSaveScreenshot: true))

        // Select Level 80
        level80.tap()
        RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.3))
        violations.append(contentsOf: runner.auditCurrentScreen(tag: "intro_l80", alwaysSaveScreenshot: true))

        // Move in at Level 80, wait until protected, open search, pause, resume
        let moveIn = app.buttons["vault-move-in"]
        tapWhenReady(moveIn, timeout: 10)
        let moveOut = app.buttons["vault-move-out"]
        XCTAssertTrue(moveOut.waitForExistence(timeout: 12))
        violations.append(contentsOf: runner.auditCurrentScreen(tag: "protected_l80", alwaysSaveScreenshot: true))

        moveOut.tap()
        let pauseBtn = app.buttons["vault-cancel"]
        XCTAssertTrue(pauseBtn.waitForExistence(timeout: 5))
        RunLoop.current.run(until: Date(timeIntervalSinceNow: 1.0))
        violations.append(contentsOf: runner.auditCurrentScreen(tag: "search_l80_running", alwaysSaveScreenshot: true))

        pauseBtn.tap()
        XCTAssertTrue(moveOut.waitForExistence(timeout: 5))
        violations.append(contentsOf: runner.auditCurrentScreen(tag: "paused_l80", alwaysSaveScreenshot: true))

        for v in violations {
            print("BOMBADIL_VIOLATION [\(v.property)] \(v.summary) :: \(v.details)")
        }
        if !violations.isEmpty {
            XCTFail("Vault Level 72/80 audit found \(violations.count) violation(s)")
        }
    }
}
