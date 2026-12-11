import XCTest
@testable import felt

final class RemovedVaultDataTests: XCTestCase {
    func testClearsOnlyTheRemovedVaultsKeys() throws {
        let suite = "RemovedVaultDataTests"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set(12, forKey: "shrincs.nextLeaf.mainnet.abc")
        defaults.set(Data([1]), forKey: "shrincs.moveTimelines")
        defaults.set("pqsb", forKey: "vault.selectedRail")
        defaults.set(true, forKey: "vault.nerdMode")

        RemovedVaultData.clear(from: defaults)

        XCTAssertNil(defaults.object(forKey: "shrincs.nextLeaf.mainnet.abc"))
        XCTAssertNil(defaults.object(forKey: "shrincs.moveTimelines"))
        XCTAssertNil(defaults.object(forKey: "vault.selectedRail"))
        XCTAssertTrue(defaults.bool(forKey: "vault.nerdMode"))
    }
}
