import XCTest
@testable import felt

/// Where the scan button and a link take the app: both lead to the Send tab.
@MainActor
final class NavigationManagerTests: XCTestCase {
    private let address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

    func testTheAppOpensOnTheWalletTab() {
        XCTAssertEqual(NavigationManager().selectedTab, .wallet)
        XCTAssertEqual(AppTab.allCases, [.receive, .wallet, .send])
    }

    func testTheWalletsScanButtonOpensTheSendTab() {
        let nav = NavigationManager()
        nav.showsHistory = true
        nav.openScanner()
        XCTAssertEqual(nav.selectedTab, .send, "The Send tab's block is the one scanner")
        XCTAssertFalse(nav.showsHistory)
        XCTAssertNil(nav.incomingRequest, "Nothing has been read yet")
    }

    func testBitcoinLinkWaitsUntilItIsDelivered() throws {
        let nav = NavigationManager()
        nav.handleDeepLink(url: try XCTUnwrap(URL(string: "bitcoin:\(address)?amount=0.001")))
        XCTAssertNotNil(nav.heldDeepLink)
        XCTAssertEqual(nav.selectedTab, .wallet, "A link is held until the wallet is unlocked and ready")

        nav.deliverHeldDeepLink(network: .bitcoin)
        XCTAssertNil(nav.heldDeepLink)
        XCTAssertEqual(nav.selectedTab, .send)
        XCTAssertEqual(
            nav.consumeIncomingRequest(),
            IncomingSend(request: BitcoinRequest(address: address, amountSats: 100_000), returnsToVault: false)
        )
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
        XCTAssertFalse(nav.showsVault)
        XCTAssertEqual(nav.selectedTab, .send)
    }

    func testMoveIntoVaultKeepsTheVaultOnTheWalletTabAndMarksReturn() {
        let nav = NavigationManager()
        nav.showsVault = true
        nav.deliver(BitcoinRequest(address: address, amountSats: nil), returningToVault: true)
        XCTAssertTrue(nav.showsVault)
        XCTAssertEqual(nav.selectedTab, .send)
        XCTAssertEqual(
            nav.consumeIncomingRequest(),
            IncomingSend(request: BitcoinRequest(address: address, amountSats: nil), returnsToVault: true)
        )
    }

    func testOpenVaultReturnsToTheVaultOnTheWalletTab() {
        let nav = NavigationManager(selectedTab: .send)
        nav.showsHistory = true
        nav.openVault()
        XCTAssertEqual(nav.selectedTab, .wallet)
        XCTAssertTrue(nav.showsVault)
        XCTAssertFalse(nav.showsHistory)
    }

    func testOpenWalletReturnsToTheWalletHomeScreen() {
        let nav = NavigationManager(selectedTab: .receive)
        nav.showsHistory = true
        nav.showsVault = true
        nav.openWallet()
        XCTAssertEqual(nav.selectedTab, .wallet)
        XCTAssertFalse(nav.showsHistory)
        XCTAssertFalse(nav.showsVault)
    }

    func testResetClearsTabsPushedPagesRequestsAndDeepLinks() throws {
        let nav = NavigationManager(selectedTab: .send)
        nav.deliver(BitcoinRequest(address: address, amountSats: 25_000), returningToVault: true)
        nav.showsHistory = true
        nav.showsVault = true
        nav.handleDeepLink(url: try XCTUnwrap(URL(string: "bitcoin:\(address)")))

        nav.reset()

        XCTAssertEqual(nav.selectedTab, .wallet)
        XCTAssertFalse(nav.showsHistory)
        XCTAssertFalse(nav.showsVault)
        XCTAssertNil(nav.incomingRequest)
        XCTAssertNil(nav.heldDeepLink)
    }
}
