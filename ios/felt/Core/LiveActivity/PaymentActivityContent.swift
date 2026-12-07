import Foundation

/// What the payment's Live Activity says, worked out from plain values so it
/// can be tested without ActivityKit. The words are the block card's
/// (`BlockConfirmation`): "Waiting for a block", "in 6 min", "16 min late",
/// "Confirmed", "Received", and "Settled" once six blocks are on it.
enum PaymentActivityContent {
    typealias State = PaymentActivityAttributes.ContentState

    static var goal: Int { PaymentActivityAttributes.goal }

    /// Blocks on a payment: 0 until it is in one, then its own block and every
    /// block after it. Never more than the goal, and never 0 once it is in a
    /// block, even before the server lists that block.
    static func confirmations(of transaction: WalletTransaction, tip: UInt32?) -> Int {
        guard transaction.status == .completed || transaction.confirmedHeight != nil else { return 0 }
        guard let height = transaction.confirmedHeight, let tip, tip >= height else { return 1 }
        return min(goal, Int(tip - height) + 1)
    }

    /// The activity's state now. With no transaction (not known yet, as right
    /// after a send), it is the payment still waiting.
    static func state(
        for attributes: PaymentActivityAttributes,
        transaction: WalletTransaction?,
        tip: UInt32?,
        blocks: [ChainBlock] = [],
        now: Date
    ) -> State {
        let count = transaction.map { confirmations(of: $0, tip: tip) } ?? 0
        let sent = !attributes.isIncoming
        let detail = detail(for: attributes, confirmations: count)

        guard count > 0 else {
            let fill = BlockConfirmation.fill(sentAt: attributes.sentAt, expected: attributes.expectedWait, now: now)
            guard sent else {
                return State(confirmations: 0, fill: fill, title: "Pending", key: "waiting", keyIsCaution: false,
                             detail: detail, waiting: "0 of \(goal)", staleKey: "waiting", checkedAt: now)
            }
            let due = attributes.expectedWait.map { "due " + clock(attributes.sentAt.addingTimeInterval($0)) }
            if let late = BlockConfirmation.minutesLate(sentAt: attributes.sentAt, expected: attributes.expectedWait, now: now, blocks: blocks) {
                return State(confirmations: 0, fill: fill, title: "Waiting for a block",
                             key: BlockConfirmation.lateText(minutes: late), keyIsCaution: true,
                             detail: detail, waiting: "late", staleKey: due ?? "late", checkedAt: now)
            }
            let key = BlockConfirmation.dueText(sentAt: attributes.sentAt, expected: attributes.expectedWait, now: now)
            let waiting = key.hasPrefix("in ") ? String(key.dropFirst(3)) : (key == "due now" ? "now" : "0 of \(goal)")
            return State(confirmations: 0, fill: fill, title: "Waiting for a block", key: key, keyIsCaution: false,
                         detail: detail, waiting: waiting, staleKey: due ?? key, checkedAt: now)
        }

        if count < goal {
            let key = "\(count) of \(goal)"
            return State(confirmations: count, fill: 1, title: sent ? "Confirmed" : "Received", key: key,
                         keyIsCaution: false, detail: detail, waiting: "", staleKey: key, checkedAt: now)
        }
        let key = transaction?.confirmedHeight.map { "Block \(BlockConfirmation.height($0))" } ?? "\(goal) of \(goal)"
        return State(confirmations: goal, fill: 1, title: "Settled", key: key, keyIsCaution: false,
                     detail: detail, waiting: "", staleKey: key, checkedAt: now)
    }

    /// The payment itself, said once: the amount and where it went, or for a
    /// received one, where it stands. Without the amount while balances are
    /// hidden: the Lock Screen is seen by anyone holding the phone.
    static func detail(for attributes: PaymentActivityAttributes, confirmations count: Int) -> String {
        if !attributes.isIncoming {
            let to = attributes.address.map { "to \($0)" } ?? ""
            guard let amount = attributes.amount else { return to.prefix(1).uppercased() + to.dropFirst() }
            return to.isEmpty ? amount : "\(amount) \(to)"
        }
        if count == 0 { return attributes.amount.map { "\($0) on its way to you" } ?? "On its way to you" }
        return attributes.amount.map { "\($0) is in your balance" } ?? "In your balance"
    }

    /// When iOS shows the activity as out of date: once a waiting payment is
    /// past due (its "in 6 min" is no longer true), and otherwise half an hour
    /// after the wallet last looked, about three blocks.
    static func staleDate(for attributes: PaymentActivityAttributes, state: State) -> Date {
        let soon = state.checkedAt.addingTimeInterval(30 * 60)
        guard state.confirmations == 0, !state.keyIsCaution, let wait = attributes.expectedWait else { return soon }
        let late = attributes.sentAt.addingTimeInterval(wait + BlockConfirmation.lateGrace)
        return max(state.checkedAt.addingTimeInterval(60), min(late, soon))
    }

    /// The payments a sync found coming in that the activity should follow:
    /// new to the wallet, not our own, and with fewer than six blocks on them.
    static func arrivals(
        previous: [String: WalletTransaction],
        current: [WalletTransaction],
        tip: UInt32?
    ) -> [WalletTransaction] {
        current.filter { transaction in
            transaction.type == .incoming && !transaction.isSelfTransfer
                && previous[transaction.id] == nil
                && confirmations(of: transaction, tip: tip) < goal
        }
    }

    private static func clock(_ date: Date) -> String {
        date.formatted(date: .omitted, time: .shortened)
    }
}
