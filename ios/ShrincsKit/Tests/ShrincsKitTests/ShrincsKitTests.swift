import Foundation
import XCTest
@testable import ShrincsKit

final class ShrincsKitTests: XCTestCase {
    private var directory: URL!

    override func setUp() {
        super.setUp()
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
        super.tearDown()
    }

    private func account(_ byte: UInt8 = 7) -> ShrincsAccount {
        ShrincsAccount(
            shrincsSeed: Data(repeating: byte, count: 48),
            stateDirectory: directory
        )
    }

    /// The same seeds always make the same P2MR address.
    func testTheAddressFollowsTheSeeds() async throws {
        let first = try await account().describe()
        let again = try await account().describe()
        let other = try await account(9).describe()
        XCTAssertTrue(first.address.hasPrefix("tb1z"))
        XCTAssertEqual(first.address, again.address)
        XCTAssertNotEqual(first.address, other.address)
        XCTAssertTrue(first.descriptor.hasPrefix("mr(pk_mux(shrincs("))
        XCTAssertEqual(first.address, "tb1zg55lwkh35p95j568cwvfy7nuqtccwjm8zpnpzxcan5evv9ava4tqjeu4gu")
    }

    /// A key signs statelessly until it is registered, and registering twice
    /// never resets its counter.
    func testOnlyARegisteredKeyHasACounter() async throws {
        let before = try await account().describe()
        XCTAssertEqual(before.signing.kind, .stateless)
        XCTAssertEqual(before.signing.nextSignatureBytes, 5_777)

        let registered = try await account().register()
        XCTAssertTrue(registered.registered)
        XCTAssertEqual(registered.signing.kind, .stateful)
        XCTAssertEqual(registered.signing.statefulLeft, 65)
        XCTAssertEqual(registered.signing.nextSignatureBytes, 548)

        let again = try await account().register()
        XCTAssertFalse(again.registered)
        XCTAssertEqual(again.signing.used, 0)
    }

    func testAFailureSaysWhy() async {
        do {
            _ = try await account().sync(server: "http://127.0.0.1:1")
            XCTFail("Expected an error")
        } catch let error as ShrincsError {
            XCTAssertTrue(error.message.hasPrefix("server"), error.message)
        } catch {
            XCTFail("Unexpected \(error)")
        }
    }
}
