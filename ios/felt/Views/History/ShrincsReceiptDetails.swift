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

    static func signatureKind(_ spend: ShrincsSpend) -> String {
        switch (spend.leaf, spend.kind) {
        case ("pqc", "stateful"): "Compact (stateful)"
        case ("pqc", _): "Stateless"
        case ("ecc", _): "P-521"
        default: "Other"
        }
    }
}

/// The nerd sections of a SHRINCSnet receipt: the lock, the signature, its
/// footprint, and where to read more.
struct ShrincsNerdSections: View {
    let transaction: WalletTransaction
    let details: ShrincsTransactionDetails
    let signing: ShrincsSigning?

    var body: some View {
        VStack(alignment: .leading, spacing: 32) {
            lock
            if !details.spends.isEmpty {
                signature
                footprint
            }
            sources
        }
        .padding(.top, 24)
        .accessibilityIdentifier("shrincs-nerd-details")
    }

    private var lock: some View {
        section("The lock") {
            PaymentMetadataRow(label: "Address type", value: "Pay-to-Merkle-Root", layout: .history)
            PaymentMetadataRow(label: "Leaf 0xc2", value: "SHRINCS", layout: .history)
            PaymentMetadataRow(label: "Leaf 0xc4", value: "P-521", layout: .history)
            note("Coins at this address can be spent through either leaf. felt signs through the SHRINCS leaf. The P-521 leaf stays spendable until SHRINCSnet's Tripwire turns it off, once P-521 is shown to be broken.")
        }
    }

    private var signature: some View {
        section(details.spends.count == 1 ? "The signature" : "The signatures") {
            ForEach(Array(details.spends.enumerated()), id: \.offset) { index, spend in
                PaymentMetadataRow(label: details.spends.count == 1 ? "Kind" : "Input \(index + 1)",
                                   value: ShrincsReceipt.signatureKind(spend), layout: .history)
                PaymentMetadataRow(label: "Size", value: "\(spend.signatureBytes.formatted()) bytes", layout: .history)
                if index < details.counters.count {
                    PaymentMetadataRow(
                        label: "Compact signature",
                        value: "\((details.counters[index] + 1).formatted()) of 65",
                        layout: .history
                    )
                }
            }
            if let signing, transaction.type == .outgoing {
                PaymentMetadataRow(label: "Compact ones left", value: Self.left(signing), layout: .history)
            }
            note(signatureNote)
        }
    }

    private var signatureNote: String {
        if details.spends.allSatisfy({ $0.kind == "stateful" }) {
            return "A compact signature uses one of the key's 65 one-time slots. This phone counts them, and writes the count down before it signs, so no slot is used twice."
        }
        return "A stateless signature needs no count, so it is always safe, but it is ten times the size. Words restored from a backup sign this way, since another phone may have used their slots."
    }

    static func left(_ signing: ShrincsSigning) -> String {
        switch signing.kind {
        case .stateful: "\(signing.statefulLeft) of 65"
        case .exhausted: "None"
        case .stateless: "None for restored words"
        }
    }

    private var footprint: some View {
        let ordinary = ShrincsReceipt.taprootSize(inputs: details.spends.count, outputs: details.outputs)
        return section("Footprint") {
            PaymentMetadataRow(label: "This payment", value: "\(details.vsize.formatted()) vB", layout: .history)
            PaymentMetadataRow(label: "As a Taproot payment", value: "About \(ordinary.formatted()) vB", layout: .history)
            note("About \(ShrincsReceipt.times(details.vsize, over: ordinary)) the block space of an ordinary Taproot payment with the same inputs and outputs. The fee grows with it.")
        }
    }

    private var sources: some View {
        section("See for yourself") {
            link("View transaction in block explorer", BitcoinNetwork.shrincsnet.transactionExplorerURL(txid: transaction.id))
            link("SHRINCS, draft BIP 363", URL(string: "https://github.com/bitcoin/bips/pull/2407"))
            link("The Delving Bitcoin design", URL(string: "https://delvingbitcoin.org/t/design-for-a-bitcoin-cryptography-upgrade/3338"))
            link("SHRINCSnet", URL(string: "https://shrincsnet.com"))
        }
    }

    private func section<Content: View>(_ title: String, @ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(title: title)
                .padding(.horizontal, 4)
                .padding(.bottom, 6)
            content()
        }
    }

    private func note(_ text: String) -> some View {
        Text(text)
            .feltText(.metadata)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 4)
            .padding(.top, 8)
    }

    @ViewBuilder
    private func link(_ label: String, _ url: URL?) -> some View {
        if let url {
            Link(destination: url) {
                Text(label)
                    .feltText(.body)
                    .foregroundStyle(.primary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 4)
                    .padding(.vertical, 12)
                    .contentShape(Rectangle())
            }
            .buttonStyle(PressableButtonStyle())
        }
    }
}
