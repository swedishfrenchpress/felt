import ActivityKit
import BackgroundTasks
import Foundation

/// Runs the payments' Live Activities: starts one when a payment is sent or
/// first seen coming in, brings each up to date after every sync, and ends it
/// once six blocks are on it, or when the payment is gone from the wallet.
///
/// felt has no server of its own, so nothing pushes these updates: the wallet
/// asks its Esplora server, as it always does, while the app is open and
/// when iOS gives it background time. Nothing about the payment goes anywhere
/// new.
@MainActor
final class PaymentActivities {
    static let shared = PaymentActivities()

    /// The background refresh that keeps a running activity up to date.
    nonisolated static let refreshTaskID = "com.swedishfrenchpress.felt.live-activity"

    private typealias PaymentActivity = Activity<PaymentActivityAttributes>

    /// Updates on their way to iOS, so a background sync can wait for them
    /// before it tells iOS it is done.
    private var sending: [Task<Void, Never>] = []

    private var running: [PaymentActivity] {
        PaymentActivity.activities.filter { $0.activityState == .active }
    }

    /// Activities are for the real wallet, never for a UI test's.
    private var canStart: Bool {
        !IntegrationTestConfig.isEnabled && ActivityAuthorizationInfo().areActivitiesEnabled
    }

    // MARK: - Starting

    /// A payment this wallet just sent.
    func startSent(
        txid: String,
        amount: UInt64,
        address: String,
        sentAt: Date,
        expectedWait: TimeInterval?,
        transactions: [WalletTransaction],
        tip: UInt32?
    ) {
        let attributes = PaymentActivityAttributes(
            txid: txid,
            isIncoming: false,
            sentAt: sentAt,
            expectedWait: expectedWait,
            amount: Self.amountText(amount),
            address: OpaqueString.middleTruncated(address)
        )
        start(attributes, transaction: transactions.first { $0.id == txid }, tip: tip)
    }

    /// A payment coming in, as a sync first finds it.
    func startReceived(_ transaction: WalletTransaction, tip: UInt32?) {
        let attributes = PaymentActivityAttributes(
            txid: transaction.id,
            isIncoming: true,
            sentAt: transaction.date,
            expectedWait: nil,
            amount: Self.amountText(transaction.amount),
            address: nil
        )
        start(attributes, transaction: transaction, tip: tip)
    }

    private func start(_ attributes: PaymentActivityAttributes, transaction: WalletTransaction?, tip: UInt32?) {
        guard canStart, !running.contains(where: { $0.attributes.txid == attributes.txid }) else { return }
        let state = PaymentActivityContent.state(for: attributes, transaction: transaction, tip: tip, blocks: blocks, now: Date())
        guard state.confirmations < PaymentActivityAttributes.goal else { return }
        let content = ActivityContent(state: state, staleDate: PaymentActivityContent.staleDate(for: attributes, state: state))
        do {
            _ = try PaymentActivity.request(attributes: attributes, content: content, pushType: nil)
        } catch {
            AppLogger.wallet.error("Live Activity could not start: \(error.localizedDescription, privacy: .public)")
        }
    }

    // MARK: - Keeping up to date

    /// After a sync: starts one for each payment found coming in, and brings
    /// every running one up to date.
    func walletDidSync(
        previous: [String: WalletTransaction],
        transactions: [WalletTransaction],
        tip: UInt32?,
        startingArrivals: Bool,
        isOwnMove: (String) -> Bool = { _ in false }
    ) {
        if startingArrivals {
            for arrival in PaymentActivityContent.arrivals(previous: previous, current: transactions, tip: tip)
            where !isOwnMove(arrival.id) {
                startReceived(arrival, tip: tip)
            }
        }
        update(transactions: transactions, tip: tip)
    }

    /// Brings every running activity up to date. iOS opens the island for
    /// the two moments worth an alert: the payment in a block, and settled.
    /// A settled activity ends at the next look after that, so the alert that
    /// says so is not cut short; until then it reads "Settled".
    /// The newest blocks, as the wallet last read them: a payment is late
    /// only once the block it was due in has come without it.
    var blocks: [ChainBlock] = []

    func update(transactions: [WalletTransaction], tip: UInt32?, now: Date = Date()) {
        let byID = Dictionary(transactions.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        for activity in running {
            #if DEBUG
            if activity.attributes.txid.hasPrefix(Self.sampleID) { continue }
            #endif
            let attributes = activity.attributes
            guard let transaction = byID[attributes.txid] else {
                // Dropped or replaced, or the wallet itself is gone. A payment
                // just sent can be missing from a sync that raced the send;
                // give it a few minutes before taking it as gone.
                if attributes.isIncoming || now.timeIntervalSince(attributes.sentAt) > 5 * 60 {
                    sending.append(Task { await activity.end(nil, dismissalPolicy: .immediate) })
                }
                continue
            }
            let before = activity.content.state
            let state = PaymentActivityContent.state(for: attributes, transaction: transaction, tip: tip, blocks: blocks, now: now)
            let content = ActivityContent(state: state, staleDate: PaymentActivityContent.staleDate(for: attributes, state: state))
            let goal = PaymentActivityAttributes.goal
            let alerts = (before.confirmations == 0 && state.confirmations > 0)
                || (before.confirmations < goal && state.confirmations >= goal)
            sending.append(Task {
                if before.confirmations >= goal {
                    await activity.end(content, dismissalPolicy: .default)
                } else if alerts {
                    await activity.update(content, alertConfiguration: Self.alert(for: state))
                } else {
                    await activity.update(content)
                }
            })
        }
    }

    /// Waits for the updates already on their way.
    func finishSending() async {
        let tasks = sending
        sending = []
        for task in tasks { await task.value }
    }

    private static func alert(for state: PaymentActivityAttributes.ContentState) -> AlertConfiguration {
        AlertConfiguration(
            title: "\(state.title)",
            body: "\(state.detail)",
            sound: .default
        )
    }

    // MARK: - Background refresh

    /// Lets iOS wake felt now and then to sync while an activity runs. Must
    /// be registered before the app finishes launching.
    nonisolated static func registerBackgroundRefresh(walletManager: WalletManager) {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: refreshTaskID, using: nil) { task in
            final class CompletionGuard: @unchecked Sendable {
                private let lock = NSLock()
                private var completed = false
                private let task: BGTask

                init(_ task: BGTask) { self.task = task }

                func complete(success: Bool) {
                    lock.lock()
                    let shouldComplete = !completed
                    completed = true
                    lock.unlock()
                    if shouldComplete {
                        task.setTaskCompleted(success: success)
                    }
                }
            }
            let completion = CompletionGuard(task)
            let work = Task { @MainActor in
                // A cold launch in the background has opened nothing yet.
                await walletManager.initialize()
                await walletManager.sync()
                await walletManager.suspendNetworkForBackground()
                await PaymentActivities.shared.finishSending()
                PaymentActivities.shared.scheduleRefresh()
                if !Task.isCancelled { completion.complete(success: true) }
            }
            task.expirationHandler = {
                work.cancel()
                Task { @MainActor in
                    await walletManager.suspendNetworkForBackground()
                    completion.complete(success: false)
                }
            }
        }
    }

    /// Asks iOS for background time while an activity runs. iOS decides when,
    /// from how the phone is used; the soonest it is asked for is five minutes.
    func scheduleRefresh() {
        guard !running.isEmpty else { return }
        let request = BGAppRefreshTaskRequest(identifier: Self.refreshTaskID)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 5 * 60)
        try? BGTaskScheduler.shared.submit(request)
    }

    // MARK: - Amounts

    /// The amount as the wallet writes it, or nil while balances are hidden.
    private static func amountText(_ sats: UInt64) -> String? {
        let settings = SettingsManager.shared
        guard !settings.hideBalances else { return nil }
        return AmountFormatter.sats(sats, useBitcoinSymbol: settings.useBitcoinSymbol)
    }

    // MARK: - Sample

    #if DEBUG
    private static let sampleID = "sample-"

    /// A made-up payment's activity, for looking at it in the Simulator:
    /// launch with `FELT_SAMPLE_LIVE_ACTIVITY` set to "sent" or "received",
    /// then ":" and the blocks on it (0 to 6), or ":run" to step from waiting
    /// to settled, a block every eight seconds. "end" only clears the samples.
    func startSampleIfAsked() {
        guard let spec = ProcessInfo.processInfo.environment["FELT_SAMPLE_LIVE_ACTIVITY"] else { return }
        // One sample at a time: the last launch's goes first.
        for activity in PaymentActivity.activities where activity.attributes.txid.hasPrefix(Self.sampleID) {
            Task { await activity.end(nil, dismissalPolicy: .immediate) }
        }
        guard spec != "end", ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        let parts = spec.split(separator: ":").map(String.init)
        let incoming = parts.first == "received"
        let runs = parts.count > 1 && parts[1] == "run"
        let start = runs ? 0 : min(PaymentActivityAttributes.goal, Int(parts.count > 1 ? parts[1] : "0") ?? 0)
        let now = Date()
        let attributes = PaymentActivityAttributes(
            txid: Self.sampleID + UUID().uuidString,
            isIncoming: incoming,
            sentAt: now.addingTimeInterval(-2 * 60),
            expectedWait: incoming ? nil : 8 * 60,
            amount: AmountFormatter.sats(incoming ? 120_000 : 48_200, useBitcoinSymbol: true),
            address: incoming ? nil : "bc1qm4tz…r8xd2e"
        )
        let state = sampleState(attributes, confirmations: start, now: now)
        guard let activity = try? PaymentActivity.request(
            attributes: attributes,
            content: ActivityContent(state: state, staleDate: nil),
            pushType: nil
        ) else { return }
        guard runs else { return }
        Task {
            for count in 1...PaymentActivityAttributes.goal {
                try? await Task.sleep(for: .seconds(8))
                let next = sampleState(attributes, confirmations: count, now: Date())
                let content = ActivityContent(state: next, staleDate: nil)
                if count == 1 || count == PaymentActivityAttributes.goal {
                    await activity.update(content, alertConfiguration: Self.alert(for: next))
                } else {
                    await activity.update(content)
                }
            }
            await activity.end(nil, dismissalPolicy: .default)
        }
    }

    private func sampleState(_ attributes: PaymentActivityAttributes, confirmations count: Int, now: Date) -> PaymentActivityAttributes.ContentState {
        let block: UInt32 = 978_931
        let transaction = WalletTransaction(
            id: attributes.txid,
            amount: attributes.isIncoming ? 120_000 : 48_200,
            type: attributes.isIncoming ? .incoming : .outgoing,
            date: attributes.sentAt,
            status: count > 0 ? .completed : .pending,
            confirmedHeight: count > 0 ? block : nil,
            confirmedAt: count > 0 ? now : nil
        )
        return PaymentActivityContent.state(
            for: attributes,
            transaction: transaction,
            tip: count > 0 ? block + UInt32(count - 1) : block - 1,
            now: now
        )
    }
    #endif
}
