import Foundation

/// One on chain transaction as History, Home and the receipt show it.
struct WalletTransaction: Identifiable, Equatable, Hashable, Sendable {
    /// The transaction ID.
    let id: String
    /// What moved, in satoshis: the amount received, or the amount that went
    /// to the recipient (the network fee is separate).
    let amount: UInt64
    let type: TransactionType
    /// Every output is ours: the wallet paid one of its own addresses.
    var isSelfTransfer = false
    /// When the wallet first saw it, or the time of its block when the wallet
    /// only learned of it after it confirmed.
    let date: Date
    var status: TransactionStatus
    /// The network fee, for a payment this wallet made. Zero when unknown.
    var fee: UInt64 = 0
    /// Where it went, or the address of ours it arrived at.
    var address: String?
    /// The height of the block it is in; nil while unconfirmed.
    var confirmedHeight: UInt32?
    /// The time of the block it is in; nil while unconfirmed.
    var confirmedAt: Date?

    enum TransactionType: Sendable {
        case incoming
        case outgoing
    }

    enum TransactionStatus: Sendable {
        /// Seen on the network, not yet in a block.
        case pending
        /// In a block.
        case completed

        var displayText: String {
            switch self {
            case .pending: "Pending"
            case .completed: "Confirmed"
            }
        }
    }

    /// Pending rows wear the Quiet Pending treatment: a bare, muted amount.
    var isUnsettled: Bool { status == .pending }

    /// Bitcoin seen on its way in. Never titled "received" until its first
    /// confirmation, and not part of the balance until then.
    var isPendingIncoming: Bool { type == .incoming && status == .pending }

    var displayStatusText: String { status.displayText }

    /// The row and receipt title. One source, so a row and the detail it opens
    /// read the same.
    var displayTitle: String {
        if isSelfTransfer { return "Sent to yourself" }
        switch type {
        case .incoming: return status == .pending ? "Receiving Bitcoin" : "Bitcoin received"
        case .outgoing: return "Bitcoin sent"
        }
    }
}

/// What BDK knows about a transaction, reduced to plain values so the mapping
/// to `WalletTransaction` can be reasoned about (and tested) without a wallet.
struct TransactionFacts: Equatable, Sendable {
    enum Ownership: Equatable, Sendable {
        /// One of our receive addresses.
        case external
        /// One of our change addresses.
        case change
        case notOurs
    }

    struct Output: Equatable, Sendable {
        let value: UInt64
        let address: String?
        let ownership: Ownership
    }

    let txid: String
    /// The total of our coins this transaction spends.
    let sent: UInt64
    /// The total it pays back to our addresses.
    let received: UInt64
    /// Known only when every input is known to the wallet.
    let fee: UInt64?
    /// The time of its block; nil while unconfirmed.
    let confirmedAt: Date?
    let outputs: [Output]
    /// The height of its block; nil while unconfirmed.
    var confirmedHeight: UInt32?
}

extension WalletTransaction {
    /// Maps BDK's view of a transaction onto a row.
    ///
    /// - Spends none of our coins: incoming, for what it pays us.
    /// - Spends our coins and pays someone else: outgoing, for what the
    ///   recipient gets.
    /// - Spends our coins and every output is ours: sent to yourself, for what
    ///   reached the receive address.
    init(facts: TransactionFacts, firstSeen: Date?) {
        let ownsInputs = facts.sent > 0
        let toOthers = facts.outputs.filter { $0.ownership == .notOurs }
        let toReceive = facts.outputs.filter { $0.ownership == .external }
        let ours = facts.outputs.filter { $0.ownership != .notOurs }

        let amount: UInt64
        let address: String?
        let type: TransactionType
        var isSelfTransfer = false

        if ownsInputs, toOthers.isEmpty, !facts.outputs.isEmpty {
            isSelfTransfer = true
            type = .outgoing
            // A payment to our own change address alone has no receive
            // output; everything that came back is then the amount.
            let destination = toReceive.isEmpty ? ours : toReceive
            amount = destination.reduce(0) { $0 + $1.value }
            address = destination.first?.address
        } else if ownsInputs {
            type = .outgoing
            amount = toOthers.reduce(0) { $0 + $1.value }
            address = toOthers.first?.address
        } else {
            type = .incoming
            amount = facts.received
            address = (toReceive.first ?? ours.first)?.address
        }

        self.init(
            id: facts.txid,
            amount: amount,
            type: type,
            isSelfTransfer: isSelfTransfer,
            date: firstSeen ?? facts.confirmedAt ?? Date(),
            status: facts.confirmedAt == nil ? .pending : .completed,
            fee: ownsInputs ? (facts.fee ?? 0) : 0,
            address: address,
            confirmedHeight: facts.confirmedAt == nil ? nil : facts.confirmedHeight,
            confirmedAt: facts.confirmedAt
        )
    }

    /// Canonical newest-first order for Home and History.
    ///
    /// Pending transactions always sort above confirmed ones: a block's miner
    /// timestamp can run ahead of the device clock, so ordering by date alone
    /// would place a newly confirmed deposit above a pending spend made right
    /// after it. Among confirmed transactions, block height orders different
    /// blocks for the same reason; `date` orders transactions in the same block
    /// or pending together, with `id` as a stable tie-breaker.
    static func isNewer(_ lhs: WalletTransaction, _ rhs: WalletTransaction) -> Bool {
        if lhs.status != rhs.status {
            return lhs.status == .pending
        }
        let lhsHeight = lhs.confirmedHeight ?? 0
        let rhsHeight = rhs.confirmedHeight ?? 0
        if lhsHeight != rhsHeight {
            return lhsHeight > rhsHeight
        }
        if lhs.date != rhs.date {
            return lhs.date > rhs.date
        }
        return lhs.id < rhs.id
    }
}

/// Recent on the Wallet tab: the latest transactions, pending ones included.
enum HomeActivity {
    static func recentTransactions(
        from transactions: [WalletTransaction],
        limit: Int
    ) -> [WalletTransaction] {
        Array(transactions.sorted(by: WalletTransaction.isNewer).prefix(max(0, limit)))
    }
}
