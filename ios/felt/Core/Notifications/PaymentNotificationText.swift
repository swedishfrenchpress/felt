import Foundation

/// The words of a payment's notification, worked out from plain values so
/// they can be tested without iOS. One notification per payment: it says the
/// payment is on its way, and is replaced once the payment is in a block.
enum PaymentNotificationText {
    /// What the payment is, which picks its words.
    enum Kind: String, Codable, Sendable {
        case sent
        case received
        case intoVault
        case outOfVault
    }

    enum Stage: Sendable {
        /// Seen on the network, waiting for a block.
        case onItsWay
        /// In a block.
        case done
    }

    /// The title and body. `amount` is nil while balances are hidden: the
    /// Lock Screen is seen by anyone holding the phone. `address` is where a
    /// sent payment went, already cut short.
    static func text(kind: Kind, stage: Stage, amount: String?, address: String?) -> (title: String, body: String) {
        switch (kind, stage) {
        case (.sent, .onItsWay):
            return ("Payment on its way", "\(sentPayment(amount, address)) is waiting for a block.")
        case (.sent, .done):
            return ("Payment sent", "\(sentPayment(amount, address)) is in a block.")
        case (.received, .onItsWay):
            return ("Payment coming in", "\(amount ?? "A payment") is on its way to you.")
        case (.received, .done):
            return ("Payment received", "\(amount ?? "A payment") is in your balance.")
        case (.intoVault, .onItsWay):
            return ("Moving into your vault", "\(amount ?? "Your bitcoin") is on its way into the quantum vault.")
        case (.intoVault, .done):
            return ("Locked in your vault", "\(amount ?? "Your bitcoin") is behind the quantum vault's lock.")
        case (.outOfVault, .onItsWay):
            return ("Moving out of your vault", "\(amount ?? "Your bitcoin") is on its way back to your wallet.")
        case (.outOfVault, .done):
            return ("Back in your wallet", "\(amount ?? "Your bitcoin") from the quantum vault is in your balance.")
        }
    }

    /// Omits the recipient address when balances are hidden so Lock Screen
    /// notifications reveal neither amount nor counterparty.
    static func visibleAddress(_ address: String?, hideBalances: Bool) -> String? {
        hideBalances ? nil : address
    }

    /// "₿48,200 to bc1qm4tz…r8xd2e", or without the amount, "Your payment to
    /// bc1qm4tz…r8xd2e".
    private static func sentPayment(_ amount: String?, _ address: String?) -> String {
        let to = address.map { " to \($0)" } ?? ""
        return (amount ?? "Your payment") + to
    }

    /// In a block, even before the server lists that block.
    static func isInBlock(_ transaction: WalletTransaction) -> Bool {
        transaction.status == .completed || transaction.confirmedHeight != nil
    }

    /// The payments a sync found coming in: new to the wallet and not our own.
    static func arrivals(previous: [String: WalletTransaction], current: [WalletTransaction]) -> [WalletTransaction] {
        current.filter { $0.type == .incoming && !$0.isSelfTransfer && previous[$0.id] == nil }
    }
}
