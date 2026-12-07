import ActivityKit
import Foundation

/// felt's Live Activity: one on-chain payment, from the moment it is sent or
/// first seen coming in, until six blocks are on it (DESIGN.md, Live
/// Activity). Built into the app and into feltLiveActivity: the app works out
/// every word (`PaymentActivityContent`), the extension only draws them.
struct PaymentActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        /// Blocks on the payment: 0 until it is in one, then 1 to 6.
        var confirmations: Int
        /// While it waits, how far its time has run, 0 to 1: the grid's rows
        /// fill from the bottom, as the sent screen's check grid does.
        var fill: Double
        /// The stage: "Waiting for a block", "Confirmed", "Settled".
        var title: String
        /// The stage's one number: "in 6 min", "3 of 6", "Block 978,931".
        var key: String
        /// The number is a late payment's, in the caution colour.
        var keyIsCaution: Bool
        /// The payment itself: "₿48,200 to bc1qm4tz…r8xd2e".
        var detail: String
        /// While it waits, the compact island's words beside felt's mark:
        /// "6 min", "late", "0 of 6".
        var waiting: String
        /// The number once the activity has gone stale, when the wallet has
        /// not looked in time: something still true, such as "due 10:48".
        var staleKey: String
        /// When the wallet last asked its server.
        var checkedAt: Date
    }

    /// The activity follows a payment until this many blocks are on it.
    static let goal = 6

    let txid: String
    let isIncoming: Bool
    /// When it was sent, or first seen coming in.
    let sentAt: Date
    /// How long a payment like it usually waits for its block; nil for a
    /// received one, whose fee is the sender's.
    let expectedWait: TimeInterval?
    /// The amount as the wallet writes it ("₿48,200", "48,200 sat"), or nil
    /// while balances are hidden.
    let amount: String?
    /// Where a sent payment went, cut to its first 8 and last 6 characters.
    let address: String?
}
