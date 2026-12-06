import SwiftUI

/// Where something is in a short journey: a few stops on one line, a check on
/// each one passed and a dot on the one in progress.
///
/// The vault has two: moved in, protected, moved out; and, on the way out,
/// searching, confirming, in the wallet.
struct StepTracker: View {
    let labels: [String]
    /// The stop in progress: `-1` before the journey starts, `labels.count`
    /// when every stop is done.
    let current: Int

    @ScaledMetric(relativeTo: .footnote) private var stopSize: CGFloat = 28
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let lineHeight: CGFloat = 6
    private static let waiting = Color(.tertiarySystemFill)

    var body: some View {
        VStack(spacing: 8) {
            HStack(spacing: 0) {
                ForEach(labels.indices, id: \.self) { index in
                    stop(index)
                    if index < labels.count - 1 {
                        Rectangle()
                            .fill(index < current ? Color.primary : Self.waiting)
                            .frame(height: Self.lineHeight)
                    }
                }
            }
            HStack(alignment: .top, spacing: 8) {
                ForEach(labels.indices, id: \.self) { index in
                    Text(labels[index])
                        .cashuText(.metadata)
                        .fontWeight(.medium)
                        .foregroundStyle(index <= current ? AnyShapeStyle(.primary) : AnyShapeStyle(.secondary))
                        .multilineTextAlignment(textAlignment(index))
                        .frame(maxWidth: .infinity, alignment: frameAlignment(index))
                }
            }
        }
        .animation(reduceMotion ? nil : CashuMotion.settle, value: current)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spokenProgress)
    }

    private func stop(_ index: Int) -> some View {
        let isDone = index < current
        let isNow = index == current
        return ZStack {
            Circle()
                .strokeBorder(isDone || isNow ? Color.primary : Self.waiting, lineWidth: 2)
            if isDone {
                Image(systemName: "checkmark")
                    .font(.caption.weight(.bold))
            } else if isNow {
                Circle()
                    .fill(Color.primary)
                    .frame(width: stopSize * 0.36, height: stopSize * 0.36)
            }
        }
        .frame(width: stopSize, height: stopSize)
    }

    private func textAlignment(_ index: Int) -> TextAlignment {
        index == 0 ? .leading : (index == labels.count - 1 ? .trailing : .center)
    }

    private func frameAlignment(_ index: Int) -> Alignment {
        index == 0 ? .leading : (index == labels.count - 1 ? .trailing : .center)
    }

    private var spokenProgress: String {
        guard current >= 0 else { return "\(labels.count) steps: \(labels.joined(separator: ", "))" }
        guard current < labels.count else { return "All \(labels.count) steps done" }
        return "Step \(current + 1) of \(labels.count), \(labels[current])"
    }
}
