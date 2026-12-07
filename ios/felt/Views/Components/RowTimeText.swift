import SwiftUI

/// Row metadata subtitle that drops its trailing clock time (e.g. "Yesterday
/// 10:42 PM" → "Yesterday") when a long amount squeezes the title column, so a
/// date is never cut in the middle of a word.
struct RowTimeText: View {
    let full: String
    let short: String

    var body: some View {
        if full == short {
            label(full)
        } else {
            ViewThatFits(in: .horizontal) {
                label(full)
                    .fixedSize(horizontal: true, vertical: false)
                label(short)
            }
        }
    }

    private func label(_ text: String) -> some View {
        Text(text)
            .lineLimit(1)
            .cashuText(.metadata)
            .foregroundStyle(.secondary)
    }
}
