import SwiftUI

/// The three tabs, in bar order. The app opens on the wallet.
enum AppTab: String, Hashable, CaseIterable {
    case receive
    case wallet
    case send
}

/// A destination handed to the Send tab from outside it, and whether Back from
/// the keypad returns to the vault instead of the scanner window.
struct IncomingSend: Equatable {
    let request: BitcoinRequest
    var returnsToVault = false
}

// MARK: - Navigation Manager

/// Owns where the app is: the selected tab, History and the vault on the wallet
/// tab, and anything handed to the Send tab from outside it (a `bitcoin:` link,
/// or moving bitcoin into the vault).
@MainActor
final class NavigationManager: ObservableObject {
    @Published var selectedTab: AppTab

    /// History pushed on the wallet tab's stack.
    @Published var showsHistory = false

    /// The vault pushed on the wallet tab's stack.
    @Published var showsVault = false
    /// The quantum account, on SHRINCSnet.
    @Published var showsQuantumAccount = false

    /// A transaction receipt pushed directly from the wallet tab's home screen.
    @Published var selectedTransaction: WalletTransaction?

    /// A destination waiting for the Send tab to pick up. The Send tab shows
    /// it in its To row, and opens the review at once when it names an amount.
    @Published private(set) var incomingRequest: IncomingSend?

    /// A `bitcoin:` link that arrived before the wallet was ready to act on it.
    @Published private(set) var heldDeepLink: String?

    init(selectedTab: AppTab = .wallet) {
        self.selectedTab = selectedTab
    }

    // MARK: Send handoff

    /// Sends a destination to the Send tab now.
    func deliver(_ request: BitcoinRequest, returningToVault: Bool = false) {
        incomingRequest = IncomingSend(request: request, returnsToVault: returningToVault)
        showsHistory = false
        selectedTransaction = nil
        if !returningToVault { showsVault = false }
        selectedTab = .send
    }

    /// The Send tab took the request.
    func consumeIncomingRequest() -> IncomingSend? {
        defer { incomingRequest = nil }
        return incomingRequest
    }

    /// Returns to the wallet tab's home screen.
    func openWallet() {
        if showsHistory || showsVault || selectedTransaction != nil {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                showsHistory = false
                showsVault = false
                selectedTransaction = nil
            }
        }
        selectedTab = .wallet
    }

    /// "View in History" from a payment that could not be confirmed.
    func openHistory() {
        if showsVault { showsVault = false }
        selectedTransaction = nil
        selectedTab = .wallet
        showsHistory = true
    }

    /// Returns to the vault on the wallet tab.
    func openVault() {
        if showsHistory { showsHistory = false }
        selectedTransaction = nil
        if !showsVault {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) { showsVault = true }
        }
        selectedTab = .wallet
    }

    // MARK: Scanning

    /// The wallet tab's scan button. There is one scanner, the Send tab's
    /// block, so the button goes there.
    func openScanner() {
        showsHistory = false
        selectedTransaction = nil
        selectedTab = .send
    }

    /// Drops pending deep links and send handoffs and returns to the Wallet tab
    /// root (called when a wallet is deleted).
    func clearPendingRequests() {
        incomingRequest = nil
        heldDeepLink = nil
        showsHistory = false
        showsVault = false
        selectedTransaction = nil
        selectedTab = .wallet
    }

    // MARK: Deep links

    /// A `bitcoin:` link opened from outside the app. Held until the wallet is
    /// unlocked and ready, then handed to the Send tab.
    func handleDeepLink(url: URL) {
        guard url.scheme?.lowercased() == "bitcoin" else { return }
        heldDeepLink = url.absoluteString
    }

    /// Hands a held link to the Send tab. A link that is not a request for
    /// this network is dropped.
    func deliverHeldDeepLink(network: BitcoinNetwork) {
        guard let link = heldDeepLink else { return }
        heldDeepLink = nil
        if case .success(let request) = BitcoinRequestParser.parse(link, network: network) {
            deliver(request)
        }
    }
}
