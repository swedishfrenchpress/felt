import Combine
import Foundation
import UIKit
import UserNotifications

/// Tells the person when a vault move they left lands. A move says "Move
/// complete" as soon as nothing is left for them to do, but the bitcoin can
/// take a block, or SideSwap hours, to arrive (DESIGN.md, "Move complete").
///
/// Watches both vaults for a move landing: out of the Bitcoin vault into its
/// block, out of the Liquid vault to the end (SideSwap's payout on mainnet),
/// and into either vault. A notification is posted only when felt is not on
/// screen; on screen, the finish says it. While a move is on its way, felt asks
/// iOS for background time to look (`PaymentActivities.scheduleRefresh`).
@MainActor
final class VaultMoveNotifier {
    static let shared = VaultMoveNotifier()

    private var watching: Set<AnyCancellable> = []
    private var lastBitcoinStage: VaultStatus.Stage?
    private var lastLiquidStage: ShrincsVaultState.Stage?
    private var started = false

    func start() {
        guard !started else { return }
        started = true
        VaultManager.shared.$status
            .receive(on: RunLoop.main)
            .sink { [weak self] status in self?.bitcoinVault(status) }
            .store(in: &watching)
        ShrincsVaultController.shared.$state
            .receive(on: RunLoop.main)
            .sink { [weak self] state in self?.liquidVault(state) }
            .store(in: &watching)
    }

    /// A move is on its way: worth waking felt in the background for.
    var hasMoveOnItsWay: Bool {
        if let stage = VaultManager.shared.status?.stage, stage == .movingIn || stage == .movingOut { return true }
        switch ShrincsVaultController.shared.state.stage {
        case .funding, .confirming: return true
        default: return false
        }
    }

    /// Asked once a move reaches its finish with something still on its way,
    /// when the screen says felt will tell them. iOS asks only the first time.
    func requestPermission() {
        Task {
            _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
        }
    }

    // MARK: - Watching

    private func bitcoinVault(_ status: VaultStatus?) {
        let stage = status?.stage
        defer { lastBitcoinStage = stage }
        guard let status, let last = lastBitcoinStage else { return }
        let symbol = SettingsManager.shared.useBitcoinSymbol
        if last == .movingOut, stage == .movedOut {
            post(title: "Back in your wallet",
                 body: "\(AmountFormatter.sats(status.received, useBitcoinSymbol: symbol)) from the quantum vault is in a block.")
        } else if last == .movingIn, stage == .protected {
            post(title: "Locked in the vault",
                 body: "\(AmountFormatter.sats(status.amount, useBitcoinSymbol: symbol)) is behind the quantum vault's lock.")
        }
    }

    private func liquidVault(_ state: ShrincsVaultState) {
        let stage = state.stage
        defer { lastLiquidStage = stage }
        guard let last = lastLiquidStage else { return }
        let symbol = SettingsManager.shared.useBitcoinSymbol
        switch (last, stage) {
        case (.confirming, .confirmed):
            if let payout = state.btcPayoutSats, payout > 0 {
                post(title: "Back in your wallet",
                     body: "SideSwap sent \(AmountFormatter.sats(payout, useBitcoinSymbol: symbol)) from the quantum vault to your Bitcoin wallet.")
            } else {
                post(title: "Back in your wallet",
                     body: "\(AmountFormatter.sats(state.receivedSats, useBitcoinSymbol: symbol)) from the quantum vault is confirmed on \(state.networkLabel).")
            }
        case (.funding, .protected):
            post(title: "Locked in the vault",
                 body: "\(AmountFormatter.sats(state.amountSats, useBitcoinSymbol: symbol)) is held by SHRINCS on \(state.networkLabel).")
        default:
            break
        }
    }

    private func post(title: String, body: String) {
        guard UIApplication.shared.applicationState != .active else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        // Balances hidden: say it landed, not how much.
        content.body = SettingsManager.shared.hideBalances ? "Your vault move has landed." : body
        content.sound = .default
        let request = UNNotificationRequest(identifier: "vault-move-\(UUID().uuidString)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)
    }
}
