import Combine
import Foundation
import UIKit
import UserNotifications

/// Tells the person when a vault move they left lands. A move says "Move
/// complete" as soon as nothing is left for them to do, while the payment
/// still waits for its block (DESIGN.md, "Move complete").
///
/// Watches the vault for a move landing: out of the vault into its block, and
/// into the vault. A notification is posted only when felt is not on screen;
/// on screen, the finish says it. While a move is on its way, felt asks iOS
/// for background time to look (`PaymentActivities.scheduleRefresh`).
@MainActor
final class VaultMoveNotifier {
    static let shared = VaultMoveNotifier()

    private var watching: Set<AnyCancellable> = []
    private var lastBitcoinStage: VaultStatus.Stage?
    private var started = false

    func start() {
        guard !started else { return }
        started = true
        VaultManager.shared.$status
            .receive(on: RunLoop.main)
            .sink { [weak self] status in self?.bitcoinVault(status) }
            .store(in: &watching)
    }

    /// A move is on its way: worth waking felt in the background for.
    var hasMoveOnItsWay: Bool {
        if let stage = VaultManager.shared.status?.stage, stage == .movingIn || stage == .movingOut { return true }
        return false
    }

    /// Asked once a move reaches its finish with something still on its way,
    /// when the screen says felt will tell them. iOS asks only the first time.
    func requestPermission() {
        guard SettingsManager.shared.notificationsEnabled else { return }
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

    private func post(title: String, body: String) {
        guard UIApplication.shared.applicationState != .active,
              SettingsManager.shared.notificationsEnabled else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        // Balances hidden: say it landed, not how much.
        content.body = SettingsManager.shared.hideBalances ? "Your vault move has landed." : body
        content.sound = .default
        let request = UNNotificationRequest(identifier: "vault-move-\(UUID().uuidString)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)
    }
}
