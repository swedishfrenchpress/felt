import SwiftUI

/// The search for the vault's spend, on a screen of its own pushed over the
/// vault: the vault's secrets flickering, one lane for each of the phone's
/// cores, a square in it for each piece of 262,144 tries that core has gone
/// through, and the tries and time so far. When the spend is found, the nine
/// light one by one, then the square that held it lights in its lane, and the
/// vault screen comes back. Everything on it is the search's own count, from
/// VaultKit.
struct VaultSearchView: View {
    let board: VaultSearchBoard
    /// Whether the found spend is shown yet: held back until the screen has
    /// finished coming in, so the moment it is found is never half seen.
    var revealsFound = true

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var isFound: Bool { board.isFound && revealsFound }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                SecretsGrid(found: isFound)
                    .frame(width: 120, height: 120)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 12)
                    .accessibilityHidden(true)

                // Both sentences take their place at once, so the screen is as
                // tall as the longer and nothing under them moves when one
                // gives way to the other. A 2 pt blur while they pass keeps
                // the two from ghosting.
                ZStack(alignment: .topLeading) {
                    sentence(lead: "Nine of 79. ", rest: searching)
                        .opacity(isFound ? 0 : 1)
                        .blur(radius: isFound && !reduceMotion ? 2 : 0)
                        .accessibilityHidden(isFound)
                    sentence(lead: "Found it. ", rest: found)
                        .opacity(isFound ? 1 : 0)
                        .blur(radius: isFound || reduceMotion ? 0 : 2)
                        .accessibilityHidden(!isFound)
                }
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: isFound)
                .padding(.top, 28)

                VaultSearchLanes(lanes: board.lanes, foundBy: revealsFound ? board.foundBy : nil)
                    .padding(.top, 28)
                    .accessibilityHidden(true)

                Text("One lane for each of your iPhone's \(board.lanes.count) cores. Each square is 262,144 tries.")
                    .cashuText(.metadata)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 16)

                HStack(alignment: .firstTextBaseline) {
                    Text(board.tries < 1_000 ? "0 tries" : "\(board.tries.millionsText) tries")
                        .cashuText(.bodyEmphasis)
                    Spacer(minLength: 12)
                    Text(Self.seconds(board.elapsed))
                        .cashuText(.body)
                        .foregroundStyle(.secondary)
                }
                .monospacedDigit()
                .padding(.top, 20)
                .accessibilityElement(children: .combine)
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 24)
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Color(.systemBackground))
        .accessibilityIdentifier("vault-search")
    }

    private func sentence(lead: String, rest: String) -> some View {
        (Text(lead).foregroundStyle(.primary) + Text(rest).foregroundStyle(.secondary))
            .cashuText(.title)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var searching: String {
        "Your iPhone changes a counter inside the transaction until nine of the vault's secrets fit."
    }

    private var found: String {
        "Nine of 79 fit, after \(board.tries.millionsText) tries in \(Self.seconds(board.elapsed, long: true))."
    }

    /// "0.41 s" beside the tries; "0.41 seconds" in a sentence.
    static func seconds(_ value: TimeInterval, long: Bool = false) -> String {
        let number = value < 10
            ? value.formatted(.number.precision(.fractionLength(2)).locale(Locale(identifier: "en_US_POSIX")))
            : "\(Int(value.rounded()))"
        return long ? "\(number) seconds" : "\(number) s"
    }
}

/// One lane for each search thread, a square for each piece it has gone
/// through. Each lane keeps room for two rows from the start, so what is
/// under the lanes stands still through an ordinary search; a long one grows
/// a lane to four rows and then keeps its newest four in view.
///
/// The square that held the spend lights once the grid's nine have: green,
/// growing over a quarter of a second. Reduce Motion: it is lit at once.
struct VaultSearchLanes: View {
    let lanes: [Int]
    /// The lane whose piece held the spend, once it is shown.
    let foundBy: Int?

    @Environment(\.feltTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var width: CGFloat = 0
    @State private var foundAt: Date?
    @State private var lighting = false

    private static let pitch: CGFloat = 9
    private static let square: CGFloat = 7
    private static let laneGap: CGFloat = 8
    private static let rowsReserved = 2
    private static let rowsShown = 4
    /// The winning square starts as the grid's last cell finishes.
    private static var delay: TimeInterval { SecretsGrid.bloomLength - 0.1 }

    var body: some View {
        TimelineView(.animation(paused: !lighting)) { context in
            Canvas { canvas, _ in
                let columns = self.columns
                let progress = foundAt.map { SecretsGrid.easeOut(min(max(
                    (context.date.timeIntervalSince($0) - Self.delay) / SecretsGrid.bloom, 0), 1)) } ?? 1
                var top: CGFloat = 0
                for (lane, done) in lanes.enumerated() {
                    let won = foundBy == lane
                    let count = done + (won ? 1 : 0)
                    let rows = rowCount(count, columns: columns)
                    // Only the newest rows of a long lane: drop whole rows from the start.
                    let skipped = max(0, Int(ceil(Double(count) / Double(columns))) - rows) * columns
                    for index in skipped..<count {
                        let slot = index - skipped
                        let rect = CGRect(
                            x: CGFloat(slot % columns) * Self.pitch,
                            y: top + CGFloat(slot / columns) * Self.pitch,
                            width: Self.square, height: Self.square
                        )
                        let ink = Color.primary.opacity(foundBy == nil ? 0.55 : 0.3)
                        if won && index == count - 1 {
                            if progress < 1 { canvas.fill(theme.cell(in: rect), with: .color(ink)) }
                            if progress > 0 {
                                let grow = 1.5 * progress
                                canvas.fill(theme.openCell(in: rect.insetBy(dx: -grow, dy: -grow)),
                                            with: .color(theme.found.opacity(progress)))
                            }
                        } else {
                            canvas.fill(theme.cell(in: rect), with: .color(ink))
                        }
                    }
                    top += CGFloat(rows) * Self.pitch + Self.laneGap
                }
            }
        }
        .frame(height: height)
        .frame(maxWidth: .infinity)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .onChange(of: foundBy != nil) { _, isFound in
            foundAt = isFound && !reduceMotion ? Date() : nil
            lighting = foundAt != nil
        }
        .task(id: foundAt) {
            guard foundAt != nil else { return }
            try? await Task.sleep(for: .seconds(Self.delay + SecretsGrid.bloom))
            if !Task.isCancelled { lighting = false }
        }
    }

    private var columns: Int { max(1, Int((width + Self.pitch - Self.square) / Self.pitch)) }

    private func rowCount(_ count: Int, columns: Int) -> Int {
        min(Self.rowsShown, max(Self.rowsReserved, Int(ceil(Double(count) / Double(columns)))))
    }

    private var height: CGFloat {
        let columns = self.columns
        let rows = lanes.enumerated().reduce(0) { sum, lane in
            sum + rowCount(lane.element + (foundBy == lane.offset ? 1 : 0), columns: columns)
        }
        return CGFloat(rows) * Self.pitch + CGFloat(max(0, lanes.count - 1)) * Self.laneGap
    }
}
