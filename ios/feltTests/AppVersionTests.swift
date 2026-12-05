import XCTest
@testable import felt

final class AppVersionTests: XCTestCase {
    func testDisplayStringComesFromMainBundleMetadata() {
        let expected = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String
        XCTAssertNotNil(expected)
        XCTAssertEqual(AppVersion.displayString(), expected)
    }

    func testDisplayStringMatchesMarketingVersionBuildSetting() {
        // The hosted test bundle's main bundle is felt.app, whose
        // CFBundleShortVersionString is generated from MARKETING_VERSION.
        XCTAssertEqual(AppVersion.displayString(), "0.1.0")
    }

    func testDisplayStringFallsBackToNilWhenVersionMissing() {
        XCTAssertNil(AppVersion.displayString(version: nil))
        XCTAssertNil(AppVersion.displayString(version: ""))
    }
}
