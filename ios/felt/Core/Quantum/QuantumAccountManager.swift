import CryptoKit
import Foundation
import ShrincsKit

/// The quantum account on SHRINCSnet: one P2MR address whose coins only a
/// SHRINCS signature (or, until P-521 falls, a P-521 one) can spend. Coins
/// move in with an ordinary payment from the wallet, and out with a payment
/// signed through the SHRINCS leaf.
///
/// The keys come from the wallet's words, so the words bring the account
/// back. The SHRINCS counter does not: it lives on this phone only, and only
/// for words this app made. Words restored here sign the long stateless way,
/// which is always safe.
/// A payment between the wallet and its own quantum account: the wallet's
/// own bitcoin moving, never money received or sent to someone.
enum QuantumMove: String, Codable, Equatable, Sendable {
    /// From the wallet into the account.
    case into
    /// From the account back to the wallet.
    case outOf
}

@MainActor
final class QuantumAccountManager: ObservableObject {
    static let shared = QuantumAccountManager()

    @Published private(set) var address: String?
    @Published private(set) var snapshot: ShrincsSnapshot?
    @Published private(set) var signing: ShrincsSigning?
    @Published private(set) var isRefreshing = false
    @Published private(set) var isSending = false
    @Published private(set) var errorMessage: String?
    /// The last payment out of the account, until the account is left.
    @Published private(set) var lastSent: ShrincsSigned?

    /// The wallet's payments that moved coins into or out of the account,
    /// by txid. Kept across launches, per wallet, so a row never shows as an
    /// ordinary payment before the account has been looked at.
    @Published private(set) var moves: [String: QuantumMove] = [:]

    private weak var wallet: WalletManager?
    private var refreshTask: Task<Void, Never>?
    private let defaults = UserDefaults.standard
    private var movesKey: String?

    func attach(to wallet: WalletManager) {
        self.wallet = wallet
        loadMoves()
    }

    // MARK: - Moves

    /// Whether a wallet payment is a move into or out of the account. A
    /// payment to the account's address is one at once, before any look at
    /// the account; one back is known from the account's own payments.
    func move(for transaction: WalletTransaction) -> QuantumMove? {
        if let known = moves[transaction.id] { return known }
        if transaction.type == .outgoing, let address, transaction.address == address { return .into }
        return nil
    }

    func isMove(_ txid: String) -> Bool { moves[txid] != nil }

    private static func tag(_ mnemonic: String) -> String {
        SHA256.hash(data: Data(("felt quantum moves|" + mnemonic).utf8))
            .prefix(8).map { String(format: "%02x", $0) }.joined()
    }

    private func loadMoves() {
        guard let mnemonic = wallet?.mnemonic else { return }
        let key = "quantum.moves.v1.\(Self.tag(mnemonic))"
        guard key != movesKey else { return }
        movesKey = key
        let stored = defaults.data(forKey: key)
            .flatMap { try? JSONDecoder().decode([String: QuantumMove].self, from: $0) } ?? [:]
        if moves != stored { moves = stored }
    }

    private func note(_ new: [String: QuantumMove]) {
        loadMoves()
        let merged = moves.merging(new) { _, latest in latest }
        guard merged != moves, let movesKey else { return }
        moves = merged
        if let data = try? JSONEncoder().encode(merged) { defaults.set(data, forKey: movesKey) }
    }

    // MARK: - Keys

    /// The account's keys, from the wallet's words. Version 1; never change
    /// it, or the words stop bringing the account back.
    nonisolated static func account(mnemonic: String) -> ShrincsAccount {
        func derive(_ info: String, count: Int) -> Data {
            HKDF<SHA256>.deriveKey(
                inputKeyMaterial: SymmetricKey(data: Data(mnemonic.utf8)),
                salt: Data("felt shrincsnet account v1".utf8),
                info: Data(info.utf8),
                outputByteCount: count
            ).withUnsafeBytes { Data($0) }
        }
        return ShrincsAccount(
            shrincsSeed: derive("shrincs", count: 48),
            p521Seed: derive("p521", count: 32),
            stateDirectory: stateDirectory
        )
    }

    /// Where the SHRINCS counters live: Application Support, kept out of
    /// iCloud and computer backups, and so out of a new phone set up from
    /// one. A copied counter could sign twice with the same one-time key.
    nonisolated static var stateDirectory: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        var directory = base.appendingPathComponent("shrincs-state", isDirectory: true)
        try? FileManager.default.createDirectory(
            at: directory,
            withIntermediateDirectories: true,
            attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
        )
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? directory.setResourceValues(values)
        return directory
    }

    /// New words were just made in this app: the account's SHRINCS key has
    /// never signed anywhere, so it may start counting. Called once, at
    /// creation, on every network: the key is the same whichever network the
    /// wallet is on when it first moves coins in.
    nonisolated static func registerFreshWords(_ mnemonic: String) async {
        do {
            try await account(mnemonic: mnemonic).register()
        } catch {
            AppLogger.wallet.error("[quantum] could not start the SHRINCS counter: \(error.localizedDescription)")
        }
    }

    // MARK: - Reading

    private var account: ShrincsAccount? {
        guard let wallet, wallet.network == .shrincsnet, let mnemonic = wallet.mnemonic else { return nil }
        return Self.account(mnemonic: mnemonic)
    }

    /// The address at once, then what the server says.
    func refresh() async {
        guard let account, let wallet else { return }
        if address == nil, let described = try? await account.describe() {
            address = described.address
            signing = described.signing
        }
        guard !isRefreshing else { return }
        isRefreshing = true
        defer { isRefreshing = false }
        do {
            let snapshot = try await account.sync(server: wallet.serverURL)
            self.snapshot = snapshot
            note(Dictionary(snapshot.payments.map { ($0.txid, $0.net >= 0 ? QuantumMove.into : .outOf) },
                            uniquingKeysWith: { first, _ in first }))
            address = snapshot.address
            signing = snapshot.signing
            errorMessage = nil
        } catch {
            errorMessage = "Couldn't reach SHRINCSnet. felt tries again in a moment."
            AppLogger.network.notice("[quantum] sync failed: \(error.localizedDescription)")
        }
    }

    /// Looks again every 20 seconds while the account is on screen.
    func startWatching() {
        refreshTask?.cancel()
        refreshTask = Task { [weak self] in
            while !Task.isCancelled {
                await self?.refresh()
                try? await Task.sleep(for: .seconds(20))
            }
        }
    }

    func stopWatching() {
        refreshTask?.cancel()
        refreshTask = nil
        lastSent = nil
    }

    func clearError() { errorMessage = nil }

    /// The wallet was deleted, replaced or moved off SHRINCSnet.
    func forget() {
        stopWatching()
        movesKey = nil
        moves = [:]
        address = nil
        snapshot = nil
        signing = nil
        errorMessage = nil
    }

    // MARK: - Spending

    /// Everything in the account, back to the wallet's own receive address.
    func moveBack() async {
        guard let wallet else { return }
        await wallet.loadReceiveAddress()
        guard let destination = wallet.receiveAddress?.address else {
            errorMessage = "Couldn't get an address from your wallet."
            return
        }
        await send(to: destination, sats: nil)
    }

    /// Signs a payment through the SHRINCS leaf and broadcasts it. `sats` nil
    /// sends everything, less the fee.
    func send(to destination: String, sats: UInt64?) async {
        guard let account, let wallet, !isSending else { return }
        isSending = true
        defer { isSending = false }
        errorMessage = nil
        let rate = (try? await wallet.loadFeeRates())?.normal ?? 1
        do {
            let signed = try await account.sign(
                to: destination, sats: sats, satPerVb: max(1, rate), server: wallet.serverURL
            )
            signing = signed.signing
            switch await ShrincsnetBroadcaster.shared.send(signed.raw) {
            case .accepted:
                lastSent = signed
                note([signed.txid: .outOf])
                HapticFeedback.notification(.success)
            case .rejected(let reason):
                errorMessage = "SHRINCSnet refused the payment."
                AppLogger.network.error("[quantum] rejected: \(reason)")
            case .unknown:
                // It may have arrived: the next look at the account says.
                lastSent = signed
                note([signed.txid: .outOf])
                errorMessage = "Couldn't confirm that SHRINCSnet has the payment. It may still arrive."
            }
        } catch {
            errorMessage = Self.message(for: error)
        }
        await refresh()
    }

    static func message(for error: Error) -> String {
        let text = (error as? ShrincsError)?.message ?? error.localizedDescription
        if text.contains("InsufficientFunds") || text.contains("Insufficient") {
            return "Not enough in the account to cover the payment and its fee."
        }
        if text.hasPrefix("server") { return "Couldn't reach SHRINCSnet. Try again in a moment." }
        if text.contains("another network") { return "This address is for another network." }
        return "Couldn't send: \(text)"
    }
}
