import SwiftUI

/// Settings, Theme: how the app draws its pictures, and its appearance. One
/// live preview at the top, a receipt's block card playing a payment landing
/// in the chosen theme, and under it a plain list of the themes, each with
/// its app icon, name and one line. Picking a theme plays the landing again
/// in the new one and changes the home screen icon, which iOS confirms with
/// an alert of its own. The user picked this layout (Specimen) from three
/// prototyped side by side (DESIGN.md, the Tulip look).
struct ThemeSettingsView: View {
    @ObservedObject private var settings = SettingsManager.shared

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ThemePreview(theme: settings.theme)
                    .padding(.top, 18)
                    .padding(.bottom, 26)

                VStack(spacing: 4) {
                    ForEach(AppTheme.allCases) { theme in
                        themeRow(theme)
                    }
                }

                appearanceRow
                    .padding(.top, 10)

                Text("The app icon changes with the theme.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 4)
                    .padding(.top, 2)
                    .padding(.bottom, 32)
            }
            .padding(.horizontal)
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        }
        .navigationTitle("Theme")
        .bareBackButton()
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityIdentifier("theme-screen")
    }

    private func themeRow(_ theme: AppTheme) -> some View {
        let selected = settings.theme == theme
        return Button {
            choose(theme)
        } label: {
            HStack(spacing: 14) {
                ThemeIconMark(theme: theme)
                    .frame(width: 52, height: 52)
                VStack(alignment: .leading, spacing: 2) {
                    Text(theme.title)
                        .font(.body.weight(.semibold))
                    Text(theme.summary)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 8)
                Image(systemName: "checkmark")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(Color.accentColor)
                    .opacity(selected ? 1 : 0)
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
        .accessibilityIdentifier("theme-\(theme.rawValue)")
    }

    /// Light, dark, or the system's, beside its name; stacked when the words
    /// are too large to share a line.
    private var appearanceRow: some View {
        let picker = Picker("Appearance", selection: $settings.appearance) {
            ForEach(AppAppearance.allCases) { appearance in
                Text(appearance.title).tag(appearance)
            }
        }
        .pickerStyle(.segmented)
        .accessibilityIdentifier("theme-appearance")
        return ViewThatFits(in: .horizontal) {
            HStack(spacing: 16) {
                Text("Appearance").font(.body).fixedSize()
                picker
            }
            VStack(alignment: .leading, spacing: 10) {
                Text("Appearance").font(.body)
                picker
            }
        }
        .padding(.horizontal, 4)
        .padding(.vertical, 14)
    }

    private func choose(_ theme: AppTheme) {
        guard theme != settings.theme else { return }
        HapticFeedback.selection()
        settings.theme = theme
    }
}

/// A receipt's block card in `theme`: a payment of 87,400 sat waits beside
/// the three newest blocks, then lands, as it would on any receipt. It plays
/// once when the page opens and again in each theme picked; the card's own
/// motion does the rest, Reduce Motion included.
private struct ThemePreview: View {
    let theme: AppTheme

    /// The theme whose landing has played; until then the payment waits.
    @State private var landedIn: AppTheme?
    @State private var opened = Date()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let newest: UInt32 = 978_925
    /// Long enough after the page or the theme arrives for the eye to find
    /// the waiting block before it lands.
    private static let landDelay: Duration = .milliseconds(700)

    var body: some View {
        let landed = landedIn == theme
        ZStack {
            BlockConfirmationCard(story: .payment(payment(landed: landed)), blocks: blocks(landed: landed))
                .environment(\.feltTheme, theme)
                .id(theme)
                // The old card's words ("Received") and the new one's
                // ("Pending") would ghost through each other in a plain
                // cross-fade; a 2 pt blur while they pass blends them into one
                // change. Reduce Motion keeps the plain fade.
                .transition(reduceMotion ? .opacity : .modifier(active: BlurFade(hidden: true), identity: BlurFade(hidden: false)))
        }
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: theme)
        .task(id: theme) {
            try? await Task.sleep(for: Self.landDelay)
            guard !Task.isCancelled else { return }
            landedIn = theme
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("A payment landing, drawn in the \(theme.title) theme")
        .accessibilityIdentifier("theme-preview")
    }

    private var landedAt: Date { opened.addingTimeInterval(1) }

    private func payment(landed: Bool) -> BlockConfirmation.Payment {
        BlockConfirmation.Payment(
            isIncoming: true,
            sentAt: opened.addingTimeInterval(-7 * 60),
            expectedWait: 10 * 60,
            confirmedHeight: landed ? Self.newest + 1 : nil,
            confirmedAt: landed ? landedAt : nil,
            amount: 87_400
        )
    }

    private func blocks(landed: Bool) -> [ChainBlock] {
        let chain = [4, 15, 23].enumerated().map { index, minutes in
            ChainBlock(height: Self.newest - UInt32(index), time: opened.addingTimeInterval(-Double(minutes) * 60))
        }
        return landed ? [ChainBlock(height: Self.newest + 1, time: landedAt)] + chain : chain
    }
}

/// Gone: transparent and softened by a 2 pt blur, for a cross-fade between
/// two cards whose words differ. Also the cross-fade between the two halves
/// of a vault trip's receipt.
struct BlurFade: ViewModifier {
    let hidden: Bool

    func body(content: Content) -> some View {
        content
            .opacity(hidden ? 0 : 1)
            .blur(radius: hidden ? 2 : 0)
    }
}

/// The app icon a theme sets, drawn in code at any size: the Squared f, its
/// grid of 79 cells faint behind it (buds and a pink f, for Tulip). Matches
/// `docs/brand/app-icon*.svg`, light and dark.
struct ThemeIconMark: View {
    let theme: AppTheme
    @Environment(\.colorScheme) private var colorScheme

    private static let fBars: [CGRect] = [
        CGRect(x: 386.4, y: 214.4, width: 79.1, height: 595.1),
        CGRect(x: 386.4, y: 214.4, width: 337.1, height: 79.1),
        CGRect(x: 644.4, y: 214.4, width: 79.1, height: 165.1),
        CGRect(x: 300.4, y: 386.4, width: 251.1, height: 79.1),
    ]

    var body: some View {
        let dark = colorScheme == .dark
        Canvas { canvas, size in
            let scale = min(size.width, size.height) / 1024
            canvas.scaleBy(x: scale, y: scale)
            canvas.fill(Path(CGRect(x: 0, y: 0, width: 1024, height: 1024)), with: .color(dark ? .black : .white))
            var cells = Path()
            for row in 0..<9 {
                for column in 0..<9 {
                    let rect = CGRect(x: 141.3 + 86 * CGFloat(column), y: 141.3 + 86 * CGFloat(row), width: 53.3, height: 53.3)
                    cells.addPath(theme == .tulip ? Tulip.cell(in: rect) : Path(roundedRect: rect, cornerRadius: 14.9))
                }
            }
            canvas.fill(cells, with: .color((dark ? Color.white : .black).opacity(dark ? 0.16 : 0.09)))
            var f = Path()
            for bar in Self.fBars { f.addRoundedRect(in: bar, cornerSize: CGSize(width: 22.2, height: 22.2)) }
            canvas.fill(f, with: .color(theme == .tulip ? Tulip.petal : (dark ? .white : .black)))
        }
        .clipShape(IconShape())
        .overlay { IconShape().stroke(Color.primary.opacity(0.12), lineWidth: 0.5) }
        .accessibilityHidden(true)
    }

    /// The home screen's rounded square.
    private struct IconShape: Shape {
        func path(in rect: CGRect) -> Path {
            Path(roundedRect: rect, cornerRadius: min(rect.width, rect.height) * 0.2237, style: .continuous)
        }
    }
}

#Preview {
    NavigationStack {
        ThemeSettingsView()
    }
}
