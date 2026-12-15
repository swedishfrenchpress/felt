import ShrincsKit
import SwiftUI

/// On SHRINCSnet, a payment is an ordinary payment: the one thing that sets
/// it apart is how its coins are locked and signed. The receipt says that in
/// one quiet row, and keeps the rest behind Details for nerds.
enum ShrincsReceipt {
    /// The receipt's one row: what SHRINCS did in this payment, if anything.
    static func row(for transaction: WalletTransaction, details: ShrincsTransactionDetails?) -> (label: String, value: String)? {
        guard let details else { return nil }
        if details.spends.contains(where: { $0.leaf == "pqc" }) {
            return ("Signed with", "SHRINCS")
        }
        if details.spends.contains(where: { $0.leaf == "ecc" }) {
            return ("Signed with", "P-521")
        }
        if details.paysShrincsAddress, transaction.type == .incoming {
            return ("Locked by", "SHRINCS")
        }
        return nil
    }

    /// The size of an ordinary Taproot key-path payment with the same inputs
    /// and outputs: 10.5 vB of frame, 57.5 for each input, 43 for each output.
    static func taprootSize(inputs: Int, outputs: Int) -> Int {
        Int((10.5 + 57.5 * Double(max(inputs, 1)) + 43 * Double(max(outputs, 1))).rounded())
    }

    /// "1.6×", to one decimal.
    static func times(_ size: UInt64, over ordinary: Int) -> String {
        guard ordinary > 0 else { return "" }
        let ratio = Double(size) / Double(ordinary)
        return ratio.formatted(.number.precision(.fractionLength(1))) + "×"
    }
}

/// The nerd sections of a SHRINCSnet receipt, in the vault's own shape: a
/// few plain facts, each a small mark, a line and a sentence or two
/// (`VaultFactList`), then where to see for yourself.
struct ShrincsNerdSections: View {
    let transaction: WalletTransaction
    let details: ShrincsTransactionDetails
    let signing: ShrincsSigning?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(title: "What is happening")
                .padding(.bottom, 18)
            VaultFactList(facts: Self.facts(transaction: transaction, details: details, signing: signing))
                .padding(.horizontal, 4)

            VStack(alignment: .leading, spacing: 0) {
                SectionHeader(title: "See for yourself")
                    .padding(.horizontal, 4)
                    .padding(.bottom, 6)
                ForEach(Self.sources, id: \.label) { source in
                    if let url = source.url {
                        PaymentExplorerLink(label: source.label, url: url, layout: .history)
                    }
                }
            }
            .padding(.top, 28)
        }
        .padding(.top, 32)
        .accessibilityIdentifier("shrincs-nerd-details")
    }

    private static let sources: [(label: String, url: URL?)] = [
        ("SHRINCS, draft BIP 363", URL(string: "https://github.com/bitcoin/bips/pull/2407")),
        ("The Delving Bitcoin design", URL(string: "https://delvingbitcoin.org/t/design-for-a-bitcoin-cryptography-upgrade/3338")),
        ("SHRINCSnet", URL(string: "https://shrincsnet.com")),
    ]

    /// What SHRINCS did in this payment, in the order it matters: how it was
    /// signed, what it costs in block space, and the lock behind it.
    static func facts(
        transaction: WalletTransaction, details: ShrincsTransactionDetails, signing: ShrincsSigning?
    ) -> [VaultFact] {
        var facts: [VaultFact] = []
        if let spend = details.spends.first(where: { $0.leaf == "pqc" }) {
            facts.append(signatureFact(spend, details: details, signing: signing))
            let ordinary = ShrincsReceipt.taprootSize(inputs: details.spends.count, outputs: details.outputs)
            facts.append(VaultFact(
                slot: "footprint",
                mark: .text(ShrincsReceipt.times(details.vsize, over: ordinary)),
                title: "\(ShrincsReceipt.times(details.vsize, over: ordinary)) the space of a Taproot payment",
                detail: "This payment is \(details.vsize.formatted()) vB. A Taproot payment with the same inputs and outputs is about \(ordinary.formatted()) vB, and the fee grows with the size."
            ))
        } else if details.paysShrincsAddress, let signing {
            facts.append(VaultFact(
                slot: "next",
                mark: .symbol("signature"),
                title: "Spending it signs with SHRINCS",
                detail: nextSentence(signing)
            ))
        }
        facts.append(VaultFact(
            slot: "lock",
            mark: .symbol("lock"),
            title: "Locked by two leaves",
            detail: "Its address is a Pay-to-Merkle-Root address with one leaf for SHRINCS (0xc2) and one for P-521 (0xc4). felt signs through SHRINCS. The P-521 leaf stays spendable until SHRINCSnet's Tripwire turns it off, once P-521 is shown to be broken."
        ))
        return facts
    }

    private static func signatureFact(_ spend: ShrincsSpend, details: ShrincsTransactionDetails, signing: ShrincsSigning?) -> VaultFact {
        let bytes = spend.signatureBytes.formatted()
        let inputs = details.spends.count
        if spend.kind == "stateful" {
            var detail = inputs == 1 ? "\(bytes) bytes" : "\(bytes) bytes for each of its \(inputs) inputs"
            if let counter = details.counters.first {
                detail += ", the \(ordinal(Int(counter) + 1)) of this key's 65 compact signatures"
            }
            detail += ". A compact signature uses a one-time slot, so this phone counts them and writes the count down before it signs."
            if let signing, signing.kind == .stateful { detail += " \(signing.statefulLeft) are left." }
            return VaultFact(slot: "signature", mark: .symbol("signature"), title: "Signed with a compact SHRINCS signature", detail: detail)
        }
        let detail = "\(bytes) bytes, about ten times a compact one. It needs no count, so it is always safe. These words were not made on this phone, and another phone may have used their compact slots, so they sign this way."
        return VaultFact(slot: "signature", mark: .symbol("signature"), title: "Signed with a stateless SHRINCS signature", detail: detail)
    }

    private static func nextSentence(_ signing: ShrincsSigning) -> String {
        switch signing.kind {
        case .stateful:
            return "The next payment from this wallet signs with a compact signature of \(signing.nextSignatureBytes.formatted()) bytes. \(signing.statefulLeft) of its 65 are left."
        case .stateless:
            return "These words were not made on this phone, so a payment from this wallet signs with a stateless signature of \(signing.nextSignatureBytes.formatted()) bytes."
        case .exhausted:
            return "All 65 compact signatures are used, so a payment from this wallet signs with a stateless signature of \(signing.nextSignatureBytes.formatted()) bytes."
        }
    }

    /// "first", "second" ... in words up to ten, then "11th".
    static func ordinal(_ n: Int) -> String {
        let words = ["first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth"]
        if (1...10).contains(n) { return words[n - 1] }
        let suffix: String
        switch (n % 10, n % 100) {
        case (1, let t) where t != 11: suffix = "st"
        case (2, let t) where t != 12: suffix = "nd"
        case (3, let t) where t != 13: suffix = "rd"
        default: suffix = "th"
        }
        return "\(n)\(suffix)"
    }
}
