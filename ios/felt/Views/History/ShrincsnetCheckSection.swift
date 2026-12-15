import SwiftUI

/// What SHRINCSnet's own tools say about a payment, as a rail (`RailAccordion`),
/// the way Espresso's check sits on a vault's receipts: a second opinion that
/// does not come from felt. On SHRINCSnet receipts, under the rows.
///
/// The steps: for a payment out, the signature checked on this phone before it
/// left; the payment in a SHRINCSnet block, which means the network's nodes
/// checked its SHRINCS signature as a rule of the chain; and SHRINCSnet's
/// explorer reading, with its own code, which leaf it was spent through.
/// While it is under way the card is open; once read it folds to one line.
struct ShrincsnetCheckSection: View {
    let transaction: WalletTransaction
    let details: ShrincsTransactionDetails

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var reading: ShrincsnetReading?
    @State private var isLooking = false
    @State private var unreachable = false
    @State private var folded = false
    @State private var userToggled = false

    private var isOutgoing: Bool { !details.spends.isEmpty }
    private var settled: Bool { readingStep.mark == .done || readingStep.mark == .failed }

    var body: some View {
        RailAccordion(
            title: "Checked by SHRINCSnet",
            settled: settled,
            folded: folded,
            settledLine: summary,
            settledPassed: readingStep.mark == .done,
            steps: { _ in steps },
            footnote: "From SHRINCSnet's own node and explorer, not from felt. SHRINCSnet's consensus code has not been reviewed.",
            identifier: "shrincsnet-check",
            onToggle: {
                userToggled = true
                withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineFold) { folded.toggle() }
            }
        ) {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(Color(.quaternarySystemFill))
                .accessibilityHidden(true)
        } extras: {
            if let url = BitcoinNetwork.shrincsnet.transactionExplorerURL(txid: transaction.id) {
                RailLink(
                    title: "Open it in SHRINCSnet's explorer",
                    url: url,
                    hint: "Opens SHRINCSnet's explorer in your browser.",
                    identifier: "shrincsnet-explorer-link"
                )
            }
        }
        // Looks again when the payment lands in a block.
        .task(id: transaction.confirmedHeight) { await look() }
    }

    private func look() async {
        isLooking = true
        let answer = await ShrincsnetLookup.shared.reading(txid: transaction.id)
        isLooking = false
        unreachable = answer == nil
        if let answer { reading = answer }
        // Folds by itself once read, unless it was opened or closed by hand.
        if settled, !userToggled {
            withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineFold) { folded = true }
        }
    }

    // MARK: - The steps

    private var steps: [RailStep] {
        var steps = isOutgoing ? [phoneStep, blockStep, readingStep] : [blockStep, readingStep]
        let block = reading?.blockTime ?? transaction.confirmedAt
        let moments: [(date: Date, since: Bool)?] = isOutgoing
            // When the phone checked it is not kept, so that step has no time.
            ? [nil, block.map { ($0, false) }, nil]
            : [block.map { ($0, false) }, nil]
        for (index, stamp) in RailStamp.stamps(moments).enumerated() { steps[index].stamp = stamp }
        return steps
    }

    /// felt checks every SHRINCS spend against SHRINCSnet's rules before it
    /// hands it to the network, and refuses to send one that fails.
    private var phoneStep: RailStep {
        let kind = details.spends.allSatisfy { $0.kind == "stateful" } ? "compact" : "stateless"
        let line = "Its \(kind) SHRINCS signature passed SHRINCSnet's rules before it left"
        return RailStep(id: "phone", title: "Checked on this phone", mark: .done, line: line, spoken: "Done. \(line)")
    }

    private var blockStep: RailStep {
        guard let height = reading?.height ?? transaction.confirmedHeight else {
            let line = "Waiting for its block"
            return RailStep(id: "block", title: "In a SHRINCSnet block", mark: .running, line: line,
                            credit: .shrincsnet, spoken: "Under way. \(line)")
        }
        let line = isOutgoing
            ? "Block \(height.formatted()). Its nodes checked the signature as a rule of the chain"
            : "Block \(height.formatted())"
        return RailStep(id: "block", title: "In a SHRINCSnet block", mark: .done, line: line,
                        credit: .shrincsnet, spoken: "Done. \(line)")
    }

    private var readingStep: RailStep {
        var step = RailStep(id: "reading", title: "Read by SHRINCSnet's explorer", mark: .future,
                            credit: .shrincsnet, spoken: "To come")
        if let reading {
            if isOutgoing {
                if reading.spentThroughSHRINCS {
                    step.mark = .done
                    step.lights = true
                    step.line = "Spent through the SHRINCS leaf (0xc2)"
                } else if reading.spends.isEmpty {
                    step.mark = .running
                    step.line = "No P2MR spend read yet"
                } else {
                    step.mark = .failed
                    step.line = "Read as \(reading.spends.joined(separator: ", "))"
                }
            } else if reading.p2mrOutputs > 0 {
                step.mark = .done
                step.lights = true
                step.line = "Paid to a Pay-to-Merkle-Root address"
            } else {
                step.mark = .failed
                step.line = "No P2MR output read"
            }
        } else if isLooking {
            step.mark = .running
            step.line = "Reading SHRINCSnet's explorer"
        } else if unreachable {
            step.mark = .running
            step.line = "Couldn't reach SHRINCSnet"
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
        let block = (reading?.height).map { ", block \($0.formatted())" } ?? ""
        return (isOutgoing ? "Spent through the SHRINCS leaf" : "Paid to a P2MR address") + block
    }
}
