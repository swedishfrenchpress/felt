import ShrincsKit
import SwiftUI
import UIKit

/// Everything felt and SHRINCSnet know about a SHRINCSnet payment, for
/// whoever wants it, under Checked by SHRINCSnet as Espresso's Statistics for
/// nerds is under its check: the payment, the lock, the signature, its
/// footprint beside a Taproot payment, and what SHRINCSnet's explorer read.
struct ShrincsnetNerdStats: View {
    let transaction: WalletTransaction
    let details: ShrincsTransactionDetails
    let wallet: ShrincsWalletDetails?
    let reading: ShrincsnetReading?
    @State private var isOpen = false

    var body: some View {
        DisclosureGroup(isExpanded: $isOpen) {
            VStack(alignment: .leading, spacing: 22) {
                ForEach(groups, id: \.title) { group in
                    VStack(alignment: .leading, spacing: 0) {
                        Text(group.title)
                            .font(.footnote.weight(.semibold))
                            .padding(.bottom, 4)
                        ForEach(Array(group.rows.enumerated()), id: \.offset) { _, row in
                            EspressoFactRow(label: row.label, value: row.value, isCode: row.isCode)
                        }
                        if let note = group.note {
                            Text(note)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                                .padding(.top, 6)
                        }
                    }
                }
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(Self.sources, id: \.title) { source in
                        Link(source.title, destination: source.url)
                            .textLinkButton()
                    }
                    Button("Copy these as JSON", action: copy)
                        .textLinkButton()
                        .accessibilityIdentifier("shrincsnet-copy-json")
                }
            }
            .padding(.top, 4)
        } label: {
            Text("Statistics for nerds")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .disclosureGroupStyle(EspressoDisclosureStyle(headerPadding: EdgeInsets(top: 12, leading: 0, bottom: 12, trailing: 0)))
        .accessibilityIdentifier("shrincsnet-nerd-stats")
    }

    private struct StatRow {
        var label: String
        var value: String
        var isCode = false
    }

    private struct StatGroup {
        var title: String
        var rows: [StatRow]
        var note: String?
    }

    private static let sources: [(title: String, url: URL)] = [
        ("SHRINCS, draft BIP 363", URL(string: "https://github.com/bitcoin/bips/pull/2407")!),
        ("Hashstone, the network's rules", URL(string: "https://hashstone.org/")!),
        ("SHRINCSnet", URL(string: "https://shrincsnet.com")!),
    ]

    private var isOutgoing: Bool { !details.spends.isEmpty }

    private var groups: [StatGroup] {
        var result: [StatGroup] = []

        var payment = [StatRow(label: "Transaction ID", value: transaction.id, isCode: true)]
        if let height = reading?.height ?? transaction.confirmedHeight {
            payment.append(StatRow(label: "Block", value: height.formatted()))
        }
        if let time = reading?.blockTime ?? transaction.confirmedAt {
            payment.append(StatRow(label: "Block time", value: time.formatted(date: .abbreviated, time: .standard)))
        }
        if isOutgoing {
            payment.append(StatRow(label: "Inputs", value: details.spends.count.formatted()))
        }
        payment.append(StatRow(label: "Outputs", value: details.outputs.formatted()))
        if isOutgoing, transaction.fee > 0 {
            let rate = Double(transaction.fee) / Double(max(details.vsize, 1))
            payment.append(StatRow(label: "Fee", value: "\(sats(transaction.fee)) at \(rate.formatted(.number.precision(.fractionLength(2)))) sat/vB"))
        }
        result.append(StatGroup(title: "The payment", rows: payment))

        var lock = [StatRow(label: "Address type", value: "Pay-to-Merkle-Root")]
        if let address = wallet?.address {
            lock.append(StatRow(label: "Address", value: address, isCode: true))
        }
        lock.append(StatRow(label: "Leaf 0xc2", value: "SHRINCS"))
        result.append(StatGroup(
            title: "The lock",
            rows: lock,
            note: "Coins at this address can be spent only with a SHRINCS signature. There is no other key. These are the rules SHRINCSnet took up when it restarted on December 23, 2026; they are a draft and may change."
        ))

        if isOutgoing {
            var signature: [StatRow] = []
            let many = details.spends.count > 1
            for (index, spend) in details.spends.enumerated() {
                let counter = index < details.counters.count ? details.counters[index] : nil
                signature.append(StatRow(label: many ? "Input \(index + 1)" : "Kind",
                                         value: ShrincsReceipt.signatureKind(spend)))
                signature.append(StatRow(label: "Size", value: "\(spend.signatureBytes.formatted()) bytes"))
                signature.append(StatRow(label: "Leaf", value: ShrincsReceipt.leafName(spend.leaf)))
                if let number = ShrincsReceipt.compactNumber(spend, counter: counter) {
                    signature.append(StatRow(label: "Compact signature", value: "\(number.formatted()) of 65"))
                }
                if let depth = spend.leafDepth {
                    signature.append(StatRow(label: "Its leaf", value: "\(depth) \(depth == 1 ? "level" : "levels") down, \(spend.leafIndex == 0 ? "left" : "right")"))
                }
            }
            if let signing = wallet?.signing {
                signature.append(StatRow(label: "Compact ones left", value: Self.left(signing)))
            }
            result.append(StatGroup(title: many ? "The signatures" : "The signature", rows: signature, note: signatureNote))

            let ordinary = ShrincsReceipt.taprootSize(inputs: details.spends.count, outputs: details.outputs)
            result.append(StatGroup(
                title: "Footprint",
                rows: [
                    StatRow(label: "This payment", value: "\(details.vsize.formatted()) vB"),
                    StatRow(label: "As a Taproot payment", value: "About \(ordinary.formatted()) vB"),
                    StatRow(label: "Ratio", value: ShrincsReceipt.times(details.vsize, over: ordinary)),
                ],
                note: "Beside an ordinary Taproot payment with the same inputs and outputs. The fee grows with the size."
            ))
        } else if let signing = wallet?.signing {
            result.append(StatGroup(
                title: "Spending it",
                rows: [
                    StatRow(label: "Next signature", value: Self.next(signing)),
                    StatRow(label: "Size", value: "\(signing.nextSignatureBytes.formatted()) bytes"),
                    StatRow(label: "Compact ones left", value: Self.left(signing)),
                ]
            ))
        }

        if let reading {
            var read: [StatRow] = []
            if reading.spends.isEmpty {
                read.append(StatRow(label: "Spends", value: "None from a P2MR address"))
            } else {
                for (index, spend) in reading.spends.enumerated() {
                    read.append(StatRow(label: reading.spends.count > 1 ? "Input \(index + 1)" : "Spent through",
                                        value: spend, isCode: true))
                }
            }
            if !reading.keyTypes.isEmpty {
                read.append(StatRow(label: "Keys", value: reading.keyTypes.joined(separator: ", "), isCode: true))
            }
            read.append(StatRow(label: "P2MR outputs", value: reading.p2mrOutputs.formatted()))
            read.append(StatRow(label: "Read with", value: "get_transaction", isCode: true))
            read.append(StatRow(label: "Address", value: ShrincsnetBroadcaster.endpoint.absoluteString, isCode: true))
            result.append(StatGroup(title: "SHRINCSnet's reading", rows: read))
        }
        return result
    }

    private var signatureNote: String {
        if details.spends.allSatisfy({ $0.kind == "stateful" }) {
            return "A compact signature uses one of the key's 65 one-time slots. This phone counts them, and writes the count down before it signs, so no slot is used twice."
        }
        return "A stateless signature needs no count, so it is always safe, but it is about ten times the size. Words restored from a backup sign this way, since another phone may have used their slots."
    }

    static func left(_ signing: ShrincsSigning) -> String {
        switch signing.kind {
        case .stateful: "\(signing.statefulLeft) of 65"
        case .exhausted: "None"
        case .stateless: "None for restored words"
        }
    }

    private static func next(_ signing: ShrincsSigning) -> String {
        switch signing.kind {
        case .stateful: "Compact (stateful)"
        case .stateless, .exhausted: "Stateless"
        }
    }

    private func sats(_ value: UInt64) -> String {
        AmountFormatter.sats(value, useBitcoinSymbol: SettingsManager.shared.useBitcoinSymbol)
    }

    private func copy() {
        struct Reading: Encodable {
            let height: UInt32?
            let spends: [String]
            let keyTypes: [String]
            let p2mrOutputs: Int
        }
        struct Entries: Encodable {
            let txid: String
            let height: UInt32?
            let vsize: UInt64
            let outputs: Int
            let spends: [ShrincsSpend]
            let counters: [UInt64]
            let paysShrincsAddress: Bool
            let shrincsnet: Reading?
        }
        let entries = Entries(
            txid: transaction.id,
            height: reading?.height ?? transaction.confirmedHeight,
            vsize: details.vsize,
            outputs: details.outputs,
            spends: details.spends,
            counters: details.counters,
            paysShrincsAddress: details.paysShrincsAddress,
            shrincsnet: reading.map { Reading(height: $0.height, spends: $0.spends, keyTypes: $0.keyTypes, p2mrOutputs: $0.p2mrOutputs) }
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
        guard let data = try? encoder.encode(entries), let text = String(data: data, encoding: .utf8) else { return }
        UIPasteboard.general.string = text
        HapticFeedback.notification(.success)
        ConfirmationToast.show("Copied the payment's details")
    }
}
