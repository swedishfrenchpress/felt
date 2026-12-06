import SwiftUI

/// Home's empty state: the next block, glass and filling as the minutes since
/// the newest block pass, beside the three newest blocks, drawn as the block
/// card draws them. No title and no words (DESIGN.md, "Empty states"); the
/// zero balance above already says nothing has happened yet. VoiceOver reads
/// the strip as one element.
///
/// No entrance: Home is opened many times a day and the strip is simply
/// there. When the next block is found it tops up and turns in its place,
/// then moves into the chain; the oldest block leaves on the right and a new
/// next block comes in on the left.
struct NewestBlocksStrip: View {
    /// Newest first, as `WalletManager.recentBlocks`. Empty until the first
    /// sync answers.
    let blocks: [ChainBlock]
    let network: BitcoinNetwork

    /// The strip is a picture; its words stop growing at the largest standard
    /// size so heights never run into each other.
    private static let largestText = DynamicTypeSize.xxxLarge
    private static let tick: TimeInterval = 15

    var body: some View {
        TimelineView(.periodic(from: .now, by: Self.tick)) { context in
            NewestBlocksContent(model: NewestBlocks(blocks: blocks, network: network, now: context.date))
        }
        .dynamicTypeSize(...Self.largestText)
    }
}

private struct NewestBlocksContent: View {
    let model: NewestBlocks

    @ScaledMetric(relativeTo: .footnote) private var labelHeight: CGFloat = 18
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// The items as last drawn, to tell a found block and the first blocks
    /// arriving apart from an ordinary move.
    @State private var previous: [NewestBlocks.Item] = []

    private static let maxBlock: CGFloat = 64
    private static let gap: CGFloat = 12
    /// The next block stands this much apart from the chain.
    private static let apart: CGFloat = 10
    private static let labelGap: CGFloat = 8
    private static let placeholderOpacity = 0.4

    private var ids: [String] { model.items.map(\.id) }

    var body: some View {
        ZStack {
            strip
                // Under Reduce Motion the strip cross-fades as a whole: nothing
                // slides and nothing jumps a place.
                .id(reduceMotion ? ids : [])
                .transition(.opacity)
        }
        .animation(reduceMotion ? CashuMotion.reducedFade : nil, value: ids)
        .frame(height: labelHeight * 2 + Self.labelGap * 2 + Self.maxBlock)
        .onAppear { previous = model.items }
        .onChange(of: model.items) { _, items in previous = items }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(model.spoken)
        .accessibilityIdentifier("home-newest-blocks")
    }

    private var strip: some View {
        GeometryReader { geometry in
            // As the card's strip: blocks shrink to fit a narrow screen and
            // never grow past 64.
            let size = min(Self.maxBlock, floor((geometry.size.width - 3 * Self.gap - Self.apart) / 4))
            let change = Change(from: previous, to: model.items)
            ZStack(alignment: .topLeading) {
                ForEach(Array(model.items.enumerated()), id: \.element.id) { index, item in
                    column(item, size: size)
                        .frame(width: size + Self.gap)
                        .offset(x: x(index, size: size, width: geometry.size.width) - Self.gap / 2)
                        .zIndex(Double(Self.slotsZ - index))
                        // Keyed on the blocks, not the width: a rotation moves
                        // them at once.
                        .animation(reduceMotion ? nil : CashuMotion.blockSlide.delay(change.delay(index)), value: ids)
                        .transition(transition(for: item, index: index, change: change))
                }
            }
            .frame(width: geometry.size.width, alignment: .topLeading)
        }
    }

    private static let slotsZ = NewestBlocks.slots + 1

    private func x(_ index: Int, size: CGFloat, width: CGFloat) -> CGFloat {
        let total = 4 * size + 3 * Self.gap + Self.apart
        return (width - total) / 2 + CGFloat(index) * (size + Self.gap) + (index > 0 ? Self.apart : 0)
    }

    private func column(_ item: NewestBlocks.Item, size: CGFloat) -> some View {
        VStack(spacing: Self.labelGap) {
            label(item.top)
            face(item, size: size)
                .frame(height: Self.maxBlock, alignment: .center)
            label(item.bottom)
        }
    }

    /// One `BlockFace` whatever the kind, never a branch per kind: the next
    /// block must stay the same view when it is found, so it can top up and
    /// turn in place instead of being swapped for another.
    private func face(_ item: NewestBlocks.Item, size: CGFloat) -> some View {
        let kind: BlockConfirmation.Item.Kind
        var opacity = 1.0
        switch item.kind {
        case .next(let fill): kind = .waiting(fill: fill)
        case .mined: kind = .mined
        case .placeholder(let leading):
            kind = leading ? .waiting(fill: 0) : .mined
            opacity = Self.placeholderOpacity
        }
        return BlockFace(kind: kind, size: size).opacity(opacity)
    }

    private func label(_ text: String) -> some View {
        Text(text)
            // Before the role, which sets its own factor of 1: the closer
            // modifier wins, and a height must shrink before it is cut.
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .cashuText(.metadata)
            .monospacedDigit()
            .foregroundStyle(.secondary)
            .padding(.horizontal, 2)
            .frame(height: labelHeight)
            // Words swap the moment their block changes and travel with it.
            // Cross-faded inside a block that is sliding, the old words stayed
            // where they were.
            .contentTransition(.identity)
    }

    private func transition(for item: NewestBlocks.Item, index: Int, change: Change) -> AnyTransition {
        guard !reduceMotion else { return .opacity }
        if case .placeholder = item.kind {
            // Placeholders only ever leave by being filled: they go in place.
            return .asymmetric(
                insertion: .opacity.animation(CashuMotion.reflow),
                removal: .opacity.animation(CashuMotion.crossFade)
            )
        }
        let insertion: AnyTransition = change.filling
            // The first blocks fill their places where they stand.
            ? .opacity.combined(with: .scale(scale: 0.96))
                .animation(CashuMotion.reflow.delay(Double(index) * CashuMotion.blockCascade))
            // A newer block comes in from the left, as on the card.
            : .offset(x: -46).combined(with: .opacity).combined(with: .scale(scale: 0.9))
                .animation(CashuMotion.blockSlide.delay(change.delay(index)))
        // Exits are quicker than entrances, and lead the move: the oldest
        // block makes room first. A block only leaves when newer ones come
        // in, which is when the next block has been found, so it waits out
        // the found block's turn too. (Its transition is fixed in the frame
        // before the change, so it cannot read this change's hold.)
        let removal: AnyTransition = .offset(x: 28).combined(with: .opacity).combined(with: .scale(scale: 0.9))
            .animation(CashuMotion.reflow.delay(CashuMotion.blockFoundHold))
        return .asymmetric(insertion: insertion, removal: removal)
    }

    /// What kind of change the strip is drawing.
    private struct Change {
        /// The next block was just found.
        let landing: Bool
        /// The first blocks arriving over the placeholders.
        let filling: Bool

        init(from old: [NewestBlocks.Item], to new: [NewestBlocks.Item]) {
            if let lead = old.first, case .next = lead.kind,
               let now = new.first(where: { $0.id == lead.id }), now.kind == .mined {
                landing = true
            } else {
                landing = false
            }
            let wasEmpty = !old.isEmpty && old.allSatisfy { if case .placeholder = $0.kind { true } else { false } }
            filling = wasEmpty && new.contains { if case .placeholder = $0.kind { false } else { true } }
        }

        /// A found block turns in its place first; the chain moves after it.
        var hold: Double { landing ? CashuMotion.blockFoundHold : 0 }

        /// The chain moves right, so the block furthest right moves first and
        /// each block moves into room already made: the oldest leaves, then
        /// each newer block a moment later, the found block last of the
        /// chain. A new next block comes in once the found block is mostly
        /// out of its place.
        func delay(_ index: Int) -> Double {
            if index == 0 { return hold + 2 * CashuMotion.blockCascade + Self.nextBlockWait }
            let fromRight = Double(NewestBlocks.slots - 1 - index)
            return hold + fromRight * CashuMotion.blockCascade
        }

        /// How long after the found block starts moving the new next block
        /// comes in: by then the found block has covered most of its way.
        private static let nextBlockWait = 0.2
    }
}
