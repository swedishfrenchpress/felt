import XCTest

/// Shared base for all felt UI tests.
///
/// Provides a pre-launched XCUIApplication and the common wallet helpers so
/// individual test files don't duplicate setUp/tearDown or the onboarding
/// walk-through. Every launch is offline and deterministic: the wallet never
/// talks to a server, animations are off, and the price is fixed.
class UITestBase: XCTestCase {
    enum LaunchMode {
        /// A clean install: onboarding shows.
        case emptyWallet
        /// Onboarding is skipped with the test seed's wallet.
        case seededWallet
    }

    var app: XCUIApplication!
    var launchMode: LaunchMode { .emptyWallet }
    // Tests that configure their first launch can opt out of an unused launch.
    var launchesAppAutomatically: Bool { true }

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchEnvironment = launchEnvironment(for: launchMode)
        app.launchArguments = [
            "-AppleLanguages", "(en)",
            "-AppleLocale", "en_US",
        ]
        if launchesAppAutomatically {
            app.launch()
        } else {
            // Do not reuse a process left behind by an interrupted prior test.
            app.terminate()
        }
    }

    override func tearDownWithError() throws {
        app?.terminate()
        app = nil
    }

    func launchEnvironment(for mode: LaunchMode) -> [String: String] {
        var environment = [
            "CI_INTEGRATION_TEST": "1",
            "RESET_WALLET": "1",
            "UITEST_DISABLE_ANIMATIONS": "1",
        ]

        switch mode {
        case .emptyWallet:
            break
        case .seededWallet:
            environment["UITEST_SEED_WALLET"] = "1"
        }

        return environment
    }

    // MARK: - Onboarding helpers

    /// Relaunch the existing wallet. Setup flags must never erase or reseed
    /// state when a test is checking persistence.
    func relaunchPreservingWallet() {
        app.terminate()
        for key in ["RESET_WALLET", "UITEST_SEED_WALLET"] {
            app.launchEnvironment.removeValue(forKey: key)
        }
        app.launch()
        waitForMainTab()
    }

    /// Full onboarding: welcome, create wallet, acknowledge the seed, and
    /// wait for the tab bar.
    func createWallet() {
        let create = app.buttons["onboarding-create-wallet"]
        tapWhenReady(create, timeout: 30)

        let ack = app.buttons["onboarding-ack-seed"]
        tapWhenReady(ack, timeout: 15)

        let saved = app.buttons["onboarding-saved-seed"]
        tapWhenReady(saved)

        waitForMainTab()
    }

    /// Saves a screenshot to the folder named by `FELT_SCREENSHOT_DIR` in the
    /// test runner's environment (pass it to xcodebuild as
    /// `TEST_RUNNER_FELT_SCREENSHOT_DIR`). Without it, nothing is written.
    /// Closes a content-fit sheet the way a person does: drags its grabber
    /// down. felt's sheets have no close button.
    func dismissSheet() {
        let grabber = app.buttons["Sheet Grabber"]
        XCTAssertTrue(grabber.waitUntilEnabledAndHittable(timeout: 10))
        grabber.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)))
    }

    func saveScreenshot(_ name: String) {
        guard let directory = ProcessInfo.processInfo.environment["FELT_SCREENSHOT_DIR"],
              !directory.isEmpty else { return }
        let url = URL(fileURLWithPath: directory).appendingPathComponent("\(name).png")
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: url)
    }

    func waitForMainTab(timeout: TimeInterval = 20) {
        XCTAssertTrue(
            tabButton("Wallet", timeout: timeout).exists,
            "Main wallet tab bar should appear"
        )
    }

    @discardableResult
    func mainTabBar(
        timeout: TimeInterval = 20,
        file: StaticString = #filePath,
        line: UInt = #line
    ) -> XCUIElement {
        let tabBar = app.tabBars.firstMatch
        XCTAssertTrue(
            tabBar.waitForExistence(timeout: timeout),
            "Main tab bar should appear",
            file: file,
            line: line
        )
        return tabBar
    }

    @discardableResult
    func tabButton(
        _ title: String,
        timeout: TimeInterval = 20,
        file: StaticString = #filePath,
        line: UInt = #line
    ) -> XCUIElement {
        let button = app.tabBars.firstMatch.buttons[title].firstMatch
        XCTAssertTrue(
            button.waitForExistence(timeout: timeout),
            "\(title) tab should appear",
            file: file,
            line: line
        )
        return button
    }

    func waitForSelectedTab(
        _ title: String,
        timeout: TimeInterval = 5,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        let button = tabButton(title, timeout: timeout, file: file, line: line)
        waitForSelectedTab(button, title: title, timeout: timeout, file: file, line: line)
    }

    private func waitForSelectedTab(
        _ button: XCUIElement,
        title: String,
        timeout: TimeInterval,
        file: StaticString,
        line: UInt
    ) {
        let selected = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "isSelected == true"),
            object: button
        )
        let result = XCTWaiter.wait(for: [selected], timeout: timeout)
        XCTAssertEqual(
            result,
            .completed,
            "\(title) tab should become selected",
            file: file,
            line: line
        )
    }

    func tapTab(
        _ title: String,
        timeout: TimeInterval = 5,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        let button = tabButton(title, timeout: timeout, file: file, line: line)
        tapWhenReady(button, timeout: timeout, file: file, line: line)
        waitForSelectedTab(button, title: title, timeout: timeout, file: file, line: line)
    }

    /// Gives the Send tab an address by typing it: the one way a test can,
    /// with no camera and no clipboard. Leaves the tab on the amount.
    func enterSendAddress(
        _ address: String = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq",
        file: StaticString = #filePath, line: UInt = #line
    ) {
        tapWhenReady(app.buttons["send-enter-address"], timeout: 10)
        let field = app.textFields["send-to-field"]
        XCTAssertTrue(field.waitForExistence(timeout: 5), file: file, line: line)
        focusTextField(field)
        field.typeText(address)
        XCTAssertTrue(
            app.buttons["send-continue"].waitForExistence(timeout: 10),
            "A finished address closes the sheet and the amount comes next", file: file, line: line
        )
    }

    func screen(_ identifier: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: identifier).firstMatch
    }

    func scrollToButton(
        _ button: XCUIElement,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        let scrollView = app.scrollViews.firstMatch
        XCTAssertTrue(scrollView.waitForExistence(timeout: 5), file: file, line: line)
        for attempt in 0...10 {
            // XCTest can report a SwiftUI button as hittable below the viewport.
            // Require its whole frame to be visible before trusting a tap.
            let viewport = scrollView.frame.intersection(app.frame)
            if button.exists && viewport.contains(button.frame) && button.isHittable {
                return
            }
            if attempt < 10 { scrollView.swipeUp() }
        }
        XCTFail("Button must be visible inside the scroll view: \(button.label)", file: file, line: line)
    }

    /// A field can be hittable before an insertion transition finishes assigning focus.
    func focusTextField(_ field: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        tapWhenReady(field, file: file, line: line)
        if !app.keyboards.element.waitForExistence(timeout: 2) {
            tapWhenReady(field, file: file, line: line)
        }
        XCTAssertTrue(
            app.keyboards.element.waitForExistence(timeout: 10),
            "Tapping the text field should raise the keyboard", file: file, line: line
        )
    }

    func tapWhenReady(
        _ element: XCUIElement,
        timeout: TimeInterval = 5,
        message: String = "Element should be enabled and tappable",
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        let ready = element.waitUntilEnabledAndHittable(timeout: timeout)
        if !ready {
            let screenshot = XCTAttachment(screenshot: app.screenshot())
            screenshot.lifetime = .keepAlways
            add(screenshot)
            let hierarchy = XCTAttachment(string: app.debugDescription)
            hierarchy.lifetime = .keepAlways
            add(hierarchy)
        }
        XCTAssertTrue(
            ready,
            message,
            file: file,
            line: line
        )
        element.tap()
    }
}

extension XCUIElement {
    func waitUntilEnabledAndHittable(timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)

        while Date() < deadline {
            if exists && isEnabled && isHittable {
                return true
            }

            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.1))
        }

        return exists && isEnabled && isHittable
    }

    /// Polls `isEnabled` until it matches, for controls whose state follows
    /// async work (a settling balance) rather than the tap just before it.
    func waitUntilEnabled(_ enabled: Bool, timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)

        while Date() < deadline {
            if exists && isEnabled == enabled {
                return true
            }

            RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.1))
        }

        return exists && isEnabled == enabled
    }
}
