import SwiftUI

extension View {
    /// For a quiet button in a bar that content scrolls behind: the button's
    /// own fill is see-through, so it gets the page's colour underneath and
    /// the words behind never show through its label.
    func opaqueInBar() -> some View {
        background(Color(.systemBackground), in: Capsule())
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
