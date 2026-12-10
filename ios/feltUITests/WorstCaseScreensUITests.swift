import XCTest

/// Walks the main screens with made-up data chosen to break them, and saves a
/// screenshot of each. Opt-in: it runs only when the runner names a dataset.
///
///     TEST_RUNNER_FELT_SAMPLE=worst              demo, worst, empty, one or huge
///     TEST_RUNNER_FELT_TEXT_SIZE=AccessibilityXXXL   optional, a content size category name
///     TEST_RUNNER_FELT_SCREENSHOT_DIR=<folder>   where the screenshots go
///
/// `worst` holds every bitcoin there will ever be, a fee far larger than its
/// payment, a single satoshi, the longest kind of address and a missing one.
/// See `CatalogSamples` in the app.
final class WorstCaseScreensUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }
    override var launchesAppAutomatically: Bool { false }

    private var sample: String? { ProcessInfo.processInfo.environment["FELT_SAMPLE"] }
    private var textSize: String? { ProcessInfo.processInfo.environment["FELT_TEXT_SIZE"] }

    func testWalkTheScreens() throws {
        guard let sample, !sample.isEmpty else {
            throw XCTSkip("Set TEST_RUNNER_FELT_SAMPLE to walk the screens with made-up data.")
        }
        app.launchEnvironment["UITEST_SAMPLE_ACTIVITY"] = sample
        if let textSize, !textSize.isEmpty {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategory\(textSize)"]
        }
        if let appearance = ProcessInfo.processInfo.environment["FELT_USE_BITCOIN_SYMBOL"], appearance == "1" {
            app.launchArguments += ["-useBitcoinSymbol", "YES"]
        }
        app.launch()
        waitForMainTab()
        let tag = [sample, textSize].compactMap { $0 }.joined(separator: "-")
        saveScreenshot("\(tag)-1-wallet")

        // History, and the receipt behind each of the first rows.
        let viewAll = app.buttons["wallet-view-all"]
        if viewAll.waitForExistence(timeout: 3) {
            viewAll.tap()
            XCTAssertTrue(app.navigationBars["History"].waitForExistence(timeout: 5))
            saveScreenshot("\(tag)-2-history")
            let rows = app.buttons.matching(
                NSPredicate(format: "label BEGINSWITH 'Bitcoin' OR label BEGINSWITH 'Receiving' OR label BEGINSWITH 'Sent to'")
            )
            for index in 0..<min(rows.count, 5) {
                let row = rows.element(boundBy: index)
                guard row.exists, row.isHittable else { continue }
                row.tap()
                if screen("transaction-detail").waitForExistence(timeout: 5) {
                    saveScreenshot("\(tag)-3-receipt-\(index + 1)")
                    app.swipeDown(velocity: .fast)
                    _ = screen("transaction-detail").waitForNonExistence(timeout: 5)
                }
            }
            app.navigationBars["History"].buttons.firstMatch.tap()
        }

        tapTab("Receive")
        _ = app.buttons["receive-address"].waitForExistence(timeout: 10)
        saveScreenshot("\(tag)-4-receive")

        tapTab("Send")
        _ = app.buttons["send-enter-address"].waitForExistence(timeout: 10)
        saveScreenshot("\(tag)-5-send")
        if app.buttons["send-enter-address"].exists { enterSendAddress() }
        let max = app.buttons["send-max"]
        if max.exists, max.isHittable {
            max.tap()
            saveScreenshot("\(tag)-6-send-max")
        }
    }
}
