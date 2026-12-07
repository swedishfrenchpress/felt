import XCTest
@testable import ShrincsKit

final class ShrincsKitTests: XCTestCase {
    func testDeriveVaultInfoDeterministic() throws {
        let seed = ShrincsEngine.deriveSeed(from: Data("felt-test-seed".utf8))
        XCTAssertEqual(seed.count, 48)
        let info1 = try ShrincsEngine.vaultInfo(seed: seed, network: .testnet)
        let info2 = try ShrincsEngine.vaultInfo(seed: seed, network: .testnet)
        XCTAssertEqual(info1, info2)
        XCTAssertTrue(info1.address.hasPrefix("tex1p"), "Unexpected address: \(info1.address)")
        XCTAssertEqual(info1.cmr.count, 64)
    }
}
