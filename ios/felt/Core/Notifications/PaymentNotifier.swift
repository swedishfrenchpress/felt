import BackgroundTasks
import Foundation
import UIKit
import UserNotifications

/// Tells the person about a payment with one notification: when it is on its
/// way, and again, in its place, when it is in a block. "On its way" waits
/// until the person leaves felt, since the screen already says it; it drops
/// in as a banner as they go, and "in a block" replaces it later. A payment sent, a
/// payment coming in, and a move into or out of the vault each have their own
/// words (`PaymentNotificationText`).
///
/// felt has no server of its own, so nothing is pushed: the wallet asks its
/// Esplora server, as it always does, while the app is open and when iOS gives
/// it background time. Nothing about the payment goes anywhere new.
@MainActor
final class PaymentNotifier: NSObject {
    static let shared = PaymentNotifier()

    /// The background refresh that looks for a block while a payment waits.
    nonisolated static let refreshTaskID = "com.swedishfrenchpress.felt.payment-refresh"

    /// A payment waiting for its block.
    private struct Waiting: Codable {
        var kind: PaymentNotificationText.Kind
        var amount: UInt64
        var address: String?
        var since: Date
        /// "On its way" has been posted.
        var told: Bool?
        /// The network it was made on. Nil for one kept by an earlier build.
        var network: String?
    }

    /// The network the open wallet is on, kept up by `WalletManager`. A
    /// payment waiting on another network is not told as on its way: the
    /// wallet on screen is not the one it left. It is still told once it is
    /// in a block, when its own network is looked at again.
    var network: String?

    private static let waitingKey = "paymentNotifier.waiting"

    /// Kept on disk, so a payment sent before felt was closed is still told
    /// when a background look finds it in a block.
    private var waiting: [String: Waiting] {
        didSet {
            if let data = try? JSONEncoder().encode(waiting) {
                UserDefaults.standard.set(data, forKey: Self.waitingKey)
            }
        }
    }

    /// Notifications on their way to iOS, so a background sync can wait for
    /// them before it tells iOS it is done.
    private var posting: [Task<Void, Never>] = []

    override private init() {
        waiting = UserDefaults.standard.data(forKey: Self.waitingKey)
            .flatMap { try? JSONDecoder().decode([String: Waiting].self, from: $0) } ?? [:]
        super.init()
    }

    /// Notifications are for the real wallet, when the person has them on in
    /// Settings, and never for a UI test's.
    private var isEnabled: Bool {
        !IntegrationTestConfig.isEnabled && SettingsManager.shared.notificationsEnabled
    }

    /// Decides how a notification shows while felt is open. Must be set
    /// before the app finishes launching.
    func start() {
        UNUserNotificationCenter.current().delegate = self
    }

    // MARK: - On its way

    /// A payment this wallet just sent, once the server has it. A payment to
    /// one of the wallet's vaults is a move into it.
    func paymentSent(txid: String, amount: UInt64, address: String) {
        let kind: PaymentNotificationText.Kind = VaultManager.shared.isNamedVault(address) ? .intoVault : .sent
        let short = kind == .sent ? OpaqueString.middleTruncated(address) : nil
        startWaiting(txid: txid, Waiting(kind: kind, amount: amount, address: short, since: Date()), askFirst: true)
    }

    /// A move out of the vault, once the server has it. `amount` is what
    /// comes back, after the fee.
    func vaultMoveSent(txid: String, amount: UInt64) {
        startWaiting(txid: txid, Waiting(kind: .outOfVault, amount: amount, since: Date()), askFirst: true)
    }

    /// Starts waiting on a payment. With felt open, "on its way" is kept
    /// for when the person leaves (`appDidLeave`); otherwise it is posted now.
    private func startWaiting(txid: String, _ payment: Waiting, askFirst: Bool) {
        guard isEnabled, waiting[txid] == nil else { return }
        var payment = payment
        payment.network = network
        // Asked the first time the person sends: iOS asks only once.
        if askFirst {
            posting.append(Task {
                _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
            })
        }
        if UIApplication.shared.applicationState != .active {
            payment.told = true
            post(txid: txid, kind: payment.kind, stage: .onItsWay, amount: payment.amount, address: payment.address)
        }
        waiting[txid] = payment
    }

    /// The person left felt: each payment still waiting, and not yet told,
    /// drops in as "on its way".
    func appDidLeave() {
        guard isEnabled else { return }
        for (txid, payment) in waiting where payment.told != true {
            guard payment.network == nil || payment.network == network else { continue }
            waiting[txid]?.told = true
            post(txid: txid, kind: payment.kind, stage: .onItsWay, amount: payment.amount, address: payment.address)
        }
    }

    // MARK: - After a sync

    /// Tells of a payment found coming in, and of each one waited on that is
    /// now in a block. `announcing` is false for the wallet's first look and
    /// a restore's history, which are not news.
    func walletDidSync(
        previous: [String: WalletTransaction],
        transactions: [WalletTransaction],
        announcing: Bool,
        isOwnMove: (String) -> Bool
    ) {
        guard isEnabled else { return }
        let byID = Dictionary(transactions.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })

        if announcing {
            for arrival in PaymentNotificationText.arrivals(previous: previous, current: transactions)
            where waiting[arrival.id] == nil && !isOwnMove(arrival.id) {
                if PaymentNotificationText.isInBlock(arrival) {
                    post(txid: arrival.id, kind: .received, stage: .done, amount: arrival.amount, address: nil)
                } else {
                    startWaiting(txid: arrival.id, Waiting(kind: .received, amount: arrival.amount, since: Date()),
                                 askFirst: false)
                }
            }
        }

        let now = Date()
        for (txid, payment) in waiting {
            if let transaction = byID[txid] {
                guard PaymentNotificationText.isInBlock(transaction) else { continue }
                waiting[txid] = nil
                post(txid: txid, kind: payment.kind, stage: .done, amount: payment.amount, address: payment.address)
            } else if now.timeIntervalSince(payment.since) > 24 * 60 * 60 {
                // Dropped or replaced, or the wallet itself is gone. A payment
                // just sent can be missing from a sync that raced the send, so
                // it is given a day before it is forgotten.
                waiting[txid] = nil
            }
        }
    }

    /// Forgets every payment waited on, as when the wallet is deleted.
    func forgetAll() {
        waiting = [:]
        UNUserNotificationCenter.current().removeAllDeliveredNotifications()
    }

    // MARK: - Posting

    private func post(
        txid: String,
        kind: PaymentNotificationText.Kind,
        stage: PaymentNotificationText.Stage,
        amount: UInt64,
        address: String?
    ) {
        let settings = SettingsManager.shared
        let amountText = settings.hideBalances ? nil : AmountFormatter.sats(amount, useBitcoinSymbol: settings.useBitcoinSymbol)
        let visibleAddress = PaymentNotificationText.visibleAddress(address, hideBalances: settings.hideBalances)
        let text = PaymentNotificationText.text(kind: kind, stage: stage, amount: amountText, address: visibleAddress)
        let content = UNMutableNotificationContent()
        content.title = text.title
        content.body = text.body
        content.sound = .default
        // The same identifier both times: "in a block" takes the place of
        // "on its way", so each payment is one notification.
        let request = UNNotificationRequest(identifier: "payment-\(txid)", content: content, trigger: nil)
        // After any permission request already on its way.
        let earlier = posting
        posting.append(Task {
            for task in earlier { await task.value }
            try? await UNUserNotificationCenter.current().add(request)
        })
    }

    /// Waits for the notifications already on their way.
    func finishPosting() async {
        let tasks = posting
        posting = []
        for task in tasks { await task.value }
    }

    // MARK: - Background refresh

    /// Lets iOS wake felt now and then to sync while a payment waits for its
    /// block. Must be registered before the app finishes launching.
    nonisolated static func registerBackgroundRefresh(walletManager: WalletManager) {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: refreshTaskID, using: nil) { task in
            let work = Task { @MainActor in
                // A cold launch in the background has opened nothing yet.
                await walletManager.initialize()
                await walletManager.sync()
                await PaymentNotifier.shared.finishPosting()
                PaymentNotifier.shared.scheduleRefresh()
                if !Task.isCancelled { task.setTaskCompleted(success: true) }
            }
            task.expirationHandler = {
                work.cancel()
                task.setTaskCompleted(success: false)
            }
        }
    }

    /// Asks iOS for background time while a payment waits. iOS decides when,
    /// from how the phone is used; the soonest it is asked for is five minutes.
    func scheduleRefresh() {
        guard !waiting.isEmpty else { return }
        let request = BGAppRefreshTaskRequest(identifier: Self.refreshTaskID)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 5 * 60)
        try? BGTaskScheduler.shared.submit(request)
    }
}

extension PaymentNotifier: UNUserNotificationCenterDelegate {
    /// felt open: no banner and no sound, since the screen already says it.
    /// The notification still goes to Notification Center, so a person who
    /// sends and then leaves finds it there, and sees it change to "in a
    /// block" later.
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.list]
    }
}
