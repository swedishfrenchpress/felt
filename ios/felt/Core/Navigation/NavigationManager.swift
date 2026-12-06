import SwiftUI

/// The three tabs, in bar order. The app opens on the wallet.
enum AppTab: String, Hashable, CaseIterable {
    case receive
    case wallet
    case send
}

/// The scanner's verdict on a payload: take it and close, or say why not and
/// keep scanning.
enum ScanIntake: Equatable {
    case accept
    case reject(message: String)
}

// MARK: - Navigation Manager

/// Owns where the app is: the selected tab, History on the wallet tab, and
/// anything handed to the Send tab from outside it (a scan from the wallet
/// tab, a `bitcoin:` link).
@MainActor
final class NavigationManager: ObservableObject {
    @Published var selectedTab: AppTab

    /// History pushed on the wallet tab's stack.
    @Published var showsHistory = false

    /// A destination waiting for the Send tab to pick up. The Send tab shows
    /// it in its To row, and opens the review at once when it names an amount.
    @Published private(set) var incomingRequest: BitcoinRequest?

    /// A scan accepted on the wallet tab, held until its scanner has closed.
    private var parkedRequest: BitcoinRequest?

    /// A `bitcoin:` link that arrived before the wallet was ready to act on it.
    @Published private(set) var heldDeepLink: String?

    init(selectedTab: AppTab = .wallet) {
        self.selectedTab = selectedTab
    }

    // MARK: Send handoff

    /// Sends a destination to the Send tab now.
    func deliver(_ request: BitcoinRequest) {
        incomingRequest = request
        showsHistory = false
        selectedTab = .send
    }

    /// The Send tab took the request.
    func consumeIncomingRequest() -> BitcoinRequest? {
        defer { incomingRequest = nil }
        return incomingRequest
    }

    /// "View in History" from a payment that could not be confirmed.
    func openHistory() {
        selectedTab = .wallet
        showsHistory = true
    }

    // MARK: Scanning

    /// A scan on the wallet tab. A Bitcoin address or `bitcoin:` request is
    /// taken and goes to the Send tab once the scanner has closed; anything
    /// else is refused in place.
    func handleScannedPayload(_ content: String, network: BitcoinNetwork) -> ScanIntake {
        switch BitcoinRequestParser.parse(content, network: network) {
        case .success(let request):
            parkedRequest = request
            return .accept
        case .failure(let error):
            return .reject(message: error.message)
        }
    }

    /// Wire to the wallet tab scanner's `onDismiss`: a sheet must be gone
    /// before the Send tab presents its own.
    func scannerDidDismiss() {
        guard let request = parkedRequest else { return }
        parkedRequest = nil
        deliver(request)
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
