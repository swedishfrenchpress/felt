import SwiftUI

/// Home's empty state: the next block, glass and filling as the minutes since
/// the newest block pass, beside the three newest blocks, drawn as the block
/// card draws them. No title and no words (DESIGN.md, "Empty states"); the
/// zero balance above already says nothing has happened yet. VoiceOver reads
/// the strip as one element.
///
/// No entrance: Home is opened many times a day and the strip is simply
/// there. When the next block is found it tops up and turns in its place,
/// then moves into the chain; the oldest block slides out past the right end
/// with the chain, fading, and a new next block fades in at the left.
struct NewestBlocksStrip: View {
    /// Newest first, as `WalletManager.recentBlocks`. Empty until the first
    /// sync answers.
    let blocks: [ChainBlock]
    let network: BitcoinNetwork
    var serverUnreachable = false

    /// The strip is a picture; its words stop growing at the largest standard
    /// size so heights never run into each other.
    private static let largestText = DynamicTypeSize.xxxLarge
    private static let tick: TimeInterval = 15

    /// Placeholders carry no block height or time, so they always draw as
    /// blocks even in the Tulip theme rather than blank, unlabeled flowers.
    static func faceTheme(for kind: NewestBlocks.Item.Kind, active: AppTheme) -> AppTheme {
        if case .placeholder = kind { return .blocks }
        return active
    }

    var body: some View {
        TimelineView(.periodic(from: .now, by: Self.tick)) { context in
            NewestBlocksContent(model: NewestBlocks(
                blocks: blocks,
                network: network,
                now: context.date,
                serverUnreachable: serverUnreachable
            ))
        }
        .dynamicTypeSize(...Self.largestText)
    }
}

private struct NewestBlocksContent: View {
    let model: NewestBlocks

    @ScaledMetric(relativeTo: .footnote) private var labelHeight: CGFloat = 18
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.feltTheme) private var theme
    /// The items as last drawn, to tell a found block and the first blocks
    /// arriving apart from an ordinary move.
    @State private var previous: [NewestBlocks.Item] = []
    /// Blocks that have left the strip but are still drawn while they slide
    /// out with the chain. Kept in the list, not left to a removal
    /// transition: a transition's offset jumped to its end on the first
    /// frame while its fade waited, and the oldest block stood apart from
    /// the chain.
    @State private var leaving: [NewestBlocks.Departure] = []
    /// A found block's words from before it was found, by block, until it turns.
    @State private var heldWords: [String: String] = [:]
    @State private var cleanup: Task<Void, Never>?

    private static let maxBlock: CGFloat = 64
    private static let gap: CGFloat = 12
    /// The next block stands this much apart from the chain.
    private static let apart: CGFloat = 10
    private static let labelGap: CGFloat = 8
    private static let placeholderOpacity = 0.4
    /// When a found block turns, a little into its top-up (`BlockFace`): its
    /// words change then, with the picture.
    private static let turnAfter: Duration = .milliseconds(150)
    /// By then every block leaving has slid out and faded.
    private static let leftAfter: Duration = .milliseconds(1100)

    private var ids: [String] { model.items.map(\.id) }

    var body: some View {
        ZStack {
            strip
                // Under Reduce Motion the strip cross-fades as a whole: nothing
                // slides and nothing jumps a place.
                .id(reduceMotion ? ids : [])
                .transition(.opacity)
        }
        .animation(reduceMotion ? FeltMotion.reducedFade : nil, value: ids)
        .frame(height: labelHeight * 2 + Self.labelGap * 2 + Self.maxBlock)
        .onAppear {
            previous = model.items
            leaving = []
            heldWords = [:]
        }
        .onChange(of: model.items) { _, items in record(from: previous, to: items) }
        .onDisappear { cleanup?.cancel() }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(model.spoken)
        .accessibilityIdentifier("home-newest-blocks")
    }

    /// One place in the strip: a block in it, or one on its way out.
    private struct Column: Identifiable {
        let item: NewestBlocks.Item
        let slot: Int
        let isLeaving: Bool
        var id: String { item.id }
    }

    /// The blocks to draw. In the frame of a change `previous` is still the
    /// old list, so the blocks leaving and the found block's old words come
    /// from it; after that they come from what `record` kept.
    private func columns(_ change: Change) -> [Column] {
        let current = model.items.enumerated().map { index, item in
            var item = item
            if let words = heldWords[item.id] ?? change.heldWords[item.id] {
                item = NewestBlocks.Item(id: item.id, kind: item.kind, top: item.top, bottom: words)
            }
            return Column(item: item, slot: index, isLeaving: false)
        }
        let staying = Set(ids)
        let departing = (leaving + change.departing).filter { !staying.contains($0.item.id) }
        var seen = Set<String>()
        let gone = departing.filter { seen.insert($0.item.id).inserted }
            .map { Column(item: $0.item, slot: $0.slot, isLeaving: true) }
        return current + gone
    }

    private var strip: some View {
        GeometryReader { geometry in
            // As the card's strip: blocks shrink to fit a narrow screen and
            // never grow past 64.
            let size = max(0, min(Self.maxBlock, floor((geometry.size.width - 3 * Self.gap - Self.apart) / 4)))
            let change = Change(from: previous, to: model.items, reduceMotion: reduceMotion)
            ZStack(alignment: .topLeading) {
                ForEach(columns(change)) { entry in
                    let delay = change.delay(entry.slot)
                    column(entry.item, size: size)
                        // A block leaving fades sooner than it slides, so it
                        // is gone before it reaches the edge.
                        .opacity(entry.isLeaving ? 0 : 1)
                        .animation(reduceMotion ? nil : FeltMotion.reflow.delay(delay), value: ids)
                        .frame(width: size + Self.gap)
                        .offset(x: x(entry.slot, size: size, width: geometry.size.width) - Self.gap / 2)
                        .zIndex(Double(Self.slotsZ - entry.slot))
                        // Keyed on the blocks, not the width: a rotation moves
                        // them at once. One curve for every block, the ones
                        // leaving too, so the chain moves as one.
                        .animation(reduceMotion ? nil : FeltMotion.blockSlide.delay(delay), value: ids)
                        .transition(transition(for: entry, change: change))
                }
            }
            .frame(width: geometry.size.width, alignment: .topLeading)
        }
    }

    /// Keeps what the change needs drawn after its own frame: the blocks
    /// leaving until they are out, the found block's old words until it turns.
    private func record(from old: [NewestBlocks.Item], to new: [NewestBlocks.Item]) {
        let change = Change(from: old, to: new, reduceMotion: reduceMotion)
        previous = new
        let staying = Set(new.map(\.id))
        leaving = (leaving + change.departing).filter { !staying.contains($0.item.id) }
        heldWords.merge(change.heldWords) { _, newer in newer }
        guard !leaving.isEmpty || !heldWords.isEmpty else { return }
        cleanup?.cancel()
        cleanup = Task { @MainActor in
            try? await Task.sleep(for: Self.turnAfter)
            guard !Task.isCancelled else { return }
            heldWords = [:]
            try? await Task.sleep(for: Self.leftAfter - Self.turnAfter)
            guard !Task.isCancelled else { return }
            leaving = []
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
        return BlockFace(kind: kind, size: size)
            .environment(\.feltTheme, NewestBlocksStrip.faceTheme(for: item.kind, active: theme))
            .opacity(opacity)
    }

    private func label(_ text: String) -> some View {
        Text(text)
            // Before the role, which sets its own factor of 1: the closer
            // modifier wins, and a height must shrink before it is cut.
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .feltText(.metadata)
            .monospacedDigit()
            .foregroundStyle(.secondary)
            .padding(.horizontal, 2)
            .frame(height: labelHeight)
            // Words swap the moment their block changes and travel with it.
            // Cross-faded inside a block that is sliding, the old words stayed
            // where they were.
            .contentTransition(.identity)
    }

    private func transition(for column: Column, change: Change) -> AnyTransition {
        guard !reduceMotion else { return .opacity }
        // Already faded out by the time it is taken away.
        if column.isLeaving { return .identity }
        if case .placeholder = column.item.kind {
            // Placeholders only ever leave by being filled: they go in place.
            return .asymmetric(
                insertion: .opacity.animation(FeltMotion.reflow),
                removal: .opacity.animation(FeltMotion.crossFade)
            )
        }
        // Blocks come in where they will stand: the first blocks over the
        // placeholders, and newer blocks once the chain has made room. With
        // several found at once the found block crosses their places, so
        // they all wait as the new next block does, never fading in under it.
        // No offset: a transition's offset jumps rather than moves here.
        let insertion: AnyTransition = change.filling
            ? .opacity.combined(with: .scale(scale: 0.96))
                .animation(FeltMotion.reflow.delay(Double(column.slot) * FeltMotion.blockCascade))
            : .opacity.combined(with: .scale(scale: 0.9))
                .animation(FeltMotion.blockSlide.delay(change.delay(0)))
        // Blocks leave through `leaving`; this is only for a change drawn
        // without one.
        return .asymmetric(insertion: insertion, removal: .opacity.animation(FeltMotion.crossFade))
    }

    /// What kind of change the strip is drawing.
    private struct Change {
        /// The next block was just found.
        let landing: Bool
        /// The first blocks arriving over the placeholders.
        let filling: Bool
        /// The blocks leaving in this change, and where they go.
        let departing: [NewestBlocks.Departure]
        /// A found block's words from before, kept until it turns.
        let heldWords: [String: String]

        init(from old: [NewestBlocks.Item], to new: [NewestBlocks.Item], reduceMotion: Bool) {
            if let lead = old.first, case .next = lead.kind,
               let now = new.first(where: { $0.id == lead.id }), now.kind == .mined {
                landing = true
                heldWords = reduceMotion ? [:] : [lead.id: lead.bottom]
            } else {
                landing = false
                heldWords = [:]
            }
            let wasEmpty = !old.isEmpty && old.allSatisfy { if case .placeholder = $0.kind { true } else { false } }
            filling = wasEmpty && new.contains { if case .placeholder = $0.kind { false } else { true } }
            departing = reduceMotion ? [] : NewestBlocks.departures(from: old, to: new)
        }

        /// A found block turns in its place first; the chain moves after it.
        var hold: Double { landing ? FeltMotion.blockFoundHold : 0 }

        /// The chain moves right, so the block furthest right moves first and
        /// each block moves into room already made, the found block last of
        /// the chain. A block leaving moves with the last block in the strip,
        /// never ahead of it: a step ahead opened a gap at the end. A new
        /// next block comes in once the found block is mostly out of its place.
        func delay(_ slot: Int) -> Double {
            if slot == 0 { return delay(1) + Self.nextBlockWait }
            let fromRight = max(0, NewestBlocks.slots - 1 - slot)
            return hold + Double(fromRight) * FeltMotion.blockCascade
        }

        /// How long after the found block starts moving the new next block
        /// comes in: by then the found block has covered most of its way.
        private static let nextBlockWait = 0.2
    }
}
