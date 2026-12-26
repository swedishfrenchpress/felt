import ShrincsKit
import SwiftUI

/// On SHRINCSnet, a payment is an ordinary payment: the one thing that sets
/// it apart is how its coins are locked and signed. The receipt says that in
/// one quiet row, and keeps the rest under Checked by SHRINCSnet's
/// Statistics for nerds.
enum ShrincsReceipt {
    /// The receipt's one row: what SHRINCS did in this payment, if anything.
    static func row(for transaction: WalletTransaction, details: ShrincsTransactionDetails?) -> (label: String, value: String)? {
        guard let details else { return nil }
        if details.spends.contains(where: { $0.leaf == "pqc" }) {
            return ("Signed with", "SHRINCS")
        }
        if details.paysShrincsAddress, transaction.type == .incoming {
            return ("Locked by", "SHRINCS")
        }
        return nil
    }

    /// The size of an ordinary Taproot key-path payment with the same inputs
    /// and outputs: 10.5 vB of frame, 57.5 for each input, 43 for each output.
    static func taprootSize(inputs: Int, outputs: Int) -> Int {
        // In steps: as one sum, Xcode 26 gives up on working out its types.
        let spent: Double = 57.5 * Double(max(inputs, 1))
        let paid: Double = 43 * Double(max(outputs, 1))
        let size: Double = 10.5 + spent + paid
        return Int(size.rounded())
    }

    /// "Compact (stateful)" or "Stateless", with which compact signature
    /// when it is known: "Compact, 1 of 65". The signature's own leaf says
    /// which; the counter this phone kept is the fallback.
    static func signatureKind(_ spend: ShrincsSpend, counter: UInt64? = nil) -> String {
        guard spend.kind == "stateful" else { return "Stateless" }
        if let number = compactNumber(spend, counter: counter) { return "Compact, \(number.formatted()) of 65" }
        return "Compact (stateful)"
    }

    /// Which of the key's 65 compact signatures a spend was, if known.
    static func compactNumber(_ spend: ShrincsSpend, counter: UInt64? = nil) -> Int? {
        guard spend.kind == "stateful" else { return nil }
        return spend.compactNumber ?? counter.map { Int($0) + 1 }
    }

    /// The leaf a spend went through, by name and version.
    static func leafName(_ leaf: String) -> String {
        switch leaf {
        case "pqc": "SHRINCS (0xc2)"
        default: leaf
        }
    }

    /// "1.6×", to one decimal.
    static func times(_ size: UInt64, over ordinary: Int) -> String {
        guard ordinary > 0 else { return "" }
        let ratio = Double(size) / Double(ordinary)
        return ratio.formatted(.number.precision(.fractionLength(1))) + "×"
    }
}
