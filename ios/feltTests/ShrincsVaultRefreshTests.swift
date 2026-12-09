import XCTest
@testable import felt

/// A look at the Liquid vault is asked for by screens, and a screen's task is
/// cancelled when the screen goes (the Wallet tab's, when the vault is pushed
/// over it). The look itself belongs to the vault, which every screen shares,
/// so it finishes anyway: a vault being read for the first time is never left
/// preparing until someone pulls to refresh.
@MainActor
final class ShrincsVaultRefreshTests: XCTestCase {
    func testALookAskedForByACancelledTaskStillFinishes() async {
        var preparing = ShrincsVaultState.loadingInitial
        preparing.network = .testnet
        preparing.address = "tex1pqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq"
        let controller = ShrincsVaultController(initial: preparing)

        let asker = Task { await controller.refresh() }
        asker.cancel()
        await asker.value

        // Whatever Esplora answered, or if it could not be reached, the
        // vault has stopped preparing.
        XCTAssertNotEqual(controller.state.stage, .loading)
    }
}
