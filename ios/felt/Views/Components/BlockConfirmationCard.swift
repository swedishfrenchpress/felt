import SwiftUI

/// A payment waiting on the network, set beside the newest blocks: the
/// payment's own block first, a little apart, then the last three mined, each
/// with its height above it and how long ago it came below. Under the blocks,
/// the stage on the left, its one number on the right, and a line under both.
///
/// The waiting block fills as its time passes and is full when the payment
/// is late. When the payment's block comes, it fills to the top and turns into
/// that block. Newer blocks then come in ahead of it. Once its block has left
/// the strip, the strip gives way: to the green block alone for a payment, to
/// the vault's padlocked grid of secrets for a protected vault. The card keeps
/// one height through all of it.
///
/// Used by the vault, every transaction's receipt and the Receive tab. What it
/// says is worked out in `BlockConfirmation`.
struct BlockConfirmationCard: View {
    let story: BlockConfirmation.Story
    let blocks: [ChainBlock]
    /// Tighter: for the Receive tab, where the card shares the QR's square
    /// with the amount.
    var compact = false

    /// How often the card looks at the clock: the times and the fill move on
    /// by themselves while nothing else changes.
    private static let tick: TimeInterval = 15

    var body: some View {
        TimelineView(.periodic(from: .now, by: Self.tick)) { context in
            BlockConfirmationContent(
                model: BlockConfirmation(story: story, blocks: blocks, now: context.date),
                newestHeight: blocks.first?.height,
                compact: compact
            )
        }
    }
}

private struct BlockConfirmationContent: View {
    let model: BlockConfirmation
    let newestHeight: UInt32?
    let compact: Bool
    @ScaledMetric(relativeTo: .footnote) private var labelHeight: CGFloat = 18
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    /// The section gap between the blocks and the words, on felt's 4 pt grid.
    private static let wordsGap: CGFloat = 24

    var body: some View {
        VStack(alignment: .leading, spacing: compact ? 16 : Self.wordsGap) {
            ZStack {
                switch model.scene {
                case .strip:
                    BlockStrip(model: model, labelHeight: labelHeight)
                        .transition(sceneChange)
                case .guarding:
                    VaultGuardGrid(newestHeight: newestHeight)
                        .transition(sceneChange)
                case .settled:
                    BlockFace(kind: .yours, size: 72)
                        .transition(sceneChange)
                case .checked:
                    // The grid that guarded the vault, its padlock now a check.
                    CheckGrid(level: 1, landed: true)
                        .transition(sceneChange)
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: BlockStrip.height(labelHeight: labelHeight))
            .animation(reduceMotion ? CashuMotion.reducedFade : CashuMotion.blockScene, value: sceneKey)
            .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 4) {
                // The stage on the left, its one number on the right. At the
                // largest sizes the number drops under the stage.
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        title
                        Spacer(minLength: 0)
                        key
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        title
                        key
                    }
                }
                Text(model.detail)
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    // Room for two lines whatever the stage, so the card never
                    // changes height when the words do; a longer sentence (a
                    // payment gone late) takes the lines it needs rather than
                    // being cut off.
                    .lineLimit(typeSize.isAccessibilitySize ? 8... : 2...)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .animation(reduceMotion ? CashuMotion.reducedFade : CashuMotion.crossFade, value: model.title)
        }
        // Straight on the page, with no surface of its own: the gaps group it.
        .padding(.horizontal, compact ? 0 : 4)
        .padding(.vertical, compact ? 4 : 8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(model.spoken)
        .accessibilityIdentifier("block-confirmation")
        .onChange(of: model.title) { _, new in
            AccessibilityNotification.Announcement(new).post()
        }
    }

    private var title: some View {
        Text(model.title)
            .cashuText(.title3)
            .fontWeight(.semibold)
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .contentTransition(.opacity)
    }

    private var key: some View {
        Text(model.key)
            .cashuText(.body)
            .fontWeight(.medium)
            .monospacedDigit()
            .foregroundStyle(model.keyIsCaution ? AnyShapeStyle(ErrorSeverity.caution.noteForeground) : AnyShapeStyle(.secondary))
            .lineLimit(1)
            .contentTransition(.opacity)
    }

    /// Which scene is up, for the hand-over between them.
    private var sceneKey: Int {
        switch model.scene {
        case .strip: 0
        case .guarding: 1
        case .settled: 2
        case .checked: 3
        }
    }

    /// One scene gives way to the next in place: a cross-fade with a slight
    /// settle, after the leaving block has slid out.
    private var sceneChange: AnyTransition {
        reduceMotion ? .opacity : .asymmetric(
            insertion: .opacity.combined(with: .scale(scale: 0.96)).animation(CashuMotion.blockScene.delay(0.45)),
            removal: .opacity.combined(with: .scale(scale: 0.97))
        )
    }
}

/// The four blocks, laid out by hand so each can slide to its new place.
private struct BlockStrip: View {
    let model: BlockConfirmation
    let labelHeight: CGFloat
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    static func height(labelHeight: CGFloat) -> CGFloat {
        labelHeight * 2 + labelGap * 2 + maxBlock
    }

    private static let maxBlock: CGFloat = 64
    private static let gap: CGFloat = 12
    /// The extra room that sets a waiting payment apart from the chain.
    private static let apart: CGFloat = 10
    private static let labelGap: CGFloat = 8

    var body: some View {
        GeometryReader { geometry in
            let size = min(Self.maxBlock, floor((geometry.size.width - 3 * Self.gap - Self.apart) / 4))
            ZStack(alignment: .topLeading) {
                ForEach(Array(model.items.enumerated()), id: \.element.id) { index, item in
                    let x = xPosition(index, size: size, width: geometry.size.width)
                    BlockColumn(item: item, size: size, labelHeight: labelHeight, labelGap: Self.labelGap)
                        .frame(width: size + Self.gap)
                        .offset(x: x - Self.gap / 2)
                        .zIndex(model.leads && index == 0 ? 10 : Double(6 - index))
                        // Each block a moment after the one before it.
                        .animation(
                            reduceMotion ? nil : CashuMotion.blockSlide.delay(Double(index) * CashuMotion.blockCascade),
                            value: x
                        )
                        .transition(transition(index: index, size: size))
                }
            }
            .frame(width: geometry.size.width, alignment: .topLeading)
            .animation(reduceMotion ? CashuMotion.reducedFade : CashuMotion.blockSlide, value: model.items.map(\.id))
        }
        .frame(height: Self.height(labelHeight: labelHeight))
    }

    private func xPosition(_ index: Int, size: CGFloat, width: CGFloat) -> CGFloat {
        let leads = model.leads
        let total = 4 * size + 3 * Self.gap + (leads ? Self.apart : 0)
        return (width - total) / 2 + CGFloat(index) * (size + Self.gap) + (leads && index > 0 ? Self.apart : 0)
    }

    /// A new block comes in from the leading edge; one that leaves the
    /// waiting payment out comes from behind it. The oldest fades out.
    private func transition(index: Int, size: CGFloat) -> AnyTransition {
        guard !reduceMotion else { return .opacity }
        let from: CGFloat = model.leads && index == 1 ? -(size + Self.gap + Self.apart) : -46
        return .asymmetric(
            insertion: .offset(x: from).combined(with: .opacity).combined(with: .scale(scale: 0.9)),
            removal: .offset(x: 28).combined(with: .opacity).combined(with: .scale(scale: 0.9))
        )
    }
}

private struct BlockColumn: View {
    let item: BlockConfirmation.Item
    let size: CGFloat
    let labelHeight: CGFloat
    let labelGap: CGFloat

    var body: some View {
        VStack(spacing: labelGap) {
            label(item.top)
                .foregroundStyle(topStyle)
                .fontWeight(item.kind == .mined ? .regular : .semibold)
            BlockFace(kind: item.kind, size: size, mark: item.mark)
                .frame(height: 64, alignment: .center)
            label(item.bottom)
        }
    }

    private var topStyle: AnyShapeStyle {
        switch item.kind {
        case .mined: AnyShapeStyle(.secondary)
        case .yours: AnyShapeStyle(.green)
        default: AnyShapeStyle(.primary)
        }
    }

    private func label(_ text: String) -> some View {
        Text(text)
            // Before the role, which sets its own factor of 1: the closer
            // modifier wins, and a height must shrink before it is cut.
            .lineLimit(1)
            .minimumScaleFactor(0.5)
            .cashuText(.metadata)
            .monospacedDigit()
            // A block's words are drawn on a column as wide as the block:
            // past the largest standard size a height would be cut to
            // "978…", so they stop growing there.
            .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            // Kept apart from the next column's words.
            .padding(.horizontal, 3)
            .frame(height: labelHeight)
            .contentTransition(.opacity)
    }
}

/// One block. A payment's block changes in place: when it lands it fills to
/// the top, turns, and settles from a little larger.
struct BlockFace: View {
    let kind: BlockConfirmation.Item.Kind
    let size: CGFloat
    /// The amount written on a waiting block of your own.
    var mark: String?

    @State private var shown: BlockConfirmation.Item.Kind
    @State private var topUp = false
    @State private var scale: CGFloat = 1
    @State private var found = false
    /// While a full glass block turns into a mined one: a still copy of the
    /// full glass underneath, so the cross-fade never shows the page through
    /// both half-faded faces.
    @State private var turning = false
    /// The later steps of a change still to play, if any.
    @State private var pending: Task<Void, Never>?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme

    init(kind: BlockConfirmation.Item.Kind, size: CGFloat, mark: String? = nil) {
        self.kind = kind
        self.size = size
        self.mark = mark
        _shown = State(initialValue: kind)
    }

    var body: some View {
        let corner = size * 0.22
        let inset = size * 0.125
        ZStack {
            if turning { fullGlass(corner: corner, inset: inset) }
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(outer)
                .overlay {
                    // The lit top edge, and on glass, its rim.
                    RoundedRectangle(cornerRadius: corner, style: .continuous)
                        .strokeBorder(rim, lineWidth: 1)
                }
            RoundedRectangle(cornerRadius: corner * 0.6, style: .continuous)
                .fill(face)
                // The amount sits high, behind the liquid, so the surface rises over it.
                .overlay(alignment: .top) { amountMark.padding(.top, size * 0.08) }
                .overlay(alignment: .bottom) { liquid(side: size - 2 * inset) }
                .overlay { glyph }
                .clipShape(RoundedRectangle(cornerRadius: corner * 0.6, style: .continuous))
                .padding(inset)
        }
        .frame(width: size, height: size)
        // A soft lift, no more: these are drawings, not objects.
        .shadow(color: .black.opacity(isSolid ? (colorScheme == .dark ? 0.3 : 0.07) : 0), radius: 6, y: 3)
        .scaleEffect(scale)
        .onChange(of: kind) { old, new in change(from: old, to: new) }
    }

    private func change(from old: BlockConfirmation.Item.Kind, to new: BlockConfirmation.Item.Kind) {
        // A change that comes while the last one is still playing takes over
        // from it, so the earlier one's later steps never land on top of it
        // and leave the block showing what it no longer is.
        if let pending {
            pending.cancel()
            self.pending = nil
            topUp = false
            turning = false
            found = false
            scale = 1
        }
        switch (old, new) {
        case (.waiting, .waiting):
            withAnimation(reduceMotion ? nil : CashuMotion.blockFill(seconds: 15)) { shown = new }
        case (.waiting, .yours), (.waiting, .vault):
            guard !reduceMotion else {
                withAnimation(CashuMotion.reducedFade) { shown = new }
                return
            }
            withAnimation(CashuMotion.blockTopUp) { topUp = true }
            pending = Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(300))
                guard !Task.isCancelled else { return }
                withAnimation(CashuMotion.crossFade) { shown = new; topUp = false }
                scale = 1.1
                try? await Task.sleep(for: .milliseconds(16))
                guard !Task.isCancelled else { return }
                withAnimation(CashuMotion.blockSettle) { scale = 1 }
            }
        case (.waiting, .mined):
            // Home's next block, found: it tops up, then turns into a mined
            // block over a still copy of itself, with no settle (it is not a
            // payment of yours).
            guard !reduceMotion else {
                withAnimation(CashuMotion.reducedFade) { shown = new }
                return
            }
            withAnimation(CashuMotion.blockTopUp) { topUp = true }
            pending = Task { @MainActor in
                // Halfway through the top-up its strong curve is nearly full,
                // so the still copy matches, and the block never rests on the
                // liquid's tone.
                try? await Task.sleep(for: .milliseconds(150))
                guard !Task.isCancelled else { return }
                turning = true
                withAnimation(CashuMotion.blockTurn) { shown = new; topUp = false }
                try? await Task.sleep(for: .milliseconds(300))
                guard !Task.isCancelled else { return }
                turning = false
            }
        case (.searching, .waiting):
            // Found: the nine stay lit a moment, then the spend waits like any payment.
            found = true
            pending = Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(1200))
                guard !Task.isCancelled else { return }
                withAnimation(reduceMotion ? CashuMotion.reducedFade : CashuMotion.crossFade) { shown = new; found = false }
            }
        default:
            withAnimation(reduceMotion ? CashuMotion.reducedFade : CashuMotion.crossFade) { shown = new }
        }
    }

    private var isSolid: Bool {
        switch shown {
        case .mined, .yours, .vault: true
        case .waiting, .searching: false
        }
    }

    private var dark: Bool { colorScheme == .dark }

    private var outer: AnyShapeStyle {
        switch shown {
        case .mined:
            AnyShapeStyle(LinearGradient(
                colors: dark ? [Color(.systemGray3), Color(.systemGray4), Color(.systemGray5)]
                    : [Color(.systemGray6), Color(.systemGray5), Color(.systemGray4)],
                startPoint: .topLeading, endPoint: .bottomTrailing))
        case .yours:
            AnyShapeStyle(LinearGradient(
                colors: [Color.green.mix(with: .white, by: 0.3), Color.green, Color.green.mix(with: .black, by: 0.12)],
                startPoint: .topLeading, endPoint: .bottomTrailing))
        case .vault:
            AnyShapeStyle(LinearGradient(
                colors: dark ? [Color.white, Color(.systemGray3).mix(with: .white, by: 0.6), Color(.systemGray2).mix(with: .white, by: 0.3)]
                    : [Color.black.mix(with: .white, by: 0.28), Color.black.mix(with: .white, by: 0.18), Color.black.mix(with: .white, by: 0.08)],
                startPoint: .topLeading, endPoint: .bottomTrailing))
        case .waiting, .searching:
            AnyShapeStyle(Color(.secondarySystemFill))
        }
    }

    private var face: AnyShapeStyle {
        switch shown {
        case .mined:
            AnyShapeStyle(LinearGradient(
                colors: dark ? [Color(.systemGray5), Color(.systemGray6)] : [Color(.systemGray6), Color(.systemGray5)],
                startPoint: .top, endPoint: .bottom))
        case .yours:
            AnyShapeStyle(LinearGradient(
                colors: [Color.green.mix(with: .black, by: 0.04), Color.green.mix(with: .black, by: 0.14)],
                startPoint: .top, endPoint: .bottom))
        case .vault:
            AnyShapeStyle(LinearGradient(
                colors: dark ? [Color(.systemGray5).mix(with: .white, by: 0.85), Color(.systemGray4).mix(with: .white, by: 0.7)]
                    : [Color.black.mix(with: .white, by: 0.18), Color.black.mix(with: .white, by: 0.1)],
                startPoint: .top, endPoint: .bottom))
        case .waiting, .searching:
            AnyShapeStyle(Color(.secondarySystemFill))
        }
    }

    private var rim: AnyShapeStyle {
        isSolid
            ? AnyShapeStyle(LinearGradient(colors: [.white.opacity(dark ? 0.22 : 0.55), .clear], startPoint: .top, endPoint: .center))
            : AnyShapeStyle(Color.primary.opacity(0.08))
    }

    @ViewBuilder
    private var amountMark: some View {
        if let mark, case .waiting = shown {
            Text(mark)
                .font(.caption2.weight(.semibold))
                .monospacedDigit()
                .foregroundStyle(.primary.opacity(0.8))
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                // Written inside the block, which does not grow.
                .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                .padding(.horizontal, 3)
                .transition(.opacity)
        }
    }

    /// A waiting block filled to the top, drawn still: what sits under a
    /// found block while it turns.
    private func fullGlass(corner: CGFloat, inset: CGFloat) -> some View {
        ZStack {
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(Color(.secondarySystemFill))
                .overlay {
                    RoundedRectangle(cornerRadius: corner, style: .continuous)
                        .strokeBorder(Color.primary.opacity(0.08), lineWidth: 1)
                }
            RoundedRectangle(cornerRadius: corner * 0.6, style: .continuous)
                .fill(Color(.secondarySystemFill))
                .overlay {
                    Rectangle().fill(LinearGradient(
                        colors: [Color.primary.opacity(0.34), Color.primary.opacity(0.22)],
                        startPoint: .top, endPoint: .bottom
                    ))
                }
                .clipShape(RoundedRectangle(cornerRadius: corner * 0.6, style: .continuous))
                .padding(inset)
        }
    }

    /// Liquid rising in a waiting block as its time passes.
    @ViewBuilder
    private func liquid(side: CGFloat) -> some View {
        if case .waiting(let fill) = shown {
            let level = topUp ? 1 : fill
            Rectangle()
                .fill(LinearGradient(colors: [Color.primary.opacity(0.34), Color.primary.opacity(0.22)], startPoint: .top, endPoint: .bottom))
                .overlay(alignment: .top) {
                    Rectangle().fill(.white.opacity(dark ? 0.5 : 0.7)).frame(height: 1.5)
                }
                .frame(height: side * level)
                .opacity(level > 0.01 ? 1 : 0)
        }
    }

    @ViewBuilder
    private var glyph: some View {
        switch shown {
        case .yours:
            Image(systemName: "checkmark")
                .resizable()
                .scaledToFit()
                .fontWeight(.bold)
                .foregroundStyle(.white)
                .frame(width: size * 0.3)
        case .vault:
            Image(systemName: "lock.fill")
                .resizable()
                .scaledToFit()
                .foregroundStyle(Color(.systemBackground))
                .frame(width: size * 0.26)
        case .searching:
            SecretsGrid(found: false)
                .padding(size * 0.06)
        case .waiting where found:
            SecretsGrid(found: true)
                .padding(size * 0.06)
        default:
            EmptyView()
        }
    }
}

/// The vault's 79 secrets once its own block has left the strip: a nine by
/// nine grid of square cells, the last row of seven centred, with a padlock
/// drawn one tone brighter by the cells it covers. Still between blocks. When
/// a block arrives the cells blink as they did while searching, then the
/// padlock lights once and fades back: the vault holding again.
private struct VaultGuardGrid: View {
    let newestHeight: UInt32?
    @State private var appeared: Date?
    @State private var pulsed: Date?
    @State private var animating = false
    /// Which run of the clock is the latest, so an earlier one ending never
    /// cuts a later pulse short.
    @State private var run = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    static let count = 79
    /// The padlock: the shackle on rows 1 to 3, the body on 4 to 7, the keyhole in its middle.
    static let lockRows = [
        ".........",
        "...###...",
        "..#...#..",
        "..#...#..",
        ".#######.",
        ".###.###.",
        ".###.###.",
        ".#######.",
        ".........",
    ]
    static let rest = 0.26
    static let lockRest = 0.5

    static let blinkLength: TimeInterval = 0.72
    static let lockInLength: TimeInterval = 1.1
    static let rowStagger: TimeInterval = 0.04
    /// The cells fade in over this long when the grid first takes the strip's place.
    static let enterLength: TimeInterval = 0.7

    static func position(_ index: Int) -> (row: Int, column: Int) {
        let row = index / 9
        // The 79th cell ends a short last row of seven, centred under columns 1 to 7.
        return (row, row < 8 ? index % 9 : index - 72 + 1)
    }

    static func isLock(_ index: Int) -> Bool {
        let (row, column) = position(index)
        return Array(lockRows[row])[column] == "#"
    }

    var body: some View {
        TimelineView(.animation(paused: !animating)) { context in
            Canvas { canvas, area in
                let pitch = min(area.width, area.height) / 9
                let cell = pitch * 0.58
                let origin = CGPoint(x: (area.width - pitch * 9) / 2, y: (area.height - pitch * 9) / 2)
                let now = context.date
                let blink = pulsed.map { now.timeIntervalSince($0) } ?? .infinity
                var lit = Set<Int>()
                if blink < Self.blinkLength {
                    var rng = SeededRandom(seed: UInt64(now.timeIntervalSinceReferenceDate * 11))
                    while lit.count < 10 { lit.insert(Int(rng.next() % UInt64(Self.count))) }
                }
                // The padlock lights once after the blink, or after the grid comes in.
                let lockInStart = pulsed.map { $0.addingTimeInterval(Self.blinkLength) }
                    ?? appeared.map { $0.addingTimeInterval(Self.enterLength + 0.12) }
                for index in 0..<Self.count {
                    let (row, column) = Self.position(index)
                    let isLock = Self.isLock(index)
                    var alpha = isLock ? Self.lockRest : Self.rest
                    if let appeared {
                        let seen = now.timeIntervalSince(appeared) - Double((index * 37) % 23) / 23 * 0.5
                        alpha *= min(1, max(0, seen / 0.26))
                    }
                    if lit.contains(index) { alpha = 1 }
                    if isLock, let lockInStart {
                        let u = (now.timeIntervalSince(lockInStart) - Double(row) * Self.rowStagger) / Self.lockInLength
                        if u > 0 && u < 1 {
                            let rise = u < 0.22 ? u / 0.22 : 1 - (u - 0.22) / 0.78
                            alpha += (1 - alpha) * rise
                        }
                    }
                    let rect = CGRect(
                        x: origin.x + (CGFloat(column) + 0.5) * pitch - cell / 2,
                        y: origin.y + (CGFloat(row) + 0.5) * pitch - cell / 2,
                        width: cell, height: cell
                    )
                    canvas.fill(Path(roundedRect: rect, cornerRadius: cell * 0.28), with: .color(.primary.opacity(alpha)))
                }
            }
        }
        .frame(width: 108, height: 108)
        .onAppear {
            guard !reduceMotion else { return }
            appeared = Date()
            run(for: Self.enterLength + 0.12 + Self.lockInLength + 0.4) { appeared = nil }
        }
        .onChange(of: newestHeight) { old, new in
            guard !reduceMotion, old != nil, new != old else { return }
            pulsed = Date()
            appeared = nil
            run(for: Self.blinkLength + Self.lockInLength + 0.4) { pulsed = nil }
        }
    }

    /// Runs the clock for one pulse, then stops it: nothing moves between blocks.
    private func run(for seconds: TimeInterval, then done: @escaping () -> Void) {
        run += 1
        let this = run
        animating = true
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(seconds))
            guard run == this else { return }
            done()
            if pulsed == nil && appeared == nil { animating = false }
        }
    }
}

/// The vault's 79 secrets with its padlock drawn in them, still: the empty
/// vault's mark. Open, the shackle's right leg is lifted clear of the body;
/// once bitcoin is in and protected, the guarding grid shows it closed.
struct PadlockGrid: View {
    var open = true
    /// The grid's tone, and the padlock's, one step brighter.
    var rest = 0.2
    var lock = 0.55

    static let openRows = [
        "...###...",
        "..#...#..",
        "..#...#..",
        "..#......",
        ".#######.",
        ".###.###.",
        ".###.###.",
        ".#######.",
        ".........",
    ]

    var body: some View {
        Canvas { canvas, area in
            let pitch = min(area.width, area.height) / 9
            let cell = pitch * 0.62
            let origin = CGPoint(x: (area.width - pitch * 9) / 2, y: (area.height - pitch * 9) / 2)
            let rows = open ? Self.openRows : VaultGuardGrid.lockRows
            for index in 0..<VaultGuardGrid.count {
                let (row, column) = VaultGuardGrid.position(index)
                let isLock = Array(rows[row])[column] == "#"
                let rect = CGRect(
                    x: origin.x + (CGFloat(column) + 0.5) * pitch - cell / 2,
                    y: origin.y + (CGFloat(row) + 0.5) * pitch - cell / 2,
                    width: cell, height: cell
                )
                canvas.fill(Path(roundedRect: rect, cornerRadius: cell * 0.28), with: .color(.primary.opacity(isLock ? lock : rest)))
            }
        }
        .accessibilityHidden(true)
    }
}

/// Where a cell of the vault's 79 sits: nine rows of nine, the last row of
/// seven centred.
enum VaultGuardGridPosition {
    static func of(_ index: Int) -> (row: Int, column: Int) { VaultGuardGrid.position(index) }
}

/// The vault's 79 secrets as a payment's mark: the sent screen's, and the
/// vault's once its bitcoin is back in the wallet. Still while it waits: the
/// level rises as rows a tone brighter, the way the guarding grid draws its
/// padlock, and nothing flickers (flicker is the search, the phone at work).
/// It comes in as the guarding grid does, cell by cell. When the block is
/// found it tops up, and 150 ms in a check lights in its own cells in the
/// order it is drawn, 40 ms apart, each turning green and growing as the
/// search's found nine do. Mounted already landed, it lights the check once
/// it is in. Reduce Motion: no entrance, no climb, and the check fades in.
struct CheckGrid: View {
    /// How far its time has run, 0 to 1: the rows under it are a tone brighter.
    var level: Double
    /// Its block is found.
    var landed: Bool

    @State private var appeared: Date?
    @State private var landedAt: Date?
    /// The level the moment it landed, for the top-up to start from.
    @State private var landedFrom = 0.0
    @State private var animating = false
    /// Which run of the clock is the latest, so an earlier one ending never stops it.
    @State private var run = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    static let size: CGFloat = 108
    static let rest = VaultGuardGrid.rest
    static let lit = VaultGuardGrid.lockRest
    static let checkRows = [
        ".........",
        ".........",
        ".......#.",
        "......##.",
        ".....##..",
        ".##.##...",
        "..###....",
        "...#.....",
        ".........",
    ]
    /// The check's cells in the order a check is drawn: down the short leg,
    /// then up the long one.
    static let strokeOrder: [Int: Int] = {
        let cells = (0..<VaultGuardGrid.count).filter { index in
            let (row, column) = VaultGuardGrid.position(index)
            return Array(checkRows[row])[column] == "#"
        }
        let sorted = cells.sorted { a, b in
            let (rowA, columnA) = VaultGuardGrid.position(a)
            let (rowB, columnB) = VaultGuardGrid.position(b)
            if columnA != columnB { return columnA < columnB }
            return columnA <= 3 ? rowA < rowB : rowA > rowB
        }
        return Dictionary(uniqueKeysWithValues: sorted.enumerated().map { ($1, $0) })
    }()

    static let enterLength: TimeInterval = VaultGuardGrid.enterLength
    static let topUpLength: TimeInterval = 0.3
    /// The check starts halfway through the top-up, as a found block turns (`blockTurn`).
    static let turnDelay: TimeInterval = 0.15
    static let strokeStagger: TimeInterval = VaultGuardGrid.rowStagger
    static let cellTurn: TimeInterval = 0.24
    static var landLength: TimeInterval {
        turnDelay + Double(strokeOrder.count - 1) * strokeStagger + cellTurn
    }

    var body: some View {
        TimelineView(.animation(paused: !animating)) { context in
            Canvas { canvas, area in
                let pitch = min(area.width, area.height) / 9
                let cell = pitch * 0.58
                let origin = CGPoint(x: (area.width - pitch * 9) / 2, y: (area.height - pitch * 9) / 2)
                let now = context.date
                let shownLevel = levelShown(at: now) * 9
                let sinceLanding = landedAt.map { now.timeIntervalSince($0) }
                func square(_ index: Int, side: CGFloat) -> Path {
                    let (row, column) = VaultGuardGrid.position(index)
                    let rect = CGRect(
                        x: origin.x + (CGFloat(column) + 0.5) * pitch - side / 2,
                        y: origin.y + (CGFloat(row) + 0.5) * pitch - side / 2,
                        width: side, height: side
                    )
                    return Path(roundedRect: rect, cornerRadius: side * 0.28)
                }
                for index in 0..<VaultGuardGrid.count {
                    let row = VaultGuardGrid.position(index).row
                    let under = min(1, max(0, shownLevel - Double(8 - row)))
                    var alpha = Self.rest + (Self.lit - Self.rest) * under
                    var seen = 1.0
                    if let appeared {
                        let since = now.timeIntervalSince(appeared) - Double((index * 37) % 23) / 23 * 0.5
                        seen = min(1, max(0, since / 0.26))
                    }
                    guard landed else {
                        canvas.fill(square(index, side: cell), with: .color(.primary.opacity(alpha * seen)))
                        continue
                    }
                    let order = Self.strokeOrder[index]
                    let turn = turnProgress(sinceLanding, order: order)
                    if order != nil {
                        // The ink goes as the green comes in over it, a little larger.
                        let grown = cell * (1 + 0.3 * (reduceMotion ? 1 : turn))
                        canvas.fill(square(index, side: cell), with: .color(.primary.opacity(alpha * (1 - turn) * seen)))
                        canvas.fill(square(index, side: grown), with: .color(.green.opacity(turn * seen)))
                    } else {
                        alpha += (Self.rest - alpha) * turn
                        canvas.fill(square(index, side: cell), with: .color(.primary.opacity(alpha * seen)))
                    }
                }
            }
        }
        .frame(width: Self.size, height: Self.size)
        .onAppear {
            if landed {
                landedFrom = 1
                // Mounted landed: the check lights once the cells are in.
                landedAt = reduceMotion ? .distantPast : Date().addingTimeInterval(Self.enterLength)
            }
            guard !reduceMotion else { return }
            appeared = Date()
            run(for: Self.enterLength + (landed ? Self.landLength : 0) + 0.1)
        }
        .onChange(of: landed) { _, isLanded in
            guard isLanded else { landedAt = nil; return }
            landedFrom = min(1, max(0, level))
            landedAt = Date()
            run(for: reduceMotion ? 0.25 : Self.landLength + 0.1)
        }
        .accessibilityHidden(true)
    }

    private func levelShown(at now: Date) -> Double {
        let waiting = min(1, max(0, level))
        guard landed, let landedAt else { return waiting }
        if reduceMotion { return 1 }
        let u = min(1, max(0, now.timeIntervalSince(landedAt) / Self.topUpLength))
        return landedFrom + (1 - landedFrom) * Self.strongEaseOut(u)
    }

    /// 0 to 1 for one cell's turn: by stroke order for the check, all at once
    /// for the rest. Reduce Motion: one 200 ms fade for every cell.
    private func turnProgress(_ since: TimeInterval?, order: Int?) -> Double {
        guard let since else { return 0 }
        if reduceMotion { return min(1, max(0, since / 0.2)) }
        let start = Self.turnDelay + Double(order ?? 0) * Self.strokeStagger
        return Self.strongEaseOut(min(1, max(0, (since - start) / Self.cellTurn)))
    }

    /// The app's strong ease-out, `timingCurve(0.23, 1, 0.32, 1)`, near enough
    /// for a canvas: a quartic out.
    static func strongEaseOut(_ u: Double) -> Double { 1 - pow(1 - u, 4) }

    /// Runs the clock for the entrance or the landing, then stops it: nothing
    /// moves while it waits.
    private func run(for seconds: TimeInterval) {
        run += 1
        let this = run
        animating = true
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(seconds))
            if run == this { animating = false }
        }
    }
}

/// The vault's 79 secrets while the phone searches: the same rounded squares
/// as the guarding grid, the short last row centred. A few flicker; once the
/// spend is found the nine it shows stay lit, green.
private struct SecretsGrid: View {
    let found: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    static let count = 79
    static let shown: Set<Int> = [3, 14, 22, 31, 40, 47, 58, 66, 75]

    var body: some View {
        TimelineView(.periodic(from: .now, by: found ? 3600 : (reduceMotion ? 0.45 : 0.09))) { context in
            Canvas { canvas, area in
                let step = min(area.width, area.height) / 9
                let dot = step * 0.58
                var lit = Set<Int>()
                if !found {
                    var rng = SeededRandom(seed: UInt64(context.date.timeIntervalSinceReferenceDate * 11))
                    while lit.count < 10 { lit.insert(Int(rng.next() % UInt64(Self.count))) }
                }
                for index in 0..<Self.count {
                    let (row, column) = VaultGuardGrid.position(index)
                    let rect = CGRect(
                        x: (CGFloat(column) + 0.5) * step - dot / 2,
                        y: (CGFloat(row) + 0.5) * step - dot / 2,
                        width: dot, height: dot
                    )
                    let color: Color = found
                        ? (Self.shown.contains(index) ? .green : .secondary.opacity(0.5))
                        : (lit.contains(index) ? .primary : .secondary.opacity(0.6))
                    let grown = found && Self.shown.contains(index) ? rect.insetBy(dx: -dot * 0.15, dy: -dot * 0.15) : rect
                    canvas.fill(Path(roundedRect: grown, cornerRadius: grown.width * 0.28), with: .color(color))
                }
            }
        }
    }
}

/// A small, fast, repeatable random source for the flicker.
private struct SeededRandom {
    private var state: UInt64
    init(seed: UInt64) { state = seed &+ 0x9E37_79B9_7F4A_7C15 }
    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}
