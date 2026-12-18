import SwiftUI

/// A payment waiting on the network, set beside the newest blocks: the
/// payment's own block first, a little apart, then the last three mined, each
/// with its height above it and how long ago it came below; the payment's own
/// block has when it is due below. Under the blocks, centred, the stage and a
/// line saying where it stands.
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
    /// When false, renders the block strip alone without the status heading
    /// and detail line underneath (used by ThemeSettingsView's specimens).
    var showsStatus = true

    /// How often the card looks at the clock: the times and the fill move on
    /// by themselves while nothing else changes.
    private static let tick: TimeInterval = 15

    @Environment(\.walletNetwork) private var network

    var body: some View {
        TimelineView(.periodic(from: .now, by: Self.tick)) { context in
            BlockConfirmationContent(
                model: BlockConfirmation(
                    story: story, blocks: blocks, now: context.date, blockInterval: network.blockInterval
                ),
                newestHeight: blocks.first?.height,
                compact: compact,
                showsStatus: showsStatus
            )
        }
    }
}

private struct BlockConfirmationContent: View {
    let model: BlockConfirmation
    let newestHeight: UInt32?
    let compact: Bool
    let showsStatus: Bool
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
                    VaultReceiptGrid(open: false, settled: true, animateEntrance: false)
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
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.blockScene, value: sceneKey)
            .frame(maxWidth: .infinity)
            .frame(height: visualHeight)
            .accessibilityHidden(true)

            if showsStatus {
                // The stage and one line under it, centred under the blocks as
                // the sheet's title and amount are above them.
                VStack(spacing: 4) {
                    title
                    Text(model.detail)
                        .font(.subheadline)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .contentTransition(.opacity)
                }
                .frame(maxWidth: .infinity)
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: model.title)
            }
        }
        // Straight on the page, with no surface of its own: the gaps group it.
        .padding(.horizontal, compact ? 0 : 4)
        .padding(.vertical, showsStatus ? (compact ? 4 : 8) : 0)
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
            .feltText(.title3)
            .fontWeight(.semibold)
            .multilineTextAlignment(.center)
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .contentTransition(.opacity)
    }

    /// Which scene is up, for the hand-over between them.
    private var visualHeight: CGFloat {
        if case .guarding = model.scene { return VaultReceiptGrid.size }
        return BlockStrip.height(labelHeight: labelHeight)
    }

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
            insertion: .opacity.combined(with: .scale(scale: 0.96)).animation(FeltMotion.blockScene.delay(0.45)),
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
            let size = max(0, min(Self.maxBlock, floor((geometry.size.width - 3 * Self.gap - Self.apart) / 4)))
            ZStack(alignment: .topLeading) {
                ForEach(Array(model.items.enumerated()), id: \.element.id) { index, item in
                    let x = xPosition(index, size: size, width: geometry.size.width)
                    BlockColumn(item: item, size: size, labelHeight: labelHeight, labelGap: Self.labelGap)
                        .frame(width: size + Self.gap)
                        .offset(x: x - Self.gap / 2)
                        .zIndex(model.leads && index == 0 ? 10 : Double(6 - index))
                        // Each block a moment after the one before it.
                        .animation(
                            reduceMotion ? nil : FeltMotion.blockSlide.delay(Double(index) * FeltMotion.blockCascade),
                            value: x
                        )
                        .transition(transition(index: index, size: size))
                }
            }
            .frame(width: geometry.size.width, alignment: .topLeading)
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.blockSlide, value: model.items.map(\.id))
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
                .foregroundStyle(item.bottomIsCaution ? AnyShapeStyle(ErrorSeverity.caution.noteForeground) : AnyShapeStyle(.primary))
                .fontWeight(isLead ? .semibold : .regular)
        }
    }

    /// The payment's own block, not yet in one: its time to go is the
    /// number the card is about.
    private var isLead: Bool {
        switch item.kind {
        case .waiting, .searching: true
        default: false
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
            .feltText(.metadata)
            .monospacedDigit()
            // A block's words are drawn on a column as wide as the block:
            // past the largest standard size a height would be cut to
            // "978…", so they stop growing there.
            .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            // Kept apart from the next column's words.
            .padding(.horizontal, 3)
            .frame(height: labelHeight)
            // Swap immediately as the block changes/slides (matching
            // NewestBlocksStrip): cross-fading text inside a sliding column
            // leaves the old and new words ghosted on top of each other.
            .contentTransition(.identity)
    }
}

/// One block. A payment's block changes in place: when it lands it fills to
/// the top, turns, and settles from a little larger.
///
/// In the Tulip theme (DESIGN.md, the Tulip look) it is drawn as a tulip: a
/// waiting payment is a bud that fills with colour as its time passes, and
/// when its block comes it opens into a bloom as it settles. A mined block is
/// a grey bloom, your block a pink one, the vault a closed bud
/// with a padlock. Bud, bloom and vault read apart by shape; your bloom and
/// a mined one differ by colour.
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
    /// Closed for the moment a bloom takes a bud's place, then opened as it settles.
    @State private var petalsOpen = true
    /// The later steps of a change still to play, if any.
    @State private var pending: Task<Void, Never>?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.feltTheme) private var theme

    init(kind: BlockConfirmation.Item.Kind, size: CGFloat, mark: String? = nil) {
        self.kind = kind
        self.size = size
        self.mark = mark
        _shown = State(initialValue: kind)
    }

    var body: some View {
        ZStack {
            switch theme {
            case .blocks: glassFace
            case .tulip: tulipFace
            }
        }
        .frame(width: size, height: size)
        // A soft lift, no more: these are drawings, not objects.
        .shadow(color: .black.opacity(isSolid ? (colorScheme == .dark ? 0.3 : 0.07) : 0), radius: 6, y: 3)
        .scaleEffect(scale)
        .onChange(of: kind) { old, new in change(from: old, to: new) }
    }

    /// The block as glass: a frame, a face inset in it, liquid rising in the
    /// face, and a glyph on it.
    @ViewBuilder
    private var glassFace: some View {
        let corner = size * 0.22
        let inset = size * 0.125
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

    /// The block as a tulip.
    @ViewBuilder
    private var tulipFace: some View {
        // Under a found bud while it turns: a still copy of it, full.
        if turning { bud(level: 1) }
        switch shown {
        case .waiting(let fill):
            if found {
                SecretsGrid(found: true).padding(size * 0.06)
            } else {
                bud(level: topUp ? 1 : fill)
            }
        case .searching:
            SecretsGrid(found: false).padding(size * 0.06)
        case .mined:
            bloom(yours: false)
        case .yours:
            bloom(yours: true)
        case .vault:
            lockedBud
        }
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
            petalsOpen = true
        }
        switch (old, new) {
        case (.waiting, .waiting):
            withAnimation(reduceMotion ? nil : FeltMotion.blockFill(seconds: 15)) { shown = new }
        case (.waiting, .yours), (.waiting, .vault):
            guard !reduceMotion else {
                withAnimation(FeltMotion.reducedFade) { shown = new }
                return
            }
            withAnimation(FeltMotion.blockTopUp) { topUp = true }
            pending = Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(300))
                guard !Task.isCancelled else { return }
                petalsOpen = false
                withAnimation(FeltMotion.crossFade) { shown = new }
                scale = 1.1
                try? await Task.sleep(for: .milliseconds(16))
                guard !Task.isCancelled else { return }
                // The bloom opens as it settles: one motion, not two.
                withAnimation(FeltMotion.blockSettle) { scale = 1; petalsOpen = true }
                try? await Task.sleep(for: .milliseconds(220))
                guard !Task.isCancelled else { return }
                topUp = false
            }
        case (.waiting, .mined):
            // Home's next block, found: it tops up, then turns into a mined
            // block over a still copy of itself, with no settle (it is not a
            // payment of yours).
            guard !reduceMotion else {
                withAnimation(FeltMotion.reducedFade) { shown = new }
                return
            }
            withAnimation(FeltMotion.blockTopUp) { topUp = true }
            pending = Task { @MainActor in
                // Halfway through the top-up its strong curve is nearly full,
                // so the still copy matches, and the block never rests on the
                // liquid's tone.
                try? await Task.sleep(for: .milliseconds(150))
                guard !Task.isCancelled else { return }
                turning = true
                petalsOpen = false
                // It opens as it turns grey: one motion.
                withAnimation(FeltMotion.blockTurn) { shown = new; petalsOpen = true }
                try? await Task.sleep(for: .milliseconds(300))
                guard !Task.isCancelled else { return }
                turning = false
                topUp = false
            }
        case (.searching, .waiting):
            // Found: the nine stay lit a moment, then the spend waits like any payment.
            found = true
            pending = Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(1200))
                guard !Task.isCancelled else { return }
                withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade) { shown = new; found = false }
            }
        default:
            withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade) { shown = new }
        }
    }

    private var isSolid: Bool {
        switch shown {
        case .mined, .yours, .vault: true
        case .waiting, .searching: false
        }
    }

    // MARK: Glass (Blocks)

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

    // MARK: Tulip

    private var stroke: CGFloat { 2.6 * size / Tulip.box }

    private func stem(_ color: some ShapeStyle, from top: CGFloat, clippedByBud: Bool = false) -> some View {
        ZStack {
            Tulip.Stem(top: top).stroke(color, style: StrokeStyle(lineWidth: stroke, lineCap: .round))
            Tulip.Leaf().fill(color)
            if clippedByBud {
                Tulip.Bud().fill(.black).blendMode(.destinationOut)
            }
        }
        .compositingGroup()
    }

    /// A payment not yet in a block: a bud, filling with colour from the
    /// bottom as its time passes.
    private func bud(level: Double) -> some View {
        ZStack {
            stem(Color(.systemGray3), from: 44, clippedByBud: true)
            Tulip.Bud().fill(Color(.secondarySystemFill))
            Tulip.HeartFill(level: level)
            Tulip.Bud().stroke(Color.primary.opacity(0.12), style: StrokeStyle(lineWidth: 1, lineJoin: .round))
        }
    }

    /// A block in the chain: an open bloom, grey for somebody else's, pink
    /// for yours.
    private func bloom(yours: Bool) -> some View {
        let anchor = UnitPoint(x: 0.5, y: 46 / Tulip.box)
        let side: Color = yours ? Tulip.petal : Tulip.minedSide
        return ZStack {
            stem(yours ? Tulip.leaf : Tulip.minedSide, from: 46)
            Tulip.Petal(side: .leading).fill(side)
                .rotationEffect(.degrees(petalsOpen ? 0 : 16), anchor: anchor)
            Tulip.Petal(side: .trailing).fill(side)
                .rotationEffect(.degrees(petalsOpen ? 0 : -16), anchor: anchor)
            if yours {
                Tulip.Petal(side: .center)
                    .fill(LinearGradient(colors: [Tulip.petalLight, Tulip.petal], startPoint: .top, endPoint: .bottom))
            } else {
                Tulip.Petal(side: .center).fill(Tulip.minedMiddle)
            }
        }
    }

    /// The vault holding bitcoin: a closed bud in the inverted ink, padlocked.
    private var lockedBud: some View {
        ZStack {
            stem(Color(.systemGray2), from: 44)
            Tulip.Bud().fill(.primary)
            Tulip.Shackle().stroke(Color(.systemBackground), lineWidth: 1.9 * size / Tulip.box)
            Tulip.LockBody().fill(Color(.systemBackground))
        }
    }
}

extension AppTheme {
    /// One of the vault's 79 secrets in `rect`: a rounded square, or a bud.
    func cell(in rect: CGRect) -> Path {
        switch self {
        case .blocks: Path(roundedRect: rect, cornerRadius: rect.width * 0.28)
        case .tulip: Tulip.cell(in: rect)
        }
    }

    /// The same cell once lit as found: the square as it is, the bud opened.
    func openCell(in rect: CGRect) -> Path {
        switch self {
        case .blocks: cell(in: rect)
        case .tulip: Tulip.bloomCell(in: rect)
        }
    }

    /// The colour a found cell lights: the confirmed green, or the tulip's pink.
    var found: Color {
        switch self {
        case .blocks: .green
        case .tulip: Tulip.petal
        }
    }
}

/// The tulip drawings, on a 64 point square that each shape scales to fit.
enum Tulip {
    static let box: CGFloat = 64

    /// The tulip's pink, and the lighter pink at the top of your bloom.
    static let petal = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0.878, green: 0.337, blue: 0.545, alpha: 1)
        : UIColor(red: 0.851, green: 0.275, blue: 0.490, alpha: 1) })
    static let petalLight = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0.961, green: 0.604, blue: 0.753, alpha: 1)
        : UIColor(red: 0.969, green: 0.663, blue: 0.776, alpha: 1) })
    /// Your bloom's stem and leaf: a plant's green, not the confirmed-state green.
    static let leaf = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0.298, green: 0.702, blue: 0.427, alpha: 1)
        : UIColor(red: 0.227, green: 0.541, blue: 0.322, alpha: 1) })
    /// A mined bloom's greys: a step lighter in dark, so it holds against black.
    static let minedSide = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? .systemGray2 : .systemGray3 })
    static let minedMiddle = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0.486, green: 0.486, blue: 0.502, alpha: 1)
        : .systemGray4 })

    /// Runs `draw` in the 64 point square laid over `rect`.
    private static func scaled(_ rect: CGRect, _ draw: (inout Path) -> Void) -> Path {
        var path = Path()
        draw(&path)
        let s = min(rect.width, rect.height) / box
        return path.applying(CGAffineTransform(translationX: rect.midX - box / 2 * s, y: rect.midY - box / 2 * s).scaledBy(x: s, y: s))
    }

    /// A closed tulip head, three points at its top.
    static func budPath(_ p: inout Path) {
        p.move(to: CGPoint(x: 18, y: 14))
        p.addCurve(to: CGPoint(x: 32, y: 44), control1: CGPoint(x: 17, y: 33), control2: CGPoint(x: 23, y: 44))
        p.addCurve(to: CGPoint(x: 46, y: 14), control1: CGPoint(x: 41, y: 44), control2: CGPoint(x: 47, y: 33))
        p.addLine(to: CGPoint(x: 39.5, y: 21))
        p.addLine(to: CGPoint(x: 32, y: 8))
        p.addLine(to: CGPoint(x: 24.5, y: 21))
        p.closeSubpath()
    }

    struct Bud: Shape {
        func path(in rect: CGRect) -> Path { scaled(rect, budPath) }
    }

    /// Stemless tulip bud sized for 36pt ledger and vault row icons: the same
    /// three-point crown and rounded base as `Bud`, widened slightly so row
    /// symbols sit comfortably inside without a stem.
    struct RowBud: Shape {
        private static let box: CGFloat = 36

        func path(in rect: CGRect) -> Path {
            var p = Path()
            p.move(to: CGPoint(x: 5.5, y: 7.5))
            p.addCurve(to: CGPoint(x: 18, y: 33.5), control1: CGPoint(x: 4.2, y: 24.5), control2: CGPoint(x: 9.8, y: 33.5))
            p.addCurve(to: CGPoint(x: 30.5, y: 7.5), control1: CGPoint(x: 26.2, y: 33.5), control2: CGPoint(x: 31.8, y: 24.5))
            p.addLine(to: CGPoint(x: 24.5, y: 13.8))
            p.addLine(to: CGPoint(x: 18, y: 3.2))
            p.addLine(to: CGPoint(x: 11.5, y: 13.8))
            p.closeSubpath()
            let s = min(rect.width, rect.height) / Self.box
            return p.applying(
                CGAffineTransform(
                    translationX: rect.midX - Self.box / 2 * s,
                    y: rect.midY - Self.box / 2 * s
                ).scaledBy(x: s, y: s)
            )
        }
    }

    struct Stem: Shape {
        let top: CGFloat
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                p.move(to: CGPoint(x: 32, y: top))
                p.addLine(to: CGPoint(x: 32, y: 62))
            }
        }
    }

    struct Leaf: Shape {
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                p.move(to: CGPoint(x: 32, y: 59.5))
                p.addCurve(to: CGPoint(x: 20.5, y: 45.5), control1: CGPoint(x: 25, y: 57.5), control2: CGPoint(x: 20.5, y: 52))
                p.addCurve(to: CGPoint(x: 32, y: 59.5), control1: CGPoint(x: 26, y: 47.5), control2: CGPoint(x: 31, y: 52))
                p.closeSubpath()
            }
        }
    }

    struct Petal: Shape {
        enum Side { case leading, center, trailing }
        let side: Side
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                switch side {
                case .leading:
                    p.move(to: CGPoint(x: 32, y: 46))
                    p.addCurve(to: CGPoint(x: 11, y: 16), control1: CGPoint(x: 20, y: 46), control2: CGPoint(x: 12, y: 36))
                    p.addCurve(to: CGPoint(x: 32, y: 46), control1: CGPoint(x: 20, y: 20), control2: CGPoint(x: 28, y: 30))
                case .trailing:
                    // Traced clockwise to match .leading and .center so combining all three
                    // petals in bloomCell(in:) never cancels out under the non-zero winding rule.
                    p.move(to: CGPoint(x: 32, y: 46))
                    p.addCurve(to: CGPoint(x: 53, y: 16), control1: CGPoint(x: 36, y: 30), control2: CGPoint(x: 44, y: 20))
                    p.addCurve(to: CGPoint(x: 32, y: 46), control1: CGPoint(x: 52, y: 36), control2: CGPoint(x: 44, y: 46))
                case .center:
                    p.move(to: CGPoint(x: 24, y: 44))
                    p.addCurve(to: CGPoint(x: 32, y: 7), control1: CGPoint(x: 22, y: 30), control2: CGPoint(x: 26, y: 16))
                    p.addCurve(to: CGPoint(x: 40, y: 44), control1: CGPoint(x: 38, y: 16), control2: CGPoint(x: 42, y: 30))
                }
                p.closeSubpath()
            }
        }
    }

    /// The colour in a waiting bud, radiating upward from the stem's base
    /// as `level` grows so the centre petal warms gently ahead of the sides.
    struct HeartFill: View, Animatable {
        var level: Double
        var animatableData: Double { get { level } set { level = newValue } }

        var body: some View {
            Canvas { context, size in
                let lv = max(0, min(1, level))
                let opacity = min(1, max(0, (lv - 0.005) / 0.28))
                guard opacity > 0 else { return }

                let rect = CGRect(origin: .zero, size: size)
                context.clip(to: Bud().path(in: rect))

                let s = min(size.width, size.height) / box
                let originX = size.width / 2 - box / 2 * s
                let originY = size.height / 2 - box / 2 * s
                let center = CGPoint(x: 32, y: 44)
                let radius = 4 + 42 * CGFloat(lv)
                let innerStop = max(0.12, min(0.78, lv * 0.78))

                let gradient = Gradient(stops: [
                    .init(color: petal.opacity(0.90 * opacity), location: 0),
                    .init(color: petal.opacity(0.74 * opacity), location: innerStop),
                    .init(color: petalLight.opacity(0.32 * opacity), location: 0.86),
                    .init(color: petalLight.opacity(0), location: 1)
                ])

                // Stretch slightly vertically around the base so the centre petal leads.
                let transform = CGAffineTransform(translationX: originX, y: originY)
                    .scaledBy(x: s, y: s)
                    .translatedBy(x: center.x, y: center.y)
                    .scaledBy(x: 0.92, y: 1.12)
                    .translatedBy(x: -center.x, y: -center.y)
                context.concatenate(transform)

                let circle = Path(ellipseIn: CGRect(
                    x: center.x - radius,
                    y: center.y - radius,
                    width: radius * 2,
                    height: radius * 2
                ))
                context.fill(
                    circle,
                    with: .radialGradient(gradient, center: center, startRadius: 0, endRadius: radius)
                )
            }
        }
    }

    struct Shackle: Shape {
        var open = false

        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                if open {
                    p.move(to: CGPoint(x: 29, y: 28.5))
                    p.addLine(to: CGPoint(x: 29, y: 24))
                    p.addCurve(to: CGPoint(x: 35, y: 24), control1: CGPoint(x: 29, y: 20), control2: CGPoint(x: 35, y: 20))
                } else {
                    p.move(to: CGPoint(x: 29, y: 28))
                    p.addLine(to: CGPoint(x: 29, y: 25.5))
                    p.addCurve(to: CGPoint(x: 35, y: 25.5), control1: CGPoint(x: 29, y: 21.5), control2: CGPoint(x: 35, y: 21.5))
                    p.addLine(to: CGPoint(x: 35, y: 28))
                }
            }
        }
    }

    struct LockBody: Shape {
        var open = false

        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                p.addRoundedRect(
                    in: CGRect(x: 26.75, y: open ? 28 : 27.5, width: 10.5, height: 8.5),
                    cornerSize: CGSize(width: 2, height: 2)
                )
            }
        }
    }

    /// One of the vault's 79 secrets: a tulip head, a little wider than the
    /// cell, so the grid reads as a field of buds in rows.
    static func cell(in rect: CGRect) -> Path {
        var path = Path()
        budPath(&path)
        let s = rect.width * 1.3 / 36
        return path.applying(CGAffineTransform(translationX: rect.midX - 32 * s, y: rect.midY - 26 * s).scaledBy(x: s, y: s))
    }

    /// The same cell opened: a bloom's three petals, so it reads wider and
    /// open where the bud was closed, by shape as well as colour.
    static func bloomCell(in rect: CGRect) -> Path {
        var path = Path()
        for side in [Petal.Side.leading, .center, .trailing] {
            path.addPath(Petal(side: side).path(in: CGRect(x: 0, y: 0, width: box, height: box)))
        }
        // A little smaller than the bud's scale: open, it is wider, and its
        // neighbours in the check must stay apart.
        let s = rect.width * 1.05 / 36
        return path.applying(CGAffineTransform(translationX: rect.midX - 32 * s, y: rect.midY - 26.5 * s).scaledBy(x: s, y: s))
    }
}

/// The vault's 79 secrets once its own block has left the strip: a nine by
/// nine grid of square cells (buds, in the Tulip theme), the last row of seven
/// centred, with a padlock drawn one tone brighter by the cells it covers.
/// Still between blocks. When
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
    @Environment(\.feltTheme) private var theme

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
                    var rng = SeededRandom(seed: UInt64(max(0, now.timeIntervalSinceReferenceDate * 11)))
                    while lit.count < 10 { lit.insert(Int(rng.next() % UInt64(Self.count))) }
                }
                // The padlock lights once after the blink, or after the grid comes in.
                let lockInStart = pulsed.map { $0.addingTimeInterval(Self.blinkLength) }
                    ?? appeared.map { $0.addingTimeInterval(Self.enterLength + 0.12) }
                for index in 0..<Self.count {
                    let (row, column) = Self.position(index)
                    let isLock = Self.isLock(index)
                    var alpha = isLock ? Self.lockRest : Self.rest
                    var rise = 0.0
                    if let appeared {
                        let seen = now.timeIntervalSince(appeared) - Double((index * 37) % 23) / 23 * 0.5
                        alpha *= min(1, max(0, seen / 0.26))
                    }
                    let blinking = lit.contains(index)
                    if blinking { alpha = 1 }
                    if isLock, let lockInStart {
                        let u = (now.timeIntervalSince(lockInStart) - Double(row) * Self.rowStagger) / Self.lockInLength
                        if u > 0 && u < 1 {
                            rise = u < 0.22 ? u / 0.22 : 1 - (u - 0.22) / 0.78
                            alpha += (1 - alpha) * rise
                        }
                    }
                    let rect = CGRect(
                        x: origin.x + (CGFloat(column) + 0.5) * pitch - cell / 2,
                        y: origin.y + (CGFloat(row) + 0.5) * pitch - cell / 2,
                        width: cell, height: cell
                    )
                    let shape = theme.cell(in: rect)
                    if theme == .tulip {
                        // A blinking bud flowers pink; the padlock blushes pink as it lights.
                        canvas.fill(shape, with: .color(blinking ? Tulip.petal : .primary.opacity(alpha)))
                        if rise > 0 { canvas.fill(shape, with: .color(Tulip.petal.opacity(rise))) }
                    } else {
                        canvas.fill(shape, with: .color(.primary.opacity(alpha)))
                    }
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
struct PadlockGrid: View, Animatable {
    var open = true
    /// The grid's tone, and the padlock's, one step brighter.
    var rest = 0.2
    var lock = 0.55

    var animatableData: Double {
        get { lock }
        set { lock = newValue }
    }

    @Environment(\.feltTheme) private var theme

    /// The padlock shut, as the guarding grid draws it.
    static let closedRows = VaultGuardGrid.lockRows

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
                canvas.fill(theme.cell(in: rect), with: .color(.primary.opacity(isLock ? lock : rest)))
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
    /// A check in ink from the start: what was done is done and now waits
    /// for its block (a payment sent). The ink turns to the found colour when
    /// the block is found, so colour still means confirmed. Without it the
    /// grid stays plain until then.
    var marked = false

    @State private var appeared: Date?
    @State private var landedAt: Date?
    /// The level the moment it landed, for the top-up to start from.
    @State private var landedFrom = 0.0
    @State private var animating = false
    /// Which run of the clock is the latest, so an earlier one ending never stops it.
    @State private var run = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.feltTheme) private var theme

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
    /// A marked check's ink, and when its first cell takes it: while the
    /// cells are still coming in, so the check is there as they settle.
    static let ink = 0.95
    static let markDelay: TimeInterval = 0.3
    static var markLength: TimeInterval {
        markDelay + Double(strokeOrder.count - 1) * strokeStagger + cellTurn
    }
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
                func square(_ index: Int, side: CGFloat, open: Bool = false) -> Path {
                    let (row, column) = VaultGuardGrid.position(index)
                    let rect = CGRect(
                        x: origin.x + (CGFloat(column) + 0.5) * pitch - side / 2,
                        y: origin.y + (CGFloat(row) + 0.5) * pitch - side / 2,
                        width: side, height: side
                    )
                    return open ? theme.openCell(in: rect) : theme.cell(in: rect)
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
                    let order = Self.strokeOrder[index]
                    // A marked grid's check takes its ink cell by cell, in
                    // the order a check is drawn, as the cells come in.
                    let ink = order.map { alpha + (Self.ink - alpha) * markProgress(at: now, order: $0) } ?? alpha
                    guard landed else {
                        canvas.fill(square(index, side: cell), with: .color(.primary.opacity(ink * seen)))
                        continue
                    }
                    let turn = turnProgress(sinceLanding, order: order)
                    if order != nil {
                        // The ink goes as the green comes in over it, a little
                        // larger; in the Tulip theme, a pink bloom over the bud.
                        let grown = cell * (1 + 0.3 * (reduceMotion ? 1 : turn))
                        canvas.fill(square(index, side: cell), with: .color(.primary.opacity(ink * (1 - turn) * seen)))
                        canvas.fill(square(index, side: grown, open: true), with: .color(theme.found.opacity(turn * seen)))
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
            run(for: max(Self.enterLength, marked ? Self.markLength : 0) + (landed ? Self.landLength : 0) + 0.1)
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

    /// 0 to 1 for one of the check's cells taking its ink on a marked grid.
    /// With no entrance to follow (Reduce Motion) the check is simply there.
    private func markProgress(at now: Date, order: Int) -> Double {
        guard marked else { return 0 }
        guard let appeared else { return 1 }
        let start = Self.markDelay + Double(order) * Self.strokeStagger
        return Self.strongEaseOut(min(1, max(0, (now.timeIntervalSince(appeared) - start) / Self.cellTurn)))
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

/// The vault's 79 secrets while the phone searches: the same cells as the
/// guarding grid, the short last row centred. A few flicker; once the
/// spend is found the nine it shows stay lit, green (pink blooms, in the
/// Tulip theme).
///
/// Found while on screen, the nine light one after another, 45 ms apart,
/// each turning green and growing over a quarter of a second. Mounted
/// already found, as on the card, they are simply lit. Reduce Motion: they
/// light together, with no growth.
struct SecretsGrid: View {
    let found: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.feltTheme) private var theme
    /// When the nine were found while this grid was on screen.
    @State private var foundAt: Date?
    @State private var blooming = false

    static let count = 79
    static let shown: Set<Int> = [3, 14, 22, 31, 40, 47, 58, 66, 75]
    /// One cell's turn, and the whole run of nine.
    static let bloom: TimeInterval = 0.25
    static var bloomLength: TimeInterval { bloom + FeltMotion.blockCascade * Double(shown.count - 1) }

    var body: some View {
        TimelineView(.animation(
            minimumInterval: blooming ? nil : (found ? 3600 : (reduceMotion ? 0.45 : 0.09)),
            paused: found && !blooming
        )) { context in
            Canvas { canvas, area in
                let step = min(area.width, area.height) / 9
                let dot = step * 0.58
                var lit = Set<Int>()
                if !found {
                    var rng = SeededRandom(seed: UInt64(max(0, context.date.timeIntervalSinceReferenceDate * 11)))
                    while lit.count < 10 { lit.insert(Int(rng.next() % UInt64(Self.count))) }
                }
                let order = Self.shown.sorted()
                for index in 0..<Self.count {
                    let (row, column) = VaultGuardGrid.position(index)
                    let rect = CGRect(
                        x: (CGFloat(column) + 0.5) * step - dot / 2,
                        y: (CGFloat(row) + 0.5) * step - dot / 2,
                        width: dot, height: dot
                    )
                    let opened = found && Self.shown.contains(index)
                    guard opened else {
                        let color: Color = found ? .secondary.opacity(0.5)
                            : (lit.contains(index) ? .primary : .secondary.opacity(0.6))
                        canvas.fill(theme.cell(in: rect), with: .color(color))
                        continue
                    }
                    // The nine it found light green, a little larger; in the
                    // Tulip theme they open into pink blooms. One after another.
                    let turn = order.firstIndex(of: index) ?? 0
                    let progress = Self.progress(turn: turn, since: foundAt, at: context.date)
                    if progress < 1 {
                        canvas.fill(theme.cell(in: rect), with: .color(.secondary.opacity(0.5)))
                    }
                    guard progress > 0 else { continue }
                    let grow = dot * 0.15 * progress
                    let grown = rect.insetBy(dx: -grow, dy: -grow)
                    canvas.fill(theme.openCell(in: grown), with: .color(theme.found.opacity(progress)))
                }
            }
        }
        .onChange(of: found) { _, isFound in
            foundAt = isFound && !reduceMotion ? Date() : nil
            blooming = foundAt != nil
        }
        .task(id: foundAt) {
            guard foundAt != nil else { return }
            try? await Task.sleep(for: .seconds(Self.bloomLength))
            if !Task.isCancelled { blooming = false }
        }
    }

    /// How far one of the nine has lit, 0 to 1, on a strong ease-out: the
    /// curve of `FeltMotion.blockTopUp`. Lit at once when it was not seen found.
    static func progress(turn: Int, since foundAt: Date?, at now: Date) -> Double {
        guard let foundAt else { return 1 }
        let t = (now.timeIntervalSince(foundAt) - FeltMotion.blockCascade * Double(turn)) / bloom
        return quickOut(min(max(t, 0), 1))
    }

    /// cubic-bezier(0.23, 1, 0.32, 1), near enough: a quick start that settles long.
    static func quickOut(_ t: Double) -> Double { 1 - pow(1 - t, 4) }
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
