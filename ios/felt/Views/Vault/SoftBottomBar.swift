import SwiftUI

extension View {
    /// For a quiet button in a bar that content scrolls behind: the button's
    /// own fill is see-through, so it gets the page's colour underneath and
    /// the words behind never show through its label.
    func opaqueInBar() -> some View {
        background(Color(.systemBackground), in: Capsule())
    }

    /// The same for words in such a bar, such as a notice over the button:
    /// the page's colour behind them, a little past their edges, so the
    /// explanation scrolling underneath never reads through them.
    func opaqueTextInBar() -> some View {
        padding(.vertical, 6)
            .padding(.horizontal, 8)
            .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    /// Pins a bar under a scroll view the way the payment screens do: on iOS
    /// 26 the content runs on behind the bar under the system's own soft
    /// scroll edge, so what is below can be seen to be there. Before iOS 26
    /// the bar sits in the safe area and the content stops above it.
    @ViewBuilder
    func softBottomBar<Bar: View>(@ViewBuilder _ bar: () -> Bar) -> some View {
        if #available(iOS 26, *) {
            scrollEdgeEffectStyle(.soft, for: .bottom)
                .safeAreaBar(edge: .bottom, spacing: 0) { bar() }
        } else {
            safeAreaInset(edge: .bottom, spacing: 0) { bar() }
        }
    }
}
