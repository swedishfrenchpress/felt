import SwiftUI

/// The status of a payment being sent. Processing / success / failure are ONE
/// layout: the icon slot morphs spinner, the check grid, red X in place, with
/// the preserved payment facts (to / amount / fee) shown once and a pinned
/// CTA. Sent, the face is the check grid over the amount, what happened and
/// when its block is due, with the fee and total by Done; it stays live, and
/// lights its check when the block is found. The caller owns the toolbar header.
struct PaymentStatusView: View {
    /// How full the sent payment's grid shows at first: a fifth of its rows a
    /// tone brighter, enough to read as begun rather than an empty grid. It
    /// climbs from there to full when the payment is due.
    static let sentFill = 0.2
    /// How often the sent face looks at the clock: the level and "in 6 min"
    /// move on by themselves.
    private static let tick: TimeInterval = 15

    enum Phase: Equatable {
        case processing
        case success
        /// `isCaution` renders an amber warning instead of a red X.
        /// `isTerminal` marks a permanent outcome so the CTA becomes "Done"
        /// instead of a futile "Try Again".
        case failure(message: String, isCaution: Bool = false, isTerminal: Bool = false)
    }

    /// A preserved payment fact rendered as one detail row (To / Amount / Network fee).
    /// Label-only, matching the receipt rows in TransactionDetailView — no leading glyph.
    struct DetailRow: Identifiable {
        let label: String
        var isAmount: Bool = false
        let value: String
        /// When true the value slot shows a mini spinner instead of `value`, so a row
        /// whose datum is still resolving keeps its slot reserved (no pop-in / reflow).
        var isPending: Bool = false
        /// Who it went to: said under the title on the sent face, not as a row.
        var isRecipient: Bool = false
        var id: String { label }
    }

    let details: [DetailRow]
    let phase: Phase

    var processingTitle: String = "Processing…"
    var successTitle: String = "Payment Sent!"
    var failureTitle: String = "Payment Failed"

    /// What is happening right now while `.processing`, for a flow with more
    /// than one step to report. Changes are announced.
    var processingMessage: String? = nil

    /// Keep the detail rows up while `.processing`, for a flow whose facts
    /// are what the user is waiting on.
    var showsDetailsWhileProcessing: Bool = false

    /// The payment left the wallet but the server could not be asked whether
    /// it arrived. The failure face then must not claim failure: the glyph
    /// becomes a pending clock, the title says what is unknown, and the CTA
    /// points at History, where the payment shows until it resolves.
    var awaitingNetwork: Bool = false

    /// Opens History: the one action on the awaiting face. A finished
    /// payment offers only Done. When nil, the awaiting face offers Done.
    var onViewHistory: (() -> Void)? = nil

    /// When the payment went out and how long a payment of its fee usually
    /// waits: the sent face's grid climbs with the wait.
    var sentAt: Date? = nil
    var expectedWait: TimeInterval? = nil
    /// The newest blocks: a payment is late only once the block it was due
    /// in has come without it.
    var blocks: [ChainBlock] = []
    /// The block it is in, once found: the grid lights its check.
    var landedHeight: UInt32? = nil

    /// Success → dismiss/complete (Done tap). Failure → back to confirm (Try Again).
    let onDone: () -> Void
    let onRetry: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    /// True when this instance was MOUNTED already at `.success`, with no
    /// processing face before it. Transitions and phase-keyed effects never fire on a
    /// fresh subtree's initial content, so DESIGN.md §6's celebration was
    /// structurally silent on those surfaces; this gate drives the staged
    /// entrance that restores it. Seeded once — a later phase flip (the morph
    /// path) never turns it on, and `@State` keeps the seed across re-inits.
    @State private var mountedCelebrating: Bool
    /// Flipped ~100ms after appear (celebration mounts only): beat 1 (glyph
    /// materialize + bounce + haptic), with the title and details bands riding
    /// delayed animations off the same flip.
    @State private var entered = false

    init(
        details: [DetailRow],
        phase: Phase,
        processingTitle: String = "Processing…",
        successTitle: String = "Payment Sent!",
        failureTitle: String = "Payment Failed",
        processingMessage: String? = nil,
        showsDetailsWhileProcessing: Bool = false,
        awaitingNetwork: Bool = false,
        onViewHistory: (() -> Void)? = nil,
        sentAt: Date? = nil,
        expectedWait: TimeInterval? = nil,
        blocks: [ChainBlock] = [],
        landedHeight: UInt32? = nil,
        onDone: @escaping () -> Void,
        onRetry: @escaping () -> Void
    ) {
        self.details = details
        self.phase = phase
        self.processingTitle = processingTitle
        self.successTitle = successTitle
        self.failureTitle = failureTitle
        self.processingMessage = processingMessage
        self.showsDetailsWhileProcessing = showsDetailsWhileProcessing
        self.awaitingNetwork = awaitingNetwork
        self.onViewHistory = onViewHistory
        self.sentAt = sentAt
        self.expectedWait = expectedWait
        self.blocks = blocks
        self.landedHeight = landedHeight
        self.onDone = onDone
        self.onRetry = onRetry
        // A failure mount stays deliberately still: the staged entrance is
        // the celebration's, and only the celebration's.
        _mountedCelebrating = State(initialValue: phase == .success)
    }

    private var phaseKey: Int {
        switch phase {
        case .processing: return 0
        case .success:    return 1
        case .failure:    return 2
        }
    }

    private static let awaitingNetworkTitle = "Payment not confirmed"

    private var statusTitle: String {
        switch phase {
        case .processing: return processingTitle
        case .success:    return successTitle
        case .failure:    return awaitingNetwork ? Self.awaitingNetworkTitle : failureTitle
        }
    }

    private var statusMessage: String? {
        if case .failure(let message, _, _) = phase, !message.isEmpty { return message }
        return nil
    }

    /// The staged entrance is active for this instance. Reduce Motion keeps
    /// today's single flat fade instead.
    private var staged: Bool { mountedCelebrating && !reduceMotion }
    /// A band is visible when staging is off, or once beat 1 has fired (each
    /// band's own delayed animation supplies its cadence).
    private var bandVisible: Bool { !staged || entered }

    private var successAmount: DetailRow? {
        guard phase == .success else { return nil }
        return details.first { $0.isAmount && !$0.isPending && !$0.value.isEmpty }
    }

    private var receiptDetails: [DetailRow] {
        details.filter { $0.id != successAmount?.id }
    }

    private var landed: Bool { phase == .success && landedHeight != nil }

    /// The sent face's fee and total, by Done.
    private var sentFacts: [DetailRow] {
        details.filter { !$0.isAmount && !$0.isRecipient && !$0.value.isEmpty }
    }

    /// How far the payment's wait has run, from the first fifth to full when due.
    private func level(at now: Date) -> Double {
        guard let sentAt else { return Self.sentFill }
        let run = BlockConfirmation.fill(sentAt: sentAt, expected: expectedWait, now: now)
        return Self.sentFill + (1 - Self.sentFill) * run
    }

    /// "Waiting for a block, in 6 min", or "16 min late" in the caution
    /// colour, as the block card says it.
    private func dueLine(at now: Date) -> (text: String, isLate: Bool) {
        let stage = "Waiting for a block"
        guard let sentAt else { return (stage, false) }
        if let late = BlockConfirmation.minutesLate(sentAt: sentAt, expected: expectedWait, now: now, blocks: blocks) {
            return ("\(stage), \(BlockConfirmation.lateText(minutes: late))", true)
        }
        let due = BlockConfirmation.dueText(sentAt: sentAt, expected: expectedWait, now: now)
        return (due.isEmpty ? stage : "\(stage), \(due)", false)
    }

    var body: some View {
        // Reuse the payment scaffold. Completed payments promote the amount
        // into the hero; the remaining receipt facts stay below it.
        PayFlowScaffold {
            VStack(spacing: 16) {
                iconSlot

                if phase == .success {
                    sentWords
                } else {
                    statusWords
                }
            }
            .frame(minHeight: 220, alignment: .top)
        } details: {
            detailsBand
        } footer: {
            footerBand
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(FeltMotion.reflow, value: phaseKey)
        .onChange(of: phase) { _, newPhase in
            handlePhase(newPhase, announce: true)
        }
        .onChange(of: landedHeight) { old, new in
            // The block came while the face is up: said and felt, once.
            guard phase == .success, old == nil, new != nil else { return }
            HapticFeedback.notification(.success)
            AccessibilityNotification.Announcement("Confirmed").post()
        }
        .onChange(of: processingMessage) { _, message in
            guard phase == .processing, let message else { return }
            AccessibilityNotification.Announcement(message).post()
        }
        .onAppear { handlePhase(phase, announce: false) }
        .task {
            // Beat 1, ~100ms after mount so the grid comes in once the parent
            // swap's fade has mostly cleared — the haptic lands WITH it
            // instead of before it.
            guard staged, !entered else { return }
            try? await Task.sleep(for: .milliseconds(100))
            entered = true
            HapticFeedback.notification(.success)
        }
    }

    // MARK: Sent face

    /// The amount, then what happened and to whom, and while it waits, when
    /// its block is due. Found, the title and the line under it fade through
    /// to "Confirmed" and its block, and the due line goes.
    private var sentWords: some View {
        TimelineView(.periodic(from: .now, by: Self.tick)) { context in
            let due = dueLine(at: context.date)
            VStack(spacing: 0) {
                if let amount = successAmount {
                    AmountLockup(
                        parts: AmountParts.parse(amount.value),
                        role: .amountHero,
                        accessibilityPrefix: amount.label
                    )
                    .padding(.horizontal, 24)
                }
                ZStack {
                    Text(landed ? "Confirmed" : successTitle)
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(landed ? Color.green : Color.primary)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity)
                        .id(landed)
                        .transition(SharedAxis.fadeThrough)
                }
                .padding(.top, 14)
                ZStack {
                    Text(sentLine)
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                        .truncationMode(.middle)
                        .frame(maxWidth: .infinity)
                        .id(landed)
                        .transition(SharedAxis.fadeThrough)
                }
                .padding(.top, 4)
                .padding(.horizontal, 32)
                Text(due.text)
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(due.isLate ? AnyShapeStyle(ErrorSeverity.caution.noteForeground) : AnyShapeStyle(.secondary))
                    .multilineTextAlignment(.center)
                    .padding(.top, 12)
                    .padding(.horizontal, 32)
                    .opacity(landed ? 0 : 1)
                    .accessibilityHidden(landed)
            }
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: landed)
        }
        .padding(.top, 16)
        .opacity(bandVisible ? 1 : 0)
        .offset(y: staged && !entered ? 8 : 0)
        .animation(FeltMotion.reflow.delay(0.12), value: entered)
    }

    private var sentLine: String {
        if let landedHeight { return "In block \(BlockConfirmation.height(landedHeight))" }
        return details.first(where: \.isRecipient).map { "to \($0.value)" } ?? ""
    }

    /// The fee and total on one line by Done, stacked when they do not fit.
    private var factsLine: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 28) { facts }
            VStack(spacing: 4) { facts }
        }
        .font(.subheadline)
        .monospacedDigit()
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }

    private var facts: some View {
        ForEach(sentFacts) { row in
            HStack(spacing: 6) {
                Text(row.label)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
                Text(row.value)
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
            }
        }
    }

    // MARK: Other faces

    private var statusWords: some View {
        // Beat 2: the title band settles in after the check has
        // landed. Inert (opacity 1, offset 0) outside a celebration
        // mount, so the morph path renders byte-identically.
        VStack(spacing: 8) {
            // Keep both titles centered during the swap. A Text
            // content transition interpolates their different widths,
            // sliding the outgoing title sideways as the amount arrives.
            // Faded through, not crossed: "Processing…" is gone before
            // "Payment Sent!" comes in.
            ZStack {
                Text(statusTitle)
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .id(statusTitle)
                    .transition(SharedAxis.fadeThrough)
            }

            if phase == .processing, let processingMessage {
                // Same slot as the message below. Each step replaces
                // the last in place, faded through so two steps never
                // read at once.
                ZStack {
                    Text(processingMessage)
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .lineLimit(3)
                        .frame(maxWidth: .infinity)
                        .id(processingMessage)
                        .transition(SharedAxis.fadeThrough)
                }
                .padding(.horizontal, 32)
                // Top-aligned so the line sits under the title, not
                // floated mid-slot (Android parity).
                .frame(minHeight: 44, alignment: .top)
                .animation(FeltMotion.reflow, value: processingMessage)
            } else {
                // Reserved slot so success ↔ failure never nudges the icon above it.
                Text(statusMessage ?? " ")
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .lineLimit(3)
                    .opacity(statusMessage == nil ? 0 : 1)
                    .padding(.horizontal, 32)
                    .frame(minHeight: 44, alignment: .top)
            }
        }
        .opacity(bandVisible ? 1 : 0)
        .offset(y: staged && !entered ? 8 : 0)
        .animation(FeltMotion.reflow.delay(0.12), value: entered)
    }

    @ViewBuilder
    private var detailsBand: some View {
        // Payment facts are terminal-only unless the caller opts in:
        // processing shows just the spinner and title, matching the
        // claiming screen. At accessibility sizes, sent facts move into the
        // scrolling details band so they never sit over scrolled content inside
        // the translucent bottom safeAreaBar.
        let rows: [DetailRow] = {
            if phase == .success {
                return typeSize.isAccessibilitySize ? sentFacts : []
            }
            if phase == .processing && !showsDetailsWhileProcessing {
                return []
            }
            return receiptDetails
        }()
        if !rows.isEmpty {
            VStack(spacing: 0) {
                ForEach(rows) { row in
                    detailRow(row)
                }
            }
            .frame(maxWidth: PaymentDetailMetrics.maxWidth)
            .padding(.horizontal, 24)
            // Beat 3: the receipt settles in last. Opacity + a 6pt rise —
            // never blur; these rows are money values.
            .opacity(bandVisible ? 1 : 0)
            .offset(y: staged && !entered ? 6 : 0)
            .animation(FeltMotion.reflow.delay(0.2), value: entered)
        }
    }

    private var footerBand: some View {
        VStack(spacing: 20) {
            if phase == .success, !typeSize.isAccessibilitySize, !sentFacts.isEmpty {
                factsLine
                    .padding(.horizontal, 8)
            }
            actionButton
        }
        .padding(.horizontal)
        .padding(.top, 8)
        .padding(.bottom, 16)
        // Rides beat 3 as opacity only — the hit target never moves,
        // and opacity keeps hit-testing, so Done works from frame 1.
        .opacity(bandVisible ? 1 : 0)
        .animation(FeltMotion.reflow.delay(0.2), value: entered)
    }

    // MARK: Morphing icon slot (fixed footprint — never moves or resizes)

    @ViewBuilder
    private var iconSlot: some View {
        ZStack {
            switch phase {
            case .processing:
                SpinnerRing()
                    .transition(reduceMotion ? .opacity : .opacity.combined(with: .scale(scale: 0.9)))
            case .success:
                // The check grid: still while the payment waits, the level
                // climbing with its time; the check lights green when its
                // block is found. It comes in cell by cell on its own, as the
                // vault's grid does (DESIGN.md, Block confirmation card).
                TimelineView(.periodic(from: .now, by: Self.tick)) { context in
                    CheckGrid(level: level(at: context.date), landed: landed)
                }
                .accessibilityElement()
                .accessibilityLabel(landed ? "Confirmed" : "Sent, waiting for a block")
                .transition(.opacity)
            case .failure(_, let isCaution, _):
                // No `.symbolEffect(.bounce)` here — bounce is the payment-received
                // celebration beat (DESIGN.md §6); a failure/caution glyph must not
                // borrow it. It still scales + fades in, just without the delight.
                // An unconfirmed payment hasn't failed, so it wears the pending clock.
                Image(systemName: awaitingNetwork
                    ? "clock.fill"
                    : (isCaution ? "exclamationmark.triangle.fill" : "xmark.circle.fill"))
                    .font(.statusGlyph)
                    .foregroundStyle(awaitingNetwork || isCaution ? .orange : .red)
                    .transition(reduceMotion ? .opacity : .scale(scale: 0.92).combined(with: .opacity))
            }
        }
        .frame(width: phase == .success ? CheckGrid.size : 72, height: phase == .success ? CheckGrid.size : 72)
    }

    @ViewBuilder
    private var actionButton: some View {
        switch phase {
        case .processing:
            // Reserve the CTA footprint so Done/Try Again don't shift layout in.
            Button(action: {}) { Text(verbatim: " ") }
                .capsuleButton()
                .disabled(true)
                .opacity(0)
                .accessibilityHidden(true)
        case .success:
            // Quiet secondary, not the white primary: the payment already
            // happened, Done just closes the screen.
            Button(action: onDone) { Text("Done") }
                .flatSheetSecondaryButton()
                .opaqueInBar()
                .accessibilityIdentifier("payment-status-done")
        case .failure(_, _, let isTerminal):
            if awaitingNetwork {
                // The same quiet secondary as Done: nothing to retry, and
                // History is where the payment shows until it resolves.
                if let onViewHistory {
                    Button(action: onViewHistory) { Text("View in History") }
                        .flatSheetSecondaryButton()
                        .opaqueInBar()
                } else {
                    Button(action: onDone) { Text("Done") }
                        .flatSheetSecondaryButton()
                        .opaqueInBar()
                }
            } else if isTerminal {
                // Same demotion as success — there is nothing left to do here.
                Button(action: onDone) { Text("Done") }
                    .flatSheetSecondaryButton()
                    .opaqueInBar()
            } else {
                Button(action: onRetry) { Text("Try Again") }
                    .capsuleButton()
                    .accessibilityIdentifier("payment-status-retry")
            }
        }
    }

    private func detailRow(_ row: DetailRow) -> some View {
        standardDetailRow(row)
            .paymentDetailRow()
            .accessibilityElement(children: .combine)
    }

    private func standardDetailRow(_ row: DetailRow) -> some View {
        PaymentDetailPair(label: row.label) {
            if row.isPending {
                // Value not resolved yet — hold the slot with a mini spinner (matches
                // the confirm screen's loading-fee treatment) rather than dropping the
                // row, so nothing below it shifts when the value arrives.
                ProgressView().controlSize(.mini)
            } else {
                Text(row.value)
                    .fontWeight(.regular)
                    .truncationMode(.middle)
                    .contentTransition(.opacity)
            }
        }
    }

    private func handlePhase(_ newPhase: Phase, announce: Bool) {
        switch newPhase {
        case .success:
            // On a staged celebration mount the haptic belongs to beat 1 (the
            // `.task` fires it with the check, ~100ms in) — not to onAppear.
            guard !staged else { break }
            HapticFeedback.notification(.success)
            if announce {
                AccessibilityNotification.Announcement(successTitle).post()
            }
        case .failure(_, let isCaution, _):
            HapticFeedback.notification(isCaution ? .warning : .error)
            if announce {
                AccessibilityNotification.Announcement(awaitingNetwork ? Self.awaitingNetworkTitle : failureTitle).post()
            }
        case .processing:
            break
        }
    }
}

/// 64pt loading ring that shares the checkmark's diameter, so the processing →
/// success cross-fade reads as the ring "closing" into the check rather than a
/// small pill spinner jumping to a large glyph.
/// Shared indeterminate ring, sized to the status glyph slot. Internal so the
/// review can put the same spinner in its hero band while the fees load:
/// one wait animation across the whole send flow.
struct SpinnerRing: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var spinning = false

    var body: some View {
        Group {
            if reduceMotion {
                // Reduce Motion: hand off to the system indicator rather than a
                // hand-rolled infinite rotation. It still conveys indeterminate
                // progress without the custom repeatForever spin.
                ProgressView()
                    .controlSize(.large)
                    .tint(.accentColor)
            } else {
                Circle()
                    .trim(from: 0.1, to: 1.0)
                    .stroke(Color.accentColor, style: StrokeStyle(lineWidth: 6, lineCap: .round))
                    .rotationEffect(.degrees(spinning ? 360 : 0))
                    .animation(.linear(duration: 0.9).repeatForever(autoreverses: false), value: spinning)
                    .onAppear { spinning = true }
            }
        }
        .frame(width: 64, height: 64)
        .accessibilityLabel("Processing")
    }
}

enum PayFlowContentLayout {
    case anchoredScrollable
    case centered
}

/// Shared vertical scaffold for Pay flow screens. Its default anchored layout keeps the
/// payment-details block at the **same** vertical position across confirm →
/// processing → success (no jump as the state changes). Layout contract:
///
///     [ topAccessory ]   ← overlaid at the top; does NOT shift the anchor
///     [ fixed top inset — upper-middle anchor ]
///     [ HERO BAND — fixed min-height, content centered ]   ← amount hero | spinner/check + title
///     [ DETAILS BLOCK — its top edge starts at one locked Y everywhere ]
///     [ flexible gap ]
///     [ FOOTER ]         ← Pay / Done, pinned at the bottom
///
/// The hero band is a fixed height, so both the hero **and** the details-block top
/// stay stationary regardless of how many detail rows a given phase shows. Content
/// scrolls if it exceeds the viewport (small devices / large Dynamic Type) rather
/// than clipping. Amount entry can instead center its content in the space above a
/// fixed keypad by selecting `.centered`. The caller still owns the toolbar header.
struct PayFlowScaffold<TopAccessory: View, Hero: View, Details: View, Footer: View>: View {
    /// Fraction of the available height reserved above the hero band (upper-middle anchor).
    private static var topFraction: CGFloat { 0.16 }
    /// Hero-band height, sized to the tallest hero.
    /// A floor, not a clamp: it grows for oversized Dynamic Type instead of clipping.
    private static var heroBandHeight: CGFloat { 220 }
    private static var heroDetailsGap: CGFloat { 8 }
    /// Room after the details' last line. Scrolled to the end, the last line
    /// stops this far above the buttons rather than on them.
    /// While it's still scrolled under the buttons, nothing changes. Android
    /// uses the same 24 (`spacing.section`).
    private static var endRoom: CGFloat { 24 }

    private let topAccessory: TopAccessory
    private let hero: Hero
    private let details: Details
    private let footer: Footer
    private let contentLayout: PayFlowContentLayout

    init(
        contentLayout: PayFlowContentLayout = .anchoredScrollable,
        @ViewBuilder hero: () -> Hero,
        @ViewBuilder details: () -> Details,
        @ViewBuilder footer: () -> Footer,
        @ViewBuilder topAccessory: () -> TopAccessory = { EmptyView() }
    ) {
        self.contentLayout = contentLayout
        self.hero = hero()
        self.details = details()
        self.footer = footer()
        self.topAccessory = topAccessory()
    }

    var body: some View {
        GeometryReader { geo in
            VStack(spacing: 0) {
                if contentLayout == .anchoredScrollable {
                    if #available(iOS 26, *) {
                        // The footer is a bar over the scroll view, so the details
                        // run on behind the buttons under iOS's own soft scroll edge
                        // effect: what's below can be seen to be there, not just
                        // a line fading out above the button.
                        anchoredScroll(height: geo.size.height)
                            .scrollEdgeEffectStyle(.soft, for: .bottom)
                            .safeAreaBar(edge: .bottom, spacing: 0) { footer }
                    } else {
                        anchoredScroll(height: geo.size.height)
                            .modifier(PayFlowBottomScrollFade())
                        footer
                    }
                } else {
                    VStack(spacing: 0) {
                        Spacer(minLength: 0)
                        hero
                            .frame(maxWidth: .infinity)
                            .layoutPriority(1)
                        details
                            .padding(.top, Self.heroDetailsGap)
                        Spacer(minLength: 0)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .geometryGroup()
                    footer
                }
            }
            // The top accessory floats above the anchored content so its presence
            // (confirm) or absence (status) never shifts the details-block Y.
            .overlay(alignment: .top) { topAccessory }
        }
    }

    /// The hero and details in a scroll view, the hero anchored in the upper
    /// part of the page.
    private func anchoredScroll(height: CGFloat) -> some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(spacing: 0) {
                Color.clear
                    .frame(height: height * Self.topFraction)
                hero
                    .frame(maxWidth: .infinity)
                    .frame(minHeight: Self.heroBandHeight)
                details
                    .padding(.top, Self.heroDetailsGap)
                    .padding(.bottom, Self.endRoom)
            }
            .frame(maxWidth: .infinity)
            // Resolve the anchored column's geometry as one rigid unit before it
            // combines with the parent. Without this, when the GeometryReader's
            // size goes 0 → real on first layout, the hero/details interpolate
            // from the (0,0) origin under any live ancestor .animation scope
            // (this screen's value: phase, or PaymentStatusView's value: phaseKey)
            // — sliding the amount hero in from the top-left. Isolating geometry
            // leaves opacity/scale transitions (the spinner→check morph) untouched.
            .geometryGroup()
        }
    }
}

/// Before iOS 26: fades the bottom of the scroll view while content still runs
/// on under the footer, shrinking to nothing as the last line arrives. Isolated
/// in its own modifier so scroll-frame updates don't re-evaluate `PayFlowScaffold`.
struct PayFlowBottomScrollFade: ViewModifier {
    @State private var fadeBelow: CGFloat = 0

    func body(content: Content) -> some View {
        content
            .onScrollGeometryChange(for: CGFloat.self) { geometry in
                Self.fadeBand(
                    contentOffsetY: geometry.contentOffset.y,
                    containerHeight: geometry.containerSize.height,
                    contentHeight: geometry.contentSize.height,
                    bottomInset: geometry.contentInsets.bottom
                )
            } action: { _, below in
                fadeBelow = below
            }
            .scrollEdgeFade(bottom: 0, band: fadeBelow)
    }

    static func fadeBand(
        contentOffsetY: CGFloat,
        containerHeight: CGFloat,
        contentHeight: CGFloat,
        bottomInset: CGFloat
    ) -> CGFloat {
        let visibleBottom = contentOffsetY + containerHeight
        let contentBottom = contentHeight + bottomInset
        return min(ScrollFadeMetrics.band, max(0, contentBottom - visibleBottom))
    }
}

/// Preflight caution, in the status screens' hero anatomy — glyph, message,
/// secondary detail — centered where the amount hero sits. Always the orange
/// warning triangle: a fee that could not be loaded or a balance shortfall
/// spends nothing, so it never wears the terminal failures' red. Android
/// renders the identical `ConfirmCautionFace`.
struct ConfirmCautionFace: View {
    let message: String
    var detail: String?

    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.statusGlyph)
                .foregroundStyle(.orange)

            VStack(spacing: 8) {
                Text(message)
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.center)

                if let detail {
                    Text(detail)
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
            }
            .padding(.horizontal, 32)
        }
        .accessibilityElement(children: .combine)
    }
}

// The materialize transition this overlay's confirmation glyph rides
// (`AnyTransition.materializeBlur`) lives in SurfaceModifiers.swift —
// promoted there so the onboarding stage swaps can share it.
