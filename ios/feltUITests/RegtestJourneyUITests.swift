import XCTest

/// A real payment on the local regtest network (`dev/regtest`): the wallet
/// finds its coins, builds a payment at Regtest's fixed fee rates, sends it to
/// the server and shows it at once.
///
/// It needs a seed that holds confirmed coins there and an address to pay, so
/// it is skipped unless both are given to the test runner:
///
///     TEST_RUNNER_FELT_REGTEST_SEED="twelve words …" \
///     TEST_RUNNER_FELT_REGTEST_SEND_TO=bcrt1q… \
///     xcodebuild … -only-testing:feltUITests/RegtestJourneyUITests test
///
/// `FELT_REGTEST_SERVER` names another Esplora server than
/// `http://localhost:3000`. Nothing here mines a block: the payment stays
/// pending until one is mined.
final class RegtestJourneyUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }
    override var launchesAppAutomatically: Bool { false }

    func testCoinsOnRegtestCanBeSent() throws {
        let runner = ProcessInfo.processInfo.environment
        guard let seed = runner["FELT_REGTEST_SEED"], !seed.isEmpty,
              let destination = runner["FELT_REGTEST_SEND_TO"], !destination.isEmpty else {
            throw XCTSkip("Needs a funded seed and an address on the local regtest network")
        }

        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        app.launchEnvironment["UITEST_SEED_MNEMONIC"] = seed
        app.launchEnvironment["UITEST_NETWORK"] = "regtest"
        app.launchEnvironment["UITEST_SERVER_URL"] = runner["FELT_REGTEST_SERVER"] ?? "http://localhost:3000"
        app.launchEnvironment["UITEST_SEED_SCAN"] = "1"
        app.launchEnvironment["UITEST_LIVE_SYNC"] = "1"
        app.launch()
        waitForMainTab()

        // The scan a restored wallet owes finds its coins.
        let received = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bitcoin received'")).firstMatch
        XCTAssertTrue(received.waitForExistence(timeout: 60), "The wallet should find its confirmed coins")
        saveScreenshot("90-regtest-wallet")

        tapTab("Send")
        XCTAssertTrue(app.buttons["send-max"].waitForExistence(timeout: 10))
        for key in ["1", "0", "0", "0", "0"] { tapWhenReady(app.buttons[key]) }
        tapWhenReady(app.buttons["send-continue"])
        let field = app.textFields["send-to-field"]
        focusTextField(field)
        field.typeText(destination)

        // Regtest has no fee estimates, so the review is built at fixed rates.
        let commit = app.buttons["send-commit"]
        XCTAssertTrue(commit.waitForExistence(timeout: 30), "The review should show a payment ready to send")
        XCTAssertTrue(screen("send-review-fee").exists)
        saveScreenshot("91-regtest-review")
        tapWhenReady(commit, timeout: 10)

        XCTAssertTrue(app.staticTexts["Bitcoin sent"].waitForExistence(timeout: 60), "The server should accept the payment")
        saveScreenshot("92-regtest-sent")
        tapWhenReady(app.buttons["payment-status-done"], timeout: 10)

        // Done returns to the wallet, where the payment is already a row.
        let sent = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bitcoin sent'")).firstMatch
        XCTAssertTrue(sent.waitForExistence(timeout: 10), "The payment should be in the wallet at once")
        saveScreenshot("93-regtest-wallet-after-send")
    }
}
