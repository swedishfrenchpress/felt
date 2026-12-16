import SwiftUI
import UIKit

/// What Espresso's public list says about a vault, as a rail
/// (`RailAccordion`): a second opinion that does not come from this app. On
/// the vault screen from the moment its bitcoin moves back out, right under
/// the block card, and on the receipts of the payments into and out of the
/// vault.
///
/// The rail's steps: the spend in a Bitcoin block, found on Espresso's list,
/// and checked by their tools. While it is under way the card is open; once
/// Espresso has checked the spend it folds to one line. Espresso's sunburst
/// glows subtly behind it in their colours while waiting, blooms fuller once
/// checked, and turns very slowly while it is on screen (DESIGN.md, "Espresso's
/// check").
struct EspressoCheckSection: View {
    let state: EspressoChecks.State
    var isLooking = false
    /// On the vault screen, while the move is watched: the checks tick in as
    /// they land and the card folds by itself once Espresso has checked it.
    var isLive = false
    var onLookAgain: () -> Void = {}

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var folded: Bool
    @State private var settled: Bool
    @State private var ticked: Int

    init(
        state: EspressoChecks.State,
        isLooking: Bool = false,
        isLive: Bool = false,
        startsOpen: Bool = false,
        onLookAgain: @escaping () -> Void = {}
    ) {
        self.state = state
        self.isLooking = isLooking
        self.isLive = isLive
        self.onLookAgain = onLookAgain
        let checked: EspressoCheck? = if case .checked(let check) = state { check } else { nil }
        _settled = State(initialValue: checked != nil)
        _folded = State(initialValue: checked != nil && !startsOpen)
        _ticked = State(initialValue: checked?.namedChecks.count ?? 0)
    }

    private var check: EspressoCheck? {
        if case .checked(let check) = state { return check }
        return nil
    }

    private var isChecked: Bool { check?.passed == true }
    private var checkCount: Int { check?.namedChecks.count ?? EspressoCheck.knownChecks.count }

    var body: some View {
        RailAccordion(
            title: "Checked by Espresso",
            settled: settled,
            folded: folded,
            settledLine: summary,
            settledPassed: check?.verdict == .passed,
            steps: { _ in steps },
            footnote: "From Espresso Systems' public list of vault spends, not from felt.",
            identifier: "espresso-check",
            onToggle: { withAnimation(foldAnimation) { folded.toggle() } }
        ) {
            surface
        } extras: {
            extras
        }
        .task(id: check != nil) { await settleWhenChecked() }
    }

    private var foldAnimation: Animation {
        reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineFold
    }

    // MARK: - Surface

    private var surface: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        // The glow is larger than the section and hangs off its corner, so it
        // rides inside a GeometryReader-constrained canvas and is clipped to
        // the section's shape so its 250×250 frame never inflates layout or
        // accessibility hit bounds.
        let showCream = !folded && isChecked
        return shape
            .fill(showCream ? EspressoPalette.cream : Color(.quaternarySystemFill))
            .animation(FeltMotion.espressoTint, value: showCream)
            .overlay {
                if check == nil || check?.verdict == .passed {
                    GeometryReader { proxy in
                        EspressoGlow(isOpen: !folded, isChecked: isChecked)
                            .position(x: proxy.size.width - 125 + 78, y: 125 - 54)
                    }
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
                }
            }
            .clipShape(shape)
            .accessibilityHidden(true)
    }

    // MARK: - The steps

    /// The steps, stamped by the clock where Espresso's list says when: the
    /// spend's block, and when their list was updated with it.
    private var steps: [RailStep] {
        var steps = [blockStep, listStep, checksStep]
        let moments: [(date: Date, since: Bool)?] = [
            check?.spend.time.map { (Date(timeIntervalSince1970: $0), false) },
            check?.list.updated.map { ($0, false) },
            nil,
        ]
        for (index, stamp) in RailStamp.stamps(moments).enumerated() { steps[index].stamp = stamp }
        return steps
    }

    private var blockStep: RailStep {
        if case .waitingForBlock = state {
            return RailStep(id: "block", title: "In a Bitcoin block", mark: .running,
                            line: "Waiting for its block. Espresso checks only spends in a block.",
                            spoken: "Under way. Waiting for its block")
        }
        let line = check?.spend.height.map { "Block \($0.formatted())" } ?? "In a block"
        return RailStep(id: "block", title: "In a Bitcoin block", mark: .done, line: line, spoken: "Done. \(line)")
    }

    private var listStep: RailStep {
        var step = RailStep(id: "list", title: "On Espresso's list", mark: .future, credit: .espresso, spoken: "To come")
        switch state {
        case .waitingForBlock:
            break
        case .looking:
            step.mark = .running
            step.line = "Reading Espresso's list"
        case .notListed(let lookedAt, let scannedPast, let unreachable):
            if unreachable {
                step.mark = .running
                step.line = "Couldn't reach Espresso's list"
            } else if scannedPast {
                step.mark = .failed
                step.line = "Their list read past its block without it. Their scanner may have missed it; your bitcoin is back either way."
            } else {
                step.mark = .running
                let when = lookedAt.map { ", looked \($0.formatted(.relative(presentation: .named)))" } ?? ""
                step.line = "Not on it yet. They rebuild it about once a block\(when)"
            }
            step.action = RailStep.Action(title: "Look again", identifier: "espresso-look-again", isBusy: isLooking, run: onLookAgain)
        case .checked:
            step.mark = .done
            // When their list had it is the stamp beside this line.
            step.line = "Found on their list"
        }
        step.spoken = spoken(step)
        return step
    }

    private var checksStep: RailStep {
        var step = RailStep(id: "checks", title: "Spend checked", mark: .future, credit: .espresso, spoken: "To come")
        guard let check else { return step }
        let named = check.namedChecks
        if ticked < named.count {
            step.mark = .running
            step.ticks = (named.count, ticked)
            step.line = ticked > 0 ? named[ticked - 1].title : "Reading their checks"
        } else {
            let failed = named.filter { !$0.passed }.count
            switch check.verdict {
            case .passed:
                step.mark = .done
                step.line = "\(named.count) of \(named.count) checks passed"
            case .failed:
                step.mark = .failed
                step.line = failed == 0 ? "Espresso flagged this spend" : "\(failed) of \(named.count) checks did not pass"
            case .unreadable:
                step.mark = .failed
                step.line = "Couldn't read Espresso's checks"
            }
        }
        step.spoken = spoken(step)
        return step
    }

    private func spoken(_ step: RailStep) -> String {
        let where_ = switch step.mark {
        case .future: "To come"
        case .running: "Under way"
        case .done: "Done"
        case .failed: "Did not pass"
        }
        return [where_, step.line.map { "Espresso. \($0)" }].compactMap { $0 }.joined(separator: ". ")
    }

    /// The one line under the title once Espresso has checked the spend.
    private var summary: String? {
        guard let check else { return nil }
        let checks = check.namedChecks
        let failed = checks.filter { !$0.passed }.count
        switch check.verdict {
        case .passed: return "Passed all \(checks.count) checks"
        case .unreadable: return "Couldn't read Espresso's checks"
        case .failed:
            return failed == 0 ? "Espresso flagged this spend" : "\(failed) of \(checks.count) checks did not pass"
        }
    }

    // MARK: - Once it is checked

    @ViewBuilder
    private var extras: some View {
        if let check {
            VStack(alignment: .leading, spacing: 20) {
                RailCheckList(items: check.namedChecks.map {
                    RailCheckList.Item(id: $0.id, title: $0.title, detail: $0.detail, passed: $0.passed)
                })
                facts(check)
                VStack(alignment: .leading, spacing: 0) {
                    EspressoNerdStats(check: check)
                    if let url = EspressoIndex.pageURL(txid: check.spend.txid) {
                        RailLink(
                            title: "Open it in Espresso's explorer",
                            url: url,
                            hint: "Opens Espresso's explorer in your browser. It shows them which transaction you looked up.",
                            identifier: "espresso-explorer-link"
                        )
                    }
                }
            }
        }
    }

    private func facts(_ check: EspressoCheck) -> some View {
        let spend = check.spend
        var rows: [(String, String)] = []
        if let bits = spend.details?.forgeryBitsSpend ?? spend.forgeryBits {
            rows.append(("Strength", "\(bits.formatted(.number.precision(.fractionLength(2)))) bits"))
        }
        if let height = spend.height { rows.append(("Spend", "Block \(height.formatted())")) }
        if let pool = spend.miner?.pool, !pool.isEmpty { rows.append(("Mined by", pool)) }
        if let height = check.funding?.height ?? spend.funding?.height { rows.append(("Vault made", "Block \(height.formatted())")) }
        if let updated = check.list.updated {
            rows.append(("Espresso's list", "Updated \(updated.formatted(.relative(presentation: .named)))"))
        }
        return VStack(spacing: 0) {
            ForEach(rows, id: \.0) { label, value in
                EspressoFactRow(label: label, value: value)
            }
        }
    }

    // MARK: - Timing

    /// How long a finished check stays open before it folds.
    private static let foldHold: Duration = .seconds(1.6)
    /// The checks land this far apart.
    private static let tickGap: Duration = .milliseconds(200)

    /// Espresso's checks come in one copy of their list. Watched on the vault
    /// screen, they light one after another, a fifth of a second apart, and
    /// the card folds a moment after; anywhere else, or under Reduce Motion,
    /// at once.
    private func settleWhenChecked() async {
        guard let check, !settled else { return }
        let count = check.namedChecks.count
        if isLive, !reduceMotion {
            while ticked < count {
                try? await Task.sleep(for: Self.tickGap)
                guard !Task.isCancelled else { return }
                withAnimation(FeltMotion.crossFade) { ticked += 1 }
            }
            try? await Task.sleep(for: Self.foldHold)
            guard !Task.isCancelled else { return }
        } else {
            ticked = count
        }
        withAnimation(foldAnimation) {
            settled = true
            folded = true
        }
    }
}

// MARK: - The glow

/// Espresso's colours, from espressosys.com. The one place outside the system
/// palette, and only behind their own mark (DESIGN.md, "The Espresso Exception").
enum EspressoPalette {
    static let brown = dynamic(light: (182, 114, 55), dark: (224, 160, 107))
    static let tan = dynamic(light: (224, 160, 107), dark: (240, 193, 147))
    static let cream = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 224 / 255, green: 160 / 255, blue: 107 / 255, alpha: 0.09)
            : UIColor(red: 1, green: 247 / 255, blue: 239 / 255, alpha: 1)
    })

    private static func dynamic(light: (CGFloat, CGFloat, CGFloat), dark: (CGFloat, CGFloat, CGFloat)) -> Color {
        Color(UIColor { traits in
            let c = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: c.0 / 255, green: c.1 / 255, blue: c.2 / 255, alpha: 1)
        })
    }
}

/// Espresso's sunburst behind the section: blurred light under a faint sharp
/// mark. It shows a little while closed once checked, blooms as the section
/// opens, and turns once every 140 seconds while it is on screen.
private struct EspressoGlow: View {
    let isOpen: Bool
    let isChecked: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// When the turn started: the angle is read off the clock.
    @State private var start = Date()

    private var opacity: Double {
        if isOpen { return isChecked ? 1 : 0.5 }
        return isChecked ? 0.45 : 0
    }

    var body: some View {
        // The turn moves the glow a fraction of a point a frame, so it is
        // drawn at a low rate rather than redrawing the blurred mark at the
        // display's full rate for a change nobody can see. The sunburst itself
        // is rasterized once so the 20 Hz tick only rotates a GPU layer.
        TimelineView(.animation(minimumInterval: FeltMotion.espressoGlowFrameInterval, paused: reduceMotion)) { context in
            EspressoSunburst(isChecked: isChecked)
                .rotationEffect(.degrees(reduceMotion ? 0 : turn(at: context.date)))
        }
        .animation(FeltMotion.espressoGlowBloom) {
            $0.scaleEffect(isOpen || reduceMotion ? 1 : 0.9)
                .rotationEffect(.degrees(isOpen || reduceMotion ? 0 : -10))
        }
        .animation(FeltMotion.espressoGlowFade) {
            $0.opacity(opacity)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func turn(at date: Date) -> Double {
        let elapsed = date.timeIntervalSince(start)
        return elapsed.truncatingRemainder(dividingBy: FeltMotion.espressoGlowTurnPeriod)
            / FeltMotion.espressoGlowTurnPeriod * 360
    }
}

/// The static sunburst layers for `EspressoGlow`: a pre-rasterized 26 pt blur
/// (padded by 52 pt so the blur is never clipped at the texture's edge) under
/// a sharp mark. Keeping this separate from the 20 Hz `TimelineView` lets
/// SwiftUI rotate a cached texture instead of re-blurring on every tick.
private struct EspressoSunburst: View, Equatable {
    let isChecked: Bool

    var body: some View {
        ZStack {
            EspressoMark()
                .fill(EspressoPalette.tan)
                .frame(width: 250, height: 250)
                .blur(radius: 26)
                .padding(52)
                .drawingGroup()
                .opacity(isChecked ? 0.7 : 0.45)
                .animation(FeltMotion.espressoGlowFade, value: isChecked)
            EspressoMark()
                .fill(EspressoPalette.brown)
                .frame(width: 250, height: 250)
                .opacity(0.16)
        }
        .frame(width: 250, height: 250)
    }
}

// MARK: - Statistics for nerds

/// Everything Espresso's list holds about the vault, for whoever wants it:
/// the spend, the lock, the payment in, the checks by their own names, and
/// the list itself.
private struct EspressoNerdStats: View {
    let check: EspressoCheck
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
                    }
                }
                Button("Copy Espresso's entries as JSON", action: copy)
                    .textLinkButton()
                    .accessibilityIdentifier("espresso-copy-json")
            }
            .padding(.top, 4)
        } label: {
            Text("Statistics for nerds")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .disclosureGroupStyle(EspressoDisclosureStyle(headerPadding: EdgeInsets(top: 12, leading: 0, bottom: 12, trailing: 0)))
        .accessibilityIdentifier("espresso-nerd-stats")
    }

    private struct StatRow {
        var label: String
        var value: String
        var isCode = false
    }

    private struct StatGroup {
        var title: String
        var rows: [StatRow]
    }

    private var groups: [StatGroup] {
        let spend = check.spend
        var result: [StatGroup] = []

        var spendRows = [StatRow(label: "Transaction ID", value: spend.txid, isCode: true)]
        if let n = spend.n { spendRows.append(StatRow(label: "Input", value: "\(n)")) }
        spendRows += blockRows(spend)
        if let value = spend.value, let out = spend.outValue {
            spendRows.append(StatRow(label: "In and out", value: "\(sats(value)) in, \(sats(out)) out"))
        }
        if let fee = spend.fee { spendRows.append(StatRow(label: "Fee", value: feeText(fee, rate: spend.feeRate))) }
        if let vsize = spend.vsize { spendRows.append(StatRow(label: "Size", value: "\(vsize.formatted()) vB")) }
        if let items = spend.details?.witnessItems, let bytes = spend.details?.witnessBytes {
            spendRows.append(StatRow(label: "Witness", value: "\(items) items, \(bytes.formatted()) bytes"))
        }
        result.append(StatGroup(title: "The spend that opened the vault", rows: spendRows))

        var lock: [StatRow] = []
        if let mode = spend.mode { lock.append(StatRow(label: "Mode", value: mode, isCode: true)) }
        if let layout = spend.layout { lock.append(StatRow(label: "Layout", value: layout, isCode: true)) }
        if let level = spend.level { lock.append(StatRow(label: "Level", value: "\(level)")) }
        if let bits = spend.details?.forgeryBitsSpend ?? spend.forgeryBits {
            lock.append(StatRow(label: "Forgery work", value: "2^\(bits.formatted(.number.precision(.fractionLength(2)))) tries per forged transaction"))
        }
        if let bytes = spend.scriptBytes {
            let ops = spend.scriptOps.map { ", \($0) operations" } ?? ""
            lock.append(StatRow(label: "Script", value: "\(bytes.formatted()) bytes\(ops)"))
        }
        if let hash = spend.scriptSHA256 { lock.append(StatRow(label: "Script SHA-256", value: hash, isCode: true)) }
        if let lengths = spend.details?.tLengths ?? spend.lengths {
            lock.append(StatRow(label: "Signature lengths", value: lengths.map(String.init).joined(separator: ", ")))
        }
        if let arrangements = spend.details?.arrangements {
            let cutoff = spend.details?.cutoff.map { " of a cutoff of \($0)" } ?? ""
            lock.append(StatRow(label: "Orderings left to a forger", value: "\(arrangements)\(cutoff)"))
        }
        if let model = spend.details?.model { lock.append(StatRow(label: "Model", value: model)) }
        if !lock.isEmpty { result.append(StatGroup(title: "The lock", rows: lock)) }

        if let funding = check.funding {
            var rows = [StatRow(label: "Transaction ID", value: funding.txid, isCode: true)]
            if let n = funding.n { rows.append(StatRow(label: "Output", value: "\(n)")) }
            rows += blockRows(funding)
            if let value = funding.value { rows.append(StatRow(label: "Amount", value: sats(value))) }
            if let fee = funding.fee { rows.append(StatRow(label: "Fee", value: feeText(fee, rate: funding.feeRate))) }
            if funding.derived == true {
                rows.append(StatRow(label: "Found", value: "Through its spend. A vault's lock is hidden until then."))
            }
            result.append(StatGroup(title: "The payment into the vault", rows: rows))
        }

        let checks = spend.checks.sorted { $0.key < $1.key }.map {
            StatRow(label: $0.key, value: $0.value ? "passed" : "did not pass", isCode: false)
        }
        result.append(StatGroup(title: "Espresso's checks, as recorded", rows: checks + [StatRow(label: "Verdict", value: spend.ok ? "ok" : "not ok")]))

        let list = check.list
        var listRows = [StatRow(label: "Format", value: "Version \(list.version), \(list.chain == "main" ? "Bitcoin mainnet" : list.chain)")]
        if let start = list.startHeight, let tip = list.tipHeight {
            listRows.append(StatRow(label: "Scanned", value: "Blocks \(start.formatted()) to \(tip.formatted())"))
        }
        listRows.append(StatRow(label: "Entries", value: "\(list.entryCount.formatted()) payments into and out of vaults"))
        if let updated = list.updated {
            listRows.append(StatRow(label: "Written by Espresso", value: updated.formatted(date: .abbreviated, time: .standard)))
        }
        listRows.append(StatRow(label: "Address", value: EspressoIndex.url.absoluteString, isCode: true))
        result.append(StatGroup(title: "Espresso's list", rows: listRows))
        return result
    }

    private func blockRows(_ entry: EspressoEntry) -> [StatRow] {
        var rows: [StatRow] = []
        if let height = entry.height {
            let place = entry.position.map { ", transaction \($0.formatted())" } ?? ""
            rows.append(StatRow(label: "Block", value: "\(height.formatted())\(place)"))
        }
        if let hash = entry.blockHash { rows.append(StatRow(label: "Block hash", value: hash, isCode: true)) }
        if let time = entry.time {
            rows.append(StatRow(label: "Block time", value: Date(timeIntervalSince1970: time).formatted(date: .abbreviated, time: .standard)))
        }
        if let miner = entry.miner {
            let value = [miner.pool, miner.tag.map { "tag \($0)" }].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ", ")
            if !value.isEmpty { rows.append(StatRow(label: "Miner", value: value)) }
        }
        return rows
    }

    private func sats(_ value: UInt64) -> String {
        AmountFormatter.sats(value, useBitcoinSymbol: SettingsManager.shared.useBitcoinSymbol)
    }

    private func feeText(_ fee: UInt64, rate: Double?) -> String {
        let rateText = rate.map { " at \($0.formatted(.number.precision(.fractionLength(2)))) sat/vB" } ?? ""
        return sats(fee) + rateText
    }

    private func copy() {
        struct Entries: Encodable {
            let spend: EspressoEntry
            let funding: EspressoEntry?
        }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
        guard let data = try? encoder.encode(Entries(spend: check.spend, funding: check.funding)),
              let text = String(data: data, encoding: .utf8) else { return }
        UIPasteboard.general.string = text
        HapticFeedback.notification(.success)
        ConfirmationToast.show("Copied Espresso's entries")
    }
}

/// A label and its value in Espresso's section, and in SHRINCSnet's check.
/// Codes (transaction IDs, hashes) are set in the mono face and can be
/// selected.
struct EspressoFactRow: View {
    let label: String
    let value: String
    var isCode = false

    var body: some View {
        PaymentDetailPair(label: label) {
            Text(value)
                .font(isCode ? .caption.monospaced() : .footnote)
                .fontWeight(.regular)
                .textSelection(.enabled)
        }
        .font(.footnote)
        .padding(.vertical, 6)
        .accessibilityElement(children: .combine)
    }
}

// MARK: - Opening and closing

/// A row that opens what is under it: the whole row is the button, with a
/// chevron that turns. The content fades in as the section grows. Also opens
/// SHRINCSnet's Statistics for nerds.
struct EspressoDisclosureStyle: DisclosureGroupStyle {
    var headerPadding: EdgeInsets

    func makeBody(configuration: Configuration) -> some View {
        DisclosureBody(configuration: configuration, headerPadding: headerPadding)
    }

    private struct DisclosureBody: View {
        let configuration: Configuration
        let headerPadding: EdgeInsets
        @Environment(\.accessibilityReduceMotion) private var reduceMotion

        var body: some View {
            VStack(alignment: .leading, spacing: 0) {
                Button {
                    HapticFeedback.selection()
                    withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.disclosure) {
                        configuration.isExpanded.toggle()
                    }
                } label: {
                    HStack(spacing: 8) {
                        configuration.label
                        Image(systemName: "chevron.down")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.tertiary)
                            .rotationEffect(.degrees(configuration.isExpanded ? 180 : 0))
                            .accessibilityHidden(true)
                    }
                    .padding(headerPadding)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityValue(configuration.isExpanded ? "Expanded" : "Collapsed")
                .accessibilityHint(configuration.isExpanded ? "Hides the details" : "Shows the details")

                if configuration.isExpanded {
                    configuration.content
                        .transition(.opacity)
                }
            }
        }
    }
}
