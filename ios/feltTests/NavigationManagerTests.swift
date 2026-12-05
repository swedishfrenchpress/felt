import XCTest
@testable import felt

/// Where a scan or a link takes the app: a Bitcoin address or `bitcoin:`
/// request goes to the Send tab, and anything else is refused in place.
@MainActor
final class NavigationManagerTests: XCTestCase {
    private let address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

    func testTheAppOpensOnTheWalletTab() {
        XCTAssertEqual(NavigationManager().selectedTab, .wallet)
        XCTAssertEqual(AppTab.allCases, [.receive, .wallet, .send])
    }

    func testScannedAddressGoesToSendOnceTheScannerHasClosed() {
        let nav = NavigationManager()
        XCTAssertEqual(nav.handleScannedPayload(address, network: .bitcoin), .accept)

        // Nothing moves while the scanner is still on screen.
        XCTAssertEqual(nav.selectedTab, .wallet)
        XCTAssertNil(nav.incomingRequest)

        nav.scannerDidDismiss()
        XCTAssertEqual(nav.selectedTab, .send)
        XCTAssertEqual(nav.consumeIncomingRequest(), BitcoinRequest(address: address, amountSats: nil))
        XCTAssertNil(nav.incomingRequest, "A handed-over request is taken once")
    }

    func testScannedRequestCarriesItsAmount() {
        let nav = NavigationManager()
        XCTAssertEqual(
            nav.handleScannedPayload("bitcoin:\(address)?amount=0.00021", network: .bitcoin),
            .accept
        )
        nav.scannerDidDismiss()
        XCTAssertEqual(nav.consumeIncomingRequest(), BitcoinRequest(address: address, amountSats: 21_000))
    }

    func testAnythingElseIsRefusedWithoutLeavingTheScanner() {
        let nav = NavigationManager()
        for payload in [
            "lnbc2500u1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq",
            "cashuAeyJ0b2tlbiI6W3sicHJvb2ZzIjpbXX1dfQ",
            "https://mempool.space",
        ] {
            XCTAssertEqual(
                nav.handleScannedPayload(payload, network: .bitcoin),
                .reject(message: "Not a Bitcoin address"),
                payload
            )
        }
        nav.scannerDidDismiss()
        XCTAssertEqual(nav.selectedTab, .wallet)
        XCTAssertNil(nav.incomingRequest)
    }

    func testAddressForAnotherNetworkIsRefused() {
        let nav = NavigationManager()
        XCTAssertEqual(
            nav.handleScannedPayload(address, network: .signet),
            .reject(message: "This address is for a different Bitcoin network")
        )
    }

    func testBitcoinLinkWaitsUntilItIsDelivered() throws {
        let nav = NavigationManager()
        nav.handleDeepLink(url: try XCTUnwrap(URL(string: "bitcoin:\(address)?amount=0.001")))
        XCTAssertNotNil(nav.heldDeepLink)
        XCTAssertEqual(nav.selectedTab, .wallet, "A link is held until the wallet is unlocked and ready")

        nav.deliverHeldDeepLink(network: .bitcoin)
        XCTAssertNil(nav.heldDeepLink)
        XCTAssertEqual(nav.selectedTab, .send)
        XCTAssertEqual(nav.consumeIncomingRequest(), BitcoinRequest(address: address, amountSats: 100_000))
    }

    func testOtherLinksAreIgnored() throws {
        let nav = NavigationManager()
        nav.handleDeepLink(url: try XCTUnwrap(URL(string: "cashu:cashuAexample")))
        nav.handleDeepLink(url: try XCTUnwrap(URL(string: "lightning:lnbc1example")))
        XCTAssertNil(nav.heldDeepLink)
    }

    func testLinkForAnotherNetworkIsDropped() throws {
        let nav = NavigationManager()
        nav.handleDeepLink(url: try XCTUnwrap(URL(string: "bitcoin:\(address)")))
        nav.deliverHeldDeepLink(network: .regtest)
        XCTAssertNil(nav.heldDeepLink)
        XCTAssertEqual(nav.selectedTab, .wallet)
        XCTAssertNil(nav.incomingRequest)
    }

    func testViewInHistoryOpensHistoryOnTheWalletTab() {
        let nav = NavigationManager(selectedTab: .send)
        nav.openHistory()
        XCTAssertEqual(nav.selectedTab, .wallet)
        XCTAssertTrue(nav.showsHistory)
    }

    func testDeliveringARequestLeavesHistory() {
        let nav = NavigationManager()
        nav.showsHistory = true
        nav.deliver(BitcoinRequest(address: address, amountSats: nil))
        XCTAssertFalse(nav.showsHistory)
        XCTAssertEqual(nav.selectedTab, .send)
    }
}
