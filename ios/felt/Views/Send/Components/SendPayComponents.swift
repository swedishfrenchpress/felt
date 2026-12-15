import SwiftUI

// MARK: - Max

/// Max, as one capsule under the amount. Off, it names what can be spent
/// ("Max ₿184,250"). On, it fills with ink and names what the fee took
/// ("Max less ₿705 fee"), which is why the amount above it is not the whole
/// balance. It is a switch: a second tap turns it off and clears the amount.
///
/// The filled state is the one inverted-ink surface on a canvas (DESIGN.md §5,
/// The Max Capsule Exception): the user picked it from prototyped directions.
struct MaxCapsule: View {
    let isOn: Bool
    /// What follows the word: the balance while off, what the fee took while on.
    let detail: String?
    let action: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Button(action: action) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text("Max")
                    .fontWeight(.semibold)
                    .layoutPriority(1)
                if let detail {
                    Text(detail)
                        .opacity(0.6)
                        .contentTransition(.opacity)
                        // An amount is never cut short: one too long for the
                        // line at a large text size is set smaller instead.
                        .minimumScaleFactor(0.4)
                }
            }
            .font(.subheadline)
            .monospacedDigit()
            .lineLimit(1)
        }
        .buttonStyle(MaxCapsuleStyle(isOn: isOn))
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: detail)
        .accessibilityLabel("Send maximum")
        .accessibilityValue(isOn ? "On. \(detail ?? "")" : (detail.map { "\($0) available" } ?? ""))
        .accessibilityHint(isOn
            ? "Turns Max off and clears the amount."
            : "Fills the amount with everything you can spend. The network fee comes out of it.")
        .accessibilityAddTraits(isOn ? .isSelected : [])
        .accessibilityIdentifier("send-max")
    }
}

private struct MaxCapsuleStyle: ButtonStyle {
    let isOn: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .modifier(InkTrade(ink: isOn ? 1 : 0))
            // The clock is set here, where the capsule is drawn. Set outside
            // the button it was not the clock the capsule kept.
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.inkFlip, value: isOn)
            // A finger-sized target round a small capsule.
            .padding(.vertical, 6)
            .contentShape(Rectangle())
            .scaleEffect(!reduceMotion && configuration.isPressed ? 0.96 : 1)
            .animation(reduceMotion ? nil : FeltMotion.press(isPressed: configuration.isPressed), value: configuration.isPressed)
    }
}

/// The capsule at one point between empty and full of ink. Its fill and its
/// words are both worked out from the one number, so they change in the same
/// frame. Set as two colours they kept separate time: the words had turned
/// dark before the fill had begun to turn light, and could not be read.
private struct InkTrade: ViewModifier, Animatable {
    /// 0 is empty, 1 is full.
    var ink: Double

    var animatableData: Double {
        get { ink }
        set { ink = newValue }
    }

    func body(content: Content) -> some View {
        let ink = min(max(ink, 0), 1)
        content
            .foregroundStyle(Color.primary.mix(with: Color(.systemBackground), by: ink))
            .padding(.horizontal, 14)
            .frame(minHeight: 32)
            .background(Color.primary.opacity(0.11 + 0.89 * ink), in: Capsule())
    }
}

// MARK: - Speeds

/// The three fee speeds, laid out above Send: each says how long it takes and
/// what it costs, and a tap moves the choice. Nothing opens. Each speed shows
/// its fee as an amount, never as a rate; a speed the balance cannot cover is
/// dimmed and cannot be chosen.
///
/// At the largest text sizes three columns no longer hold their words, so the
/// speeds stack as rows.
struct FeeSpeedTiles: View {
    let selected: FeeSpeed
    /// The fee for each speed that could be built.
    let fees: [FeeSpeed: UInt64]
    /// The fees are still being worked out: every speed waits.
    let isLoading: Bool
    let onSelect: (FeeSpeed) -> Void

    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.walletNetwork) private var network

    static let corner: CGFloat = 24

    var body: some View {
        Group {
            if typeSize.isAccessibilitySize {
                VStack(spacing: 4) {
                    ForEach(FeeSpeed.allCases) { speed in
                        tile(speed, stacked: true)
                            .background {
                                if speed == selected {
                                    RoundedRectangle(cornerRadius: Self.corner, style: .continuous)
                                        .fill(Color.primary.opacity(0.11))
                                }
                            }
                    }
                }
            } else {
                HStack(spacing: 0) {
                    ForEach(FeeSpeed.allCases) { speed in
                        tile(speed, stacked: false)
                    }
                }
                // The choice is a quiet fill that slides to the speed chosen.
                // Only its place changes.
                .background {
                    GeometryReader { proxy in
                        let width = proxy.size.width / CGFloat(FeeSpeed.allCases.count)
                        RoundedRectangle(cornerRadius: Self.corner, style: .continuous)
                            .fill(Color.primary.opacity(0.11))
                            .frame(width: width)
                            .offset(x: width * CGFloat(FeeSpeed.allCases.firstIndex(of: selected) ?? 0))
                            .animation(reduceMotion ? nil : FeltMotion.flip, value: selected)
                    }
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Network fee")
        .accessibilityIdentifier("send-review-fee")
    }

    private func tile(_ speed: FeeSpeed, stacked: Bool) -> some View {
        let fee = fees[speed]
        let unavailable = !isLoading && fee == nil
        return Button {
            guard speed != selected else { return }
            HapticFeedback.selection()
            onSelect(speed)
        } label: {
            Group {
                if stacked {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        VStack(alignment: .leading, spacing: 2) {
                            // One word: it is set smaller before it breaks.
                            Text(speed.title).font(.body.weight(.semibold))
                                .lineLimit(1)
                                .minimumScaleFactor(0.6)
                            Text(speed.detail(blockInterval: network.blockInterval)).font(.footnote).foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 8)
                        // An amount keeps to one line: a long fee is set
                        // smaller and shares the row, and never breaks.
                        feeText(fee)
                            .lineLimit(1)
                            .minimumScaleFactor(0.5)
                    }
                    .padding(.horizontal, 16)
                } else {
                    VStack(spacing: 0) {
                        Text(speed.title)
                            .font(.body.weight(.semibold))
                        Text(speed.detail(blockInterval: network.blockInterval))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .padding(.top, 1)
                        feeText(fee)
                            .padding(.top, 7)
                    }
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .padding(.horizontal, 4)
                }
            }
            .padding(.vertical, 14)
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
            .opacity(unavailable ? DisabledControlOpacity.content : 1)
        }
        .buttonStyle(SpeedTileStyle())
        .disabled(unavailable || isLoading)
        // The label goes on the button itself. Standing an element in its
        // place dropped the button trait, so VoiceOver read a speed as text.
        .accessibilityLabel(accessibilityLabel(for: speed, fee: fee))
        .accessibilityAddTraits(speed == selected ? .isSelected : [])
        .accessibilityIdentifier("fee-speed-\(speed.rawValue)")
    }

    /// The fee, or its room while it is worked out, so a fee arriving moves nothing.
    private func feeText(_ fee: UInt64?) -> some View {
        Text(fee.map { AmountFormatter.sats($0, useBitcoinSymbol: settings.useBitcoinSymbol) } ?? " ")
            .font(.subheadline)
            .monospacedDigit()
            .contentTransition(.opacity)
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: fee)
    }

    private func accessibilityLabel(for speed: FeeSpeed, fee: UInt64?) -> String {
        guard let fee else {
            return isLoading
                ? "\(speed.title). \(speed.detail(blockInterval: network.blockInterval))."
                : "\(speed.title). \(speed.detail(blockInterval: network.blockInterval)). Not enough bitcoin for this fee."
        }
        let amount = AmountFormatter.satsParts(fee, useBitcoinSymbol: settings.useBitcoinSymbol).spoken
        return "\(speed.title). \(speed.detail(blockInterval: network.blockInterval)). \(amount)"
    }
}

/// A speed under a finger dims at once and comes back a little slower, as the
/// keypad's keys do. It has no surface of its own to press.
private struct SpeedTileStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.5 : 1)
            .animation(reduceMotion ? nil : FeltMotion.press(isPressed: configuration.isPressed), value: configuration.isPressed)
    }
}

// MARK: - What happened

/// What became of the payment, said where it was put together: under the
/// recipient and the amount, which keep their places. While it goes out, the
/// vault's cells search. Sent, the check grid stands with the words; it stays
/// live, and lights its check when the payment's block is found. A payment
/// that failed, or could not be confirmed, is said here too.
struct SendStatusBlock: View {
    enum Phase: Equatable {
        case sending
        case sent
        case failed(message: String)
        /// It left the wallet, but the server could not be asked whether it arrived.
        case unconfirmed
    }

    let phase: Phase
    /// When the payment went out, and how long one of its fee usually waits.
    var sentAt: Date? = nil
    var expectedWait: TimeInterval? = nil
    /// The newest blocks: a payment is late only once the block it was due in
    /// has come without it.
    var blocks: [ChainBlock] = []
    /// The block it is in, once found.
    var landedHeight: UInt32? = nil

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.walletNetwork) private var network

    static let unconfirmedMessage =
        "Couldn't confirm that this payment was sent. Look for it in History before sending again."
    /// How often the sent face looks at the clock.
    private static let tick: TimeInterval = 15
    /// How full the sent payment's grid shows at first: a fifth of its rows a
    /// tone brighter, enough to read as begun. It climbs from there to full
    /// when the payment is due.
    static let sentFill = 0.2

    private var landed: Bool { phase == .sent && landedHeight != nil }

    var body: some View {
        VStack(spacing: 16) {
            picture
                .frame(width: CheckGrid.size, height: CheckGrid.size)
            words
        }
        .frame(maxWidth: .infinity)
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.reflow, value: phase)
        .onChange(of: phase, initial: true) { old, new in
            guard old != new || new != .sending else { return }
            announce(new)
        }
        .onChange(of: landedHeight) { old, new in
            // The block came while the face is up: said and felt, once.
            guard phase == .sent, old == nil, new != nil else { return }
            HapticFeedback.notification(.success)
            AccessibilityNotification.Announcement("Confirmed").post()
        }
    }

    @ViewBuilder
    private var picture: some View {
        ZStack {
            switch phase {
            case .sending:
                // The phone at work: the vault's cells, searching.
                SecretsGrid(found: false)
                    .accessibilityLabel("Sending")
                    .transition(.opacity)
            case .sent:
                // The check is drawn in ink at once: the payment has gone.
                // Then still while it waits, the level climbing with its
                // time; the check takes its colour when its block is found.
                TimelineView(.periodic(from: .now, by: Self.tick)) { context in
                    CheckGrid(level: level(at: context.date), landed: landed, marked: true)
                }
                .accessibilityElement()
                .accessibilityLabel(landed ? "Confirmed" : "Sent, waiting for a block")
                .transition(.opacity)
            case .failed:
                Image(systemName: "xmark.circle.fill")
                    .font(.statusGlyph)
                    .foregroundStyle(.red)
                    .accessibilityHidden(true)
                    .transition(reduceMotion ? .opacity : .scale(scale: 0.92).combined(with: .opacity))
            case .unconfirmed:
                // It has not failed, so it wears the pending clock.
                Image(systemName: "clock.fill")
                    .font(.statusGlyph)
                    .foregroundStyle(.orange)
                    .accessibilityHidden(true)
                    .transition(reduceMotion ? .opacity : .scale(scale: 0.92).combined(with: .opacity))
            }
        }
    }

    private var words: some View {
        TimelineView(.periodic(from: .now, by: Self.tick)) { context in
            VStack(spacing: 6) {
                // Faded through, not crossed: "Sending" is gone before
                // "Bitcoin sent" comes in.
                ZStack {
                    Text(title)
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(landed ? Color.green : Color.primary)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity)
                        .id(title)
                        .transition(SharedAxis.fadeThrough)
                }
                ZStack {
                    let line = line(at: context.date)
                    Text(line.text.isEmpty ? " " : line.text)
                        .font(.subheadline)
                        .monospacedDigit()
                        .foregroundStyle(line.isLate ? AnyShapeStyle(ErrorSeverity.caution.noteForeground) : AnyShapeStyle(.secondary))
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity)
                        .id(lineKey)
                        .transition(SharedAxis.fadeThrough)
                }
                .padding(.horizontal, 32)
            }
        }
    }

    private var title: String {
        switch phase {
        case .sending: "Sending"
        case .sent: landed ? "Confirmed" : "Bitcoin sent"
        case .failed: "Payment failed"
        case .unconfirmed: "Payment not confirmed"
        }
    }

    /// What the line under the title is about, so it fades through only when
    /// that changes, and not as "in 6 min" counts down.
    private var lineKey: String {
        switch phase {
        case .sending: "sending"
        case .sent: landed ? "landed" : "waiting"
        case .failed: "failed"
        case .unconfirmed: "unconfirmed"
        }
    }

    /// "Waiting for a block, in 6 min", or "16 min late" in the caution
    /// colour, as the block card says it; then its block.
    private func line(at now: Date) -> (text: String, isLate: Bool) {
        switch phase {
        case .sending:
            return ("", false)
        case .failed(let message):
            return (message, false)
        case .unconfirmed:
            return (Self.unconfirmedMessage, false)
        case .sent:
            if let landedHeight { return ("In block \(BlockConfirmation.height(landedHeight))", false) }
            let stage = "Waiting for a block"
            guard let sentAt else { return (stage, false) }
            if let late = BlockConfirmation.minutesLate(
                sentAt: sentAt, expected: expectedWait, now: now, blocks: blocks, blockInterval: network.blockInterval
            ) {
                return ("\(stage), \(BlockConfirmation.lateText(minutes: late))", true)
            }
            let due = BlockConfirmation.dueText(sentAt: sentAt, expected: expectedWait, now: now)
            return (due.isEmpty ? stage : "\(stage), \(due)", false)
        }
    }

    /// How far the payment's wait has run, from the first fifth to full when due.
    private func level(at now: Date) -> Double {
        guard let sentAt else { return Self.sentFill }
        let run = BlockConfirmation.fill(
            sentAt: sentAt, expected: expectedWait, now: now, blockInterval: network.blockInterval
        )
        return Self.sentFill + (1 - Self.sentFill) * run
    }

    private func announce(_ phase: Phase) {
        switch phase {
        case .sending:
            break
        case .sent:
            HapticFeedback.notification(.success)
            AccessibilityNotification.Announcement("Bitcoin sent").post()
        case .failed:
            HapticFeedback.notification(.error)
            AccessibilityNotification.Announcement("Payment failed").post()
        case .unconfirmed:
            HapticFeedback.notification(.warning)
            AccessibilityNotification.Announcement("Payment not confirmed").post()
        }
    }
}

/// The fee and the total on one line by Done, stacked when they do not fit:
/// what the payment cost, said once it has gone.
struct SendFactsLine: View {
    let fee: String
    let total: String

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 28) { facts }
            VStack(spacing: 4) { facts }
        }
        .font(.subheadline)
        .monospacedDigit()
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    private var facts: some View {
        fact("Network fee", fee)
        fact("Total", total)
    }

    private func fact(_ label: String, _ value: String) -> some View {
        HStack(spacing: 6) {
            Text(label)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
            Text(value)
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.5)
        }
    }
}
