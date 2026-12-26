import ShrincsKit
import SwiftUI
import UIKit

/// What SHRINCSnet's own tools say about a payment, as a rail (`RailAccordion`),
/// the way Espresso's check sits on a vault's receipts: a second opinion that
/// does not come from felt. On SHRINCSnet receipts, under the rows.
///
/// The steps: for a payment out, the signature checked on this phone before it
/// left; the payment in a SHRINCSnet block, which means the network's nodes
/// checked its SHRINCS signature as a rule of the chain; and SHRINCSnet's
/// explorer reading, with its own code, that it was spent with SHRINCS.
/// While it is under way the card is open, and it is under way until the
/// payment is in a block: a payment the explorer has read but no block holds
/// yet has not been through the check the card is named for. Once it is in a
/// block and read, its last step lights, and a moment later the card settles
/// and folds to one line, as Espresso's does.
/// Opened by hand, it holds, on a payment out, the key's two trees with
/// the path its signature took (`ShrincsKeyFigure`); then a few facts,
/// Statistics for nerds and a link to SHRINCSnet's explorer, laid out as
/// Espresso's check is. A reading of a payment in a block is kept, so the
/// receipt opens folded the next time rather than reading again.
struct ShrincsnetCheckSection: View {
    let transaction: WalletTransaction
    let details: ShrincsTransactionDetails
    /// The wallet's SHRINCS address and its signing state.
    var wallet: ShrincsWalletDetails?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var reading: ShrincsnetReading?
    @State private var readAt: Date?
    @State private var isLooking = false
    @State private var unreachable = false
    @State private var folded: Bool
    /// The card has settled: it has its mark and one line, and can be opened.
    /// A reading that lands while watched shows its lit step first.
    @State private var shown: Bool
    /// The reading was kept from before: it is final, so nothing is read again.
    private let wasKept: Bool

    init(transaction: WalletTransaction, details: ShrincsTransactionDetails, wallet: ShrincsWalletDetails? = nil) {
        self.transaction = transaction
        self.details = details
        self.wallet = wallet
        // Only a reading that can no longer change is taken as kept.
        let kept = ShrincsnetReadingStore.shared.reading(txid: transaction.id)
            .flatMap { $0.reading.isFinal(outgoing: !details.spends.isEmpty) ? $0 : nil }
        wasKept = kept != nil
        _reading = State(initialValue: kept?.reading)
        _readAt = State(initialValue: kept?.readAt)
        _folded = State(initialValue: kept != nil)
        _shown = State(initialValue: kept != nil)
    }

    private var isOutgoing: Bool { !details.spends.isEmpty }

    /// Read, and in a block; or read as something that does not pass, which
    /// a block would not change.
    private var settled: Bool {
        switch readingStep.mark {
        case .failed: true
        case .done: blockStep.mark == .done
        case .future, .running: false
        }
    }

    var body: some View {
        RailAccordion(
            title: "Checked by SHRINCSnet",
            settled: settled && shown,
            folded: folded,
            settledLine: summary,
            settledPassed: isChecked,
            steps: { _ in steps },
            footnote: "A SHRINCSnet block takes a spend only once its nodes have checked its SHRINCS signature. From SHRINCSnet's own node and explorer, not from felt; its consensus code has not been reviewed.",
            identifier: "shrincsnet-check",
            onToggle: {
                withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineFold) { folded.toggle() }
            }
        ) {
            surface
        } extras: {
            VStack(alignment: .leading, spacing: 20) {
                if let figure {
                    ShrincsKeyFigure(signed: figure.signed, signatureBytes: figure.bytes)
                        .padding(.top, 6)
                }
                VStack(spacing: 0) {
                    ForEach(facts, id: \.0) { label, value in
                        EspressoFactRow(label: label, value: value)
                    }
                }
                VStack(alignment: .leading, spacing: 0) {
                    ShrincsnetNerdStats(transaction: transaction, details: details, wallet: wallet, reading: reading)
                    if let url = BitcoinNetwork.shrincsnet.transactionExplorerURL(txid: transaction.id) {
                        RailLink(
                            title: "Open it in SHRINCSnet's explorer",
                            url: url,
                            hint: "Opens SHRINCSnet's explorer in your browser.",
                            identifier: "shrincsnet-explorer-link"
                        )
                    }
                }
            }
        }
        // Looks again when the payment lands in a block.
        .task(id: transaction.confirmedHeight) { await look() }
    }

    private func look() async {
        // A kept reading is of a payment in a block, and final.
        guard !wasKept || reading == nil else { return }
        isLooking = true
        let answer = await ShrincsnetLookup.shared.reading(txid: transaction.id)
        // Looked at again because the payment reached a block: that look
        // says what this one, cut short, could not.
        guard !Task.isCancelled else { return }
        let date = Date()
        withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade) {
            isLooking = false
            unreachable = answer == nil
            if let answer {
                reading = answer
                readAt = date
            }
        }
        if let answer, answer.isFinal(outgoing: isOutgoing) {
            ShrincsnetReadingStore.shared.keep(answer, txid: transaction.id, at: date)
        }
        // From here on it is about what is known now, from this look or an
        // earlier one: a payment read before its block settles when the
        // wallet learns of the block, even if this look could not reach
        // SHRINCSnet.
        // Read while watched, as Espresso's check: the step lights, holds,
        // then the card settles and folds in one motion. What is under the
        // rail, the figure too, is drawn when it is opened by hand. Under
        // Reduce Motion, at once.
        guard settled, !shown else { return }
        if !reduceMotion {
            try? await Task.sleep(for: FeltMotion.shrincsnetFoldHold)
            guard !Task.isCancelled else { return }
        }
        withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineFold) {
            shown = true
            folded = true
        }
    }

    /// The figure, for a payment out signed through the SHRINCS leaf.
    private var figure: (signed: ShrincsKeyFigure.Signed, bytes: Int)? {
        guard let spend = details.spends.first(where: { $0.leaf == "pqc" }) else { return nil }
        if spend.kind == "stateless" { return (.stateless, spend.signatureBytes) }
        guard let number = ShrincsReceipt.compactNumber(spend, counter: details.counters.first) else { return nil }
        return (.compact(number: number), spend.signatureBytes)
    }

    // MARK: - Surface

    private var isChecked: Bool { settled && readingStep.mark == .done }

    /// As Espresso's: a neutral card with a soft, still cyan light in its
    /// corner, fuller once read and open, when the card takes SHRINCSnet's
    /// tint. No light on a reading that did not pass.
    private var surface: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        let tinted = !folded && isChecked
        return shape
            .fill(tinted ? ShrincsnetPalette.tint : Color(.quaternarySystemFill))
            .animation(FeltMotion.espressoTint, value: tinted)
            .overlay {
                if readingStep.mark != .failed {
                    GeometryReader { proxy in
                        Ellipse()
                            .fill(RadialGradient(colors: [ShrincsnetPalette.cyan, ShrincsnetPalette.cyan.opacity(0)],
                                                 center: .center, startRadius: 0, endRadius: 110))
                            .frame(width: 220, height: 200)
                            .position(x: proxy.size.width - 40, y: 20)
                            .opacity(tinted ? 0.3 : 0.12)
                            .animation(FeltMotion.espressoGlowFade, value: tinted)
                    }
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
                }
            }
            .clipShape(shape)
            .accessibilityHidden(true)
    }

    // MARK: - Once it is read

    /// The few things worth seeing without opening the statistics.
    private var facts: [(String, String)] {
        var rows: [(String, String)] = []
        if let spend = details.spends.first {
            rows.append(("Signed with", ShrincsReceipt.signatureKind(spend, counter: details.counters.first)))
            rows.append(("Signature", "\(spend.signatureBytes.formatted()) bytes"))
        } else {
            rows.append(("Paid to", "Pay-to-Merkle-Root"))
            // Receiving signs nothing; what the next payment will sign with.
            if let signing = wallet?.signing {
                rows.append(("Next signature", Self.next(signing)))
            }
        }
        if let height = reading?.height ?? transaction.confirmedHeight {
            rows.append(("Block", height.formatted()))
        }
        if let readAt {
            rows.append(("SHRINCSnet's explorer", "Read \(readAt.formatted(.relative(presentation: .named)))"))
        }
        return rows
    }

    /// "Compact, 2 of 65", or "Stateless" for words with no count here or
    /// once all 65 are used.
    static func next(_ signing: ShrincsSigning) -> String {
        switch signing.kind {
        case .stateful: "Compact, \((65 - Int(signing.statefulLeft) + 1).formatted()) of 65"
        case .stateless, .exhausted: "Stateless"
        }
    }

    // MARK: - The steps

    private var steps: [RailStep] {
        var steps = isOutgoing ? [phoneStep, blockStep, readingStep] : [blockStep, readingStep]
        // Every step by the clock, as Espresso's: when it was sent (the
        // phone checks it just before), its block's time, and when
        // SHRINCSnet's explorer read it.
        let block = reading?.blockTime ?? transaction.confirmedAt
        let read = readingStep.mark == .done || readingStep.mark == .failed ? readAt : nil
        let moments: [(date: Date, since: Bool)?] = isOutgoing
            ? [(transaction.date, false), block.map { ($0, false) }, read.map { ($0, false) }]
            : [block.map { ($0, false) }, read.map { ($0, false) }]
        for (index, stamp) in RailStamp.stamps(moments).enumerated() { steps[index].stamp = stamp }
        return steps
    }

    /// felt checks every SHRINCS spend against SHRINCSnet's rules before it
    /// hands it to the network, and refuses to send one that fails.
    private var phoneStep: RailStep {
        let kind = details.spends.allSatisfy { $0.kind == "stateful" } ? "compact" : "stateless"
        // The title says it was checked; the line says what was.
        let line = "\(kind.prefix(1).uppercased() + kind.dropFirst()) signature"
        return RailStep(id: "phone", title: "Checked on this phone", mark: .done, line: line, spoken: "Done. \(line)")
    }

    private var blockStep: RailStep {
        guard let height = reading?.height ?? transaction.confirmedHeight else {
            let line = "Waiting for its block"
            return RailStep(id: "block", title: "In a SHRINCSnet block", mark: .running, line: line,
                            spoken: "Under way. \(line)")
        }
        let line = "Block \(height.formatted())"
        return RailStep(id: "block", title: "In a SHRINCSnet block", mark: .done, line: line,
                        spoken: "Done. \(line)")
    }

    private var readingStep: RailStep {
        var step = RailStep(id: "reading", title: "Read by SHRINCSnet's explorer", mark: .future,
                            spoken: "To come")
        if let reading {
            if isOutgoing {
                if reading.spentThroughSHRINCS {
                    step.mark = .done
                    step.lights = true
                    step.line = "Spent with a SHRINCS key"
                } else if reading.spends.isEmpty {
                    step.mark = .running
                    step.line = "No P2MR spend read yet"
                } else {
                    step.mark = .failed
                    step.line = "Read as \((reading.spends + reading.keyTypes).joined(separator: ", "))"
                }
            } else if reading.p2mrOutputs > 0 {
                step.mark = .done
                step.lights = true
                step.line = "Paid to a P2MR address"
            } else {
                step.mark = .failed
                step.line = "No P2MR output read"
            }
        } else if isLooking {
            step.mark = .running
            step.line = "Reading SHRINCSnet's explorer"
        } else if unreachable {
            step.mark = .running
            step.line = "Couldn't get SHRINCSnet's reading"
            step.action = RailStep.Action(title: "Look again", identifier: "shrincsnet-look-again", isBusy: isLooking) {
                Task { await look() }
            }
        }
        step.spoken = [Self.word(step.mark), step.line].compactMap { $0 }.joined(separator: ". ")
        return step
    }

    private static func word(_ mark: RailStep.Mark) -> String {
        switch mark {
        case .future: "To come"
        case .running: "Under way"
        case .done: "Done"
        case .failed: "Did not pass"
        }
    }

    /// The one line under the title once SHRINCSnet has read it.
    private var summary: String? {
        guard reading != nil else { return nil }
        let step = readingStep
        guard step.mark == .done else { return step.line }
        let block = (reading?.height ?? transaction.confirmedHeight).map { ", block \($0.formatted())" } ?? ""
        return (isOutgoing ? "Spent with a SHRINCS key" : "Paid to a P2MR address") + block
    }
}

// MARK: - Colours

/// SHRINCSnet's cyan, from its mark (`SignetMark.shrincsnetColor`), and the
/// card's tint while open. Only in this section and the network's mark.
enum ShrincsnetPalette {
    static let cyan = SignetMark.shrincsnetColor
    static let tint = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 33 / 255, green: 184 / 255, blue: 242 / 255, alpha: 0.09)
            : UIColor(red: 237 / 255, green: 248 / 255, blue: 254 / 255, alpha: 1)
    })
}
