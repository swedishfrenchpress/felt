import SwiftUI
import UIKit

/// What Espresso's public list says about a vault, as a section that opens:
/// a second opinion that does not come from this app. On the vault screen
/// from the moment its bitcoin moves back out, and on the receipts of the
/// payments into and out of the vault.
///
/// Once Espresso has checked the vault, their sunburst glows behind the
/// section in their colours and turns, very slowly, while it is on screen
/// (DESIGN.md, "Espresso's check"). Until then it is grey.
struct EspressoCheckSection: View {
    let state: EspressoChecks.State
    var isLooking = false
    var onLookAgain: () -> Void = {}

    @State private var isOpen: Bool

    init(state: EspressoChecks.State, isLooking: Bool = false, startsOpen: Bool = false, onLookAgain: @escaping () -> Void = {}) {
        self.state = state
        self.isLooking = isLooking
        self.onLookAgain = onLookAgain
        _isOpen = State(initialValue: startsOpen)
    }

    private var check: EspressoCheck? {
        if case .checked(let check) = state { return check }
        return nil
    }

    private var isChecked: Bool { check?.passed == true }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        DisclosureGroup(isExpanded: $isOpen) {
            content
                .padding(.horizontal, 16)
                .padding(.bottom, 18)
        } label: {
            header
        }
        .disclosureGroupStyle(EspressoDisclosureStyle(headerPadding: EdgeInsets(top: 14, leading: 16, bottom: 14, trailing: 16)))
        .background {
            surface
                .accessibilityHidden(true)
        }
        .clipShape(shape)
        .contentShape(shape)
        .accessibilityIdentifier("espresso-check")
    }

    // MARK: - Surface

    private var surface: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        // The glow is larger than the section and hangs off its corner, so it
        // rides inside a GeometryReader-constrained canvas and is clipped to
        // the section's shape so its 250×250 frame never inflates layout or
        // accessibility hit bounds.
        return shape
            .fill(isOpen && isChecked ? EspressoPalette.cream : Color(.quaternarySystemFill))
            .animation(FeltMotion.espressoTint, value: isOpen)
            .overlay {
                if check == nil || check?.verdict == .passed {
                    GeometryReader { proxy in
                        EspressoGlow(isOpen: isOpen, isChecked: isChecked)
                            .position(x: proxy.size.width - 125 + 78, y: 125 - 54)
                    }
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
                }
            }
            .clipShape(shape)
    }

    // MARK: - Header

    private var header: some View {
        HStack(spacing: 12) {
            switch check?.verdict {
            case .passed?:
                verdictMark("checkmark.circle.fill", .green)
            case .failed?:
                verdictMark("xmark.circle.fill", .red)
            case .unreadable?, nil:
                EmptyView()
            }
            VStack(alignment: .leading, spacing: 2) {
                Text("Checked by Espresso")
                    .font(.body.weight(.medium))
                    .foregroundStyle(.primary)
                Text(summary)
                    .cashuText(.metadata)
                    .foregroundStyle(check?.verdict == .failed ? AnyShapeStyle(Color.red) : AnyShapeStyle(.secondary))
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .combine)
    }

    private func verdictMark(_ symbol: String, _ color: Color) -> some View {
        Image(systemName: symbol)
            .font(.title3)
            .symbolRenderingMode(.palette)
            .foregroundStyle(.white, color)
            .accessibilityHidden(true)
    }

    /// The one line under the title, closed or open.
    private var summary: String {
        switch state {
        case .waitingForBlock: return "Once its block comes"
        case .looking: return "Looking at Espresso's list"
        case .notListed(_, let scannedPast, let unreachable):
            if unreachable { return "Couldn't reach Espresso's list" }
            return scannedPast ? "Not on Espresso's list" : "Not on their list yet"
        case .checked(let check):
            let checks = check.namedChecks
            let failed = checks.filter { !$0.passed }.count
            switch check.verdict {
            case .passed: return "Passed all \(checks.count) checks"
            case .unreadable: return "Couldn't read Espresso's checks"
            case .failed:
                return failed == 0 ? "Espresso flagged this spend" : "\(failed) of \(checks.count) checks did not pass"
            }
        }
    }

    // MARK: - Content

    @ViewBuilder
    private var content: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(explanation)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            if let check {
                checkList(check.namedChecks.map { ($0.title, $0.detail, Optional($0.passed)) })
                facts(check)
                EspressoNerdStats(check: check)
                source(spend: check.spend.txid)
            } else {
                VStack(alignment: .leading, spacing: 14) {
                    Text("What Espresso will check")
                        .font(.subheadline.weight(.semibold))
                    checkList(EspressoCheck.knownChecks.map { ($0.title, nil, nil) })
                }
                if case .notListed = state {
                    lookAgain
                }
                Text("From Espresso Systems' public list of vault spends, not from felt.")
                    .cashuText(.metadata)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private var explanation: String {
        switch state {
        case .waitingForBlock:
            return "Espresso checks a vault spend once it is in a block. Yours should be on their list a few minutes after that."
        case .looking:
            return "felt is reading Espresso's public list of vault spends."
        case .notListed(let lookedAt, let scannedPast, let unreachable):
            if unreachable {
                return "felt couldn't download Espresso's list. Check your connection and look again."
            }
            if scannedPast {
                return "Espresso's list has read past the block your spend is in and does not include it. Their scanner may have missed it. Your bitcoin is back in your wallet either way."
            }
            let when = lookedAt.map { " felt looked \($0.formatted(.relative(presentation: .named)))." } ?? ""
            return "Their list is updated about once a block, so a spend this new may not be on it yet." + when
        case .checked(let check):
            switch check.verdict {
            case .passed:
                return "Espresso Systems, who designed the vault, found your spend on Bitcoin and checked it with their own tools. Every check passed."
            case .failed:
                return "Espresso Systems, who designed the vault, found your spend on Bitcoin, and their own tools flagged it. What did not pass is marked below."
            case .unreadable:
                return "Espresso Systems list your spend, but felt can't read how they checked it. Their explorer shows it."
            }
        }
    }

    private func checkList(_ rows: [(title: String, detail: String?, passed: Bool?)]) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                HStack(alignment: .top, spacing: 12) {
                    checkMark(row.passed)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(row.title)
                            .font(row.passed == nil ? .subheadline : .subheadline.weight(.medium))
                            .foregroundStyle(row.passed == nil ? .secondary : .primary)
                        if let detail = row.detail {
                            Text(detail)
                                .cashuText(.metadata)
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
                .accessibilityElement(children: .combine)
                .accessibilityValue(row.passed.map { $0 ? "Passed" : "Did not pass" } ?? "Not checked yet")
            }
        }
    }

    @ViewBuilder
    private func checkMark(_ passed: Bool?) -> some View {
        switch passed {
        case .some(true):
            Image(systemName: "checkmark.circle.fill")
                .symbolRenderingMode(.palette)
                .foregroundStyle(.white, .green)
                .font(.title3)
        case .some(false):
            Image(systemName: "xmark.circle.fill")
                .symbolRenderingMode(.palette)
                .foregroundStyle(.white, .red)
                .font(.title3)
        case .none:
            Image(systemName: "circle")
                .foregroundStyle(.tertiary)
                .font(.title3)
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

    private var lookAgain: some View {
        HStack(spacing: 10) {
            Button("Look again", action: onLookAgain)
                .textLinkButton()
                .disabled(isLooking)
                .accessibilityIdentifier("espresso-look-again")
            if isLooking {
                ProgressView().controlSize(.small)
            }
        }
    }

    private func source(spend: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("From Espresso Systems' public list of vault spends, not from felt.")
                .cashuText(.metadata)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            if let url = EspressoIndex.pageURL(txid: spend) {
                Link(destination: url) {
                    Text("Open it in Espresso's explorer")
                        .cashuText(.metadata)
                        .underline()
                        .foregroundStyle(.secondary)
                }
                .accessibilityHint("Opens Espresso's explorer in your browser. It shows them which transaction you looked up.")
                .accessibilityIdentifier("espresso-explorer-link")
            }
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
        // display's full rate for a change nobody can see.
        TimelineView(.animation(minimumInterval: FeltMotion.espressoGlowFrameInterval, paused: reduceMotion)) { context in
            ZStack {
                EspressoMark()
                    .fill(isChecked ? EspressoPalette.tan : Color.secondary)
                    .blur(radius: 26)
                    .opacity(isChecked ? 0.7 : 0.25)
                EspressoMark()
                    .fill(isChecked ? EspressoPalette.brown : Color.secondary)
                    .opacity(0.16)
            }
            .frame(width: 250, height: 250)
            .compositingGroup()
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

/// A label and its value in Espresso's section. Codes (transaction IDs,
/// hashes) are set in the mono face and can be selected.
private struct EspressoFactRow: View {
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
/// chevron that turns. The content fades in as the section grows.
private struct EspressoDisclosureStyle: DisclosureGroupStyle {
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
