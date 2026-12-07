import ActivityKit
import SwiftUI
import WidgetKit

@main
struct FeltLiveActivityBundle: WidgetBundle {
    var body: some Widget {
        PaymentLiveActivity()
    }
}

/// One payment on its way to six blocks: Digits, with felt's f in the compact
/// island and the count beside it in a smaller face (DESIGN.md, Live Activity).
/// Every word comes from the app; this only draws.
struct PaymentLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: PaymentActivityAttributes.self) { context in
            LockScreenView(words: Words(context))
        } dynamicIsland: { context in
            let words = Words(context)
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    CountGrid(face: .vault, confirmations: words.confirmations, fill: words.fill, pitch: 11)
                        .padding(.leading, 4)
                        .padding(.vertical, 4)
                }
                DynamicIslandExpandedRegion(.center) {
                    WordsColumn(words: words, detailFont: .footnote)
                        .padding(.leading, 6)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                FeltMark(size: 24)
            } compactTrailing: {
                CompactCount(words: words)
            } minimal: {
                CountGrid(face: .five, confirmations: words.confirmations, fill: words.fill, pitch: 3.4)
            }
        }
    }
}

/// What the activity says right now: the app's words, or, once iOS shows it
/// as out of date, what is still true and when the wallet last looked.
struct Words {
    let confirmations: Int
    let fill: Double
    let title: String
    let key: String
    let keyIsCaution: Bool
    let detail: String
    let waiting: String

    init(_ context: ActivityViewContext<PaymentActivityAttributes>) {
        let state = context.state
        confirmations = state.confirmations
        fill = state.fill
        title = state.title
        if context.isStale {
            key = state.staleKey
            keyIsCaution = false
            detail = "Last checked at \(state.checkedAt.formatted(date: .omitted, time: .shortened))"
        } else {
            key = state.key
            keyIsCaution = state.keyIsCaution
            detail = state.detail
        }
        waiting = state.waiting
    }

    var spoken: String { [title, key, detail].filter { !$0.isEmpty }.joined(separator: ". ") }
}

/// The stage, its one number, and the payment, as the block card writes them.
private struct WordsColumn: View {
    let words: Words
    var detailFont: Font = .subheadline

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(words.title)
                .font(.headline)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .contentTransition(.opacity)
            Text(words.key)
                .font(.subheadline.weight(.medium))
                .monospacedDigit()
                .foregroundStyle(words.keyIsCaution ? AnyShapeStyle(Color.orange) : AnyShapeStyle(.secondary))
                .lineLimit(1)
                // "2 of 6" rolls to "3 of 6", as the balance rolls.
                .contentTransition(.numericText(value: Double(words.confirmations)))
            Text(words.detail)
                .font(detailFont)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .lineLimit(2)
                .padding(.top, 6)
                .contentTransition(.opacity)
        }
        .animation(.easeInOut(duration: 0.2), value: words.title)
    }
}

/// The Lock Screen: the vault's grid with the count in it, beside the words.
/// On the system's own material: felt draws no glass of its own.
private struct LockScreenView: View {
    let words: Words

    var body: some View {
        HStack(spacing: 18) {
            CountGrid(face: .vault, confirmations: words.confirmations, fill: words.fill, pitch: 11)
            WordsColumn(words: words)
            Spacer(minLength: 0)
        }
        .padding(16)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(words.spoken)
    }
}

/// Beside the camera, opposite felt's f: the count's digit in a three by
/// five face as tall as "of 6", so "2 of 6" reads as one line. While it
/// waits, only when it is due.
private struct CompactCount: View {
    let words: Words

    var body: some View {
        HStack(spacing: 5) {
            if words.confirmations > 0 {
                CountGrid(face: .three, confirmations: words.confirmations, fill: 0, pitch: 2.5)
                    .transition(.opacity)
                Text("of \(PaymentActivityAttributes.goal)")
            } else {
                Text(words.waiting)
                    .foregroundStyle(words.keyIsCaution ? AnyShapeStyle(Color.orange) : AnyShapeStyle(.secondary))
            }
        }
        .font(.system(size: 15, weight: .semibold))
        .monospacedDigit()
        .foregroundStyle(.secondary)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(words.confirmations > 0 ? "\(words.confirmations) of \(PaymentActivityAttributes.goal)" : words.waiting)
    }
}
