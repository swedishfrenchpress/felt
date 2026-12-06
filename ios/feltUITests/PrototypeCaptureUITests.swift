import XCTest

/// PROTOTYPE. Flips through the empty-state variants and saves a picture of
/// each screen. Delete with `Views/Debug/Prototypes` once a direction is chosen.
final class PrototypeCaptureUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }

    func testEveryVariantShowsBothScreens() {
        waitForMainTab()
        tapWhenReady(app.buttons["wallet-settings-button"])
        let row = app.buttons["settings-prototype"]
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        scrollToButton(row)
        tapWhenReady(row)

        for name in ["Family", "Zero", "Path"] {
            let item = app.buttons[name]
            XCTAssertTrue(item.waitForExistence(timeout: 10), "\(name) is in the picker")
            item.tap()
            let entry = app.buttons["proto-vault-entry"]
            XCTAssertTrue(entry.waitForExistence(timeout: 5), "\(name) has a way to the vault")
            saveScreenshot("proto-\(name.lowercased())-1-wallet")
            entry.tap()
            XCTAssertTrue(app.buttons["proto-receive"].waitForExistence(timeout: 5), "\(name)'s vault offers Receive")
            saveScreenshot("proto-\(name.lowercased())-2-vault")
            tapWhenReady(app.buttons["proto-back"])
        }
    }
}
