import XCTest
@testable import felt

final class AppVersionTests: XCTestCase {
    func testDisplayStringComesFromMainBundleMetadata() {
        let expected = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String
        XCTAssertNotNil(expected)
        XCTAssertEqual(AppVersion.displayString(), expected)
    }

    /// The hosted test bundle's main bundle is felt.app, whose
    /// CFBundleShortVersionString is generated from MARKETING_VERSION. The
    /// expected value is read from project.yml, so a version bump needs no
    /// change here.
    func testDisplayStringMatchesMarketingVersionBuildSetting() throws {
        let project = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()   // feltTests
            .deletingLastPathComponent()   // ios
            .appendingPathComponent("project.yml")
            .resolvingSymlinksInPath()
        try XCTSkipUnless(
            FileManager.default.fileExists(atPath: project.path),
            "Source tree not readable from the test host"
        )

        let yaml = try String(contentsOf: project, encoding: .utf8)
        let line = try XCTUnwrap(
            yaml.split(separator: "\n").first { $0.contains("MARKETING_VERSION:") },
            "project.yml has no MARKETING_VERSION"
        )
        let version = line
            .split(separator: ":", maxSplits: 1)[1]
            .trimmingCharacters(in: CharacterSet(charactersIn: " \""))

        XCTAssertEqual(AppVersion.displayString(), version)
    }

    func testDisplayStringFallsBackToNilWhenVersionMissing() {
        XCTAssertNil(AppVersion.displayString(version: nil))
        XCTAssertNil(AppVersion.displayString(version: ""))
    }
}
