import SwiftUI

/// Settings, Theme: how the app draws its pictures, and its appearance. Both
/// themes are shown directly as live block-strip specimens, without repeating
/// the app icons (the home screen icon is chosen separately in Settings, App
/// Icon). The selected specimen carries an inverted-ink ring and a quiet fill,
/// and plays a payment landing in place when chosen.
struct ThemeSettingsView: View {
    @ObservedObject private var settings = SettingsManager.shared
    @State private var selectionGeneration = 0

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                VStack(spacing: 12) {
                    ForEach(AppTheme.allCases) { theme in
                        ThemeSpecimenCard(
                            theme: theme,
                            selected: settings.theme == theme,
                            selectionGeneration: selectionGeneration,
                            action: { choose(theme) }
                        )
                    }
                }
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier("theme-preview")
                .padding(.top, 14)
                .padding(.bottom, 18)

                appearanceSection
                    .padding(.bottom, 32)
            }
            .padding(.horizontal)
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        }
        .screenTitle("Theme")
        .bareBackButton()
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityIdentifier("theme-screen")
    }

    /// System, Light, and Dark as three side-by-side tonal swatch tiles, ringed
    /// outside in inverted ink when active to echo App Icon and the theme cards.
    private var appearanceSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Appearance")
                .font(.footnote.weight(.medium))
                .foregroundStyle(.secondary)
                .padding(.leading, 4)

            HStack(spacing: 12) {
                ForEach(AppAppearance.allCases) { appearance in
                    AppearanceSwatchTile(
                        appearance: appearance,
                        selected: settings.appearance == appearance,
                        action: { choose(appearance) }
                    )
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("theme-appearance")
        }
        .padding(.top, 2)
    }

    private func choose(_ theme: AppTheme) {
        guard theme != settings.theme else { return }
        HapticFeedback.selection()
        selectionGeneration += 1
        settings.theme = theme
    }

    private func choose(_ appearance: AppAppearance) {
        guard appearance != settings.appearance else { return }
        HapticFeedback.selection()
        settings.appearance = appearance
    }
}

/// One theme rendered as a selectable specimen: its name, summary, a live
/// four-block strip drawn in that theme, and an inverted-ink border when
/// active. Selecting it replays the payment landing in place.
private struct ThemeSpecimenCard: View {
    let theme: AppTheme
    let selected: Bool
    let selectionGeneration: Int
    let action: () -> Void

    @State private var landedGeneration: Int?
    @State private var opened = Date()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let newest: UInt32 = 978_925
    /// Long enough after the page or selection arrives for the eye to find the
    /// waiting block before it lands.
    private static let landDelay: Duration = .milliseconds(700)
    private static let cornerRadius: CGFloat = 20

    private var selectionAnimation: Animation {
        reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: Self.cornerRadius, style: .continuous)
        let isLanded = !selected || landedGeneration == selectionGeneration
        let stripKey = selected ? selectionGeneration : -1

        Button(action: action) {
            VStack(alignment: .leading, spacing: 14) {
                header
                BlockConfirmationCard(
                    story: .payment(payment(landed: isLanded)),
                    blocks: blocks(landed: isLanded),
                    compact: true,
                    showsStatus: false
                )
                .id(stripKey)
                .environment(\.feltTheme, theme)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background {
                shape.fill(.quaternary)
                    .opacity(selected ? 1 : 0)
            }
            .overlay {
                ZStack {
                    shape.strokeBorder(Color(.separator), lineWidth: 1)
                    shape.strokeBorder(Color.primary, lineWidth: 2)
                        .opacity(selected ? 1 : 0)
                }
            }
            .opacity(selected ? 1 : 0.72)
            .animation(selectionAnimation, value: selected)
            .contentShape(shape)
        }
        .buttonStyle(PressableButtonStyle())
        .task(id: stripKey) {
            guard selected else { return }
            let targetGeneration = selectionGeneration
            try? await Task.sleep(for: Self.landDelay)
            guard !Task.isCancelled else { return }
            landedGeneration = targetGeneration
        }
        .accessibilityLabel("\(theme.title). \(theme.summary)")
        .accessibilityAddTraits(selected ? [.isSelected] : [])
        .accessibilityIdentifier("theme-\(theme.rawValue)")
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(theme.title)
                .font(.body.weight(.semibold))
                .foregroundStyle(.primary)
            Text(theme.summary)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 2)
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

/// One appearance option rendered as a tonal swatch tile with an external
/// inverted-ink ring when active and its label underneath.
private struct AppearanceSwatchTile: View {
    let appearance: AppAppearance
    let selected: Bool
    let action: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let tileHeight: CGFloat = 62
    private static let tileRadius: CGFloat = 15
    private static let ringGap: CGFloat = 4

    private var selectionAnimation: Animation {
        reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip
    }

    var body: some View {
        let tileShape = RoundedRectangle(cornerRadius: Self.tileRadius, style: .continuous)
        let ringShape = RoundedRectangle(cornerRadius: Self.tileRadius + Self.ringGap, style: .continuous)

        Button(action: action) {
            VStack(spacing: 7) {
                swatchFace
                    .frame(maxWidth: .infinity)
                    .frame(height: Self.tileHeight)
                    .clipShape(tileShape)
                    .overlay {
                        tileShape.strokeBorder(
                            Color.primary.opacity(colorScheme == .dark ? 0.24 : 0.16),
                            lineWidth: 1
                        )
                    }
                    .padding(Self.ringGap)
                    .overlay {
                        ringShape.strokeBorder(Color.primary, lineWidth: 2)
                            .opacity(selected ? 1 : 0)
                            .animation(selectionAnimation, value: selected)
                    }
                    .accessibilityHidden(true)

                Text(appearance.title)
                    .font(.footnote.weight(selected ? .semibold : .regular))
                    .foregroundStyle(selected ? .primary : .secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(PressableButtonStyle(enabled: !selected))
        .accessibilityLabel(appearance.title)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
    }

    @ViewBuilder
    private var swatchFace: some View {
        switch appearance {
        case .light:
            AppearanceGridSurface(dark: false)
        case .dark:
            AppearanceGridSurface(dark: true)
        case .system:
            ZStack {
                AppearanceGridSurface(dark: false)
                AppearanceGridSurface(dark: true)
                    .clipShape(DiagonalHalf())
            }
        }
    }
}

/// Pure light or dark surface carrying a 3x3 grid of felt's rounded cells,
/// with the center cell drawn in solid inverted ink.
private struct AppearanceGridSurface: View {
    let dark: Bool

    private static let cellSize: CGFloat = 8
    private static let cellSpacing: CGFloat = 3.5
    private static let cellRadius: CGFloat = 2.24

    var body: some View {
        let surface = dark ? Color.black : Color.white
        let ink = dark ? Color.white : Color.black
        let outerOpacity = dark ? 0.18 : 0.11

        ZStack {
            surface
            VStack(spacing: Self.cellSpacing) {
                ForEach(0..<3, id: \.self) { row in
                    HStack(spacing: Self.cellSpacing) {
                        ForEach(0..<3, id: \.self) { column in
                            let isCenter = row == 1 && column == 1
                            RoundedRectangle(cornerRadius: Self.cellRadius, style: .continuous)
                                .fill(isCenter ? ink : ink.opacity(outerOpacity))
                                .frame(width: Self.cellSize, height: Self.cellSize)
                        }
                    }
                }
            }
        }
    }
}

/// Lower-right triangle splitting a swatch cleanly along its diagonal.
struct DiagonalHalf: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.maxX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.closeSubpath()
        return path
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
    /// Overrides the surface, `f`, and grid when an icon fixes its own palette (Paper, Goth).
    var surface: Color? = nil
    var ink: Color? = nil
    var gridInk: Color? = nil
    var gridOpacity: Double? = nil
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
            canvas.fill(Path(CGRect(x: 0, y: 0, width: 1024, height: 1024)), with: .color(surface ?? (dark ? .black : .white)))
            var cells = Path()
            for row in 0..<9 {
                for column in 0..<9 {
                    let rect = CGRect(x: 141.3 + 86 * CGFloat(column), y: 141.3 + 86 * CGFloat(row), width: 53.3, height: 53.3)
                    cells.addPath(theme == .tulip ? Tulip.cell(in: rect) : Path(roundedRect: rect, cornerRadius: 14.9))
                }
            }
            canvas.fill(cells, with: .color((gridInk ?? (dark ? Color.white : .black)).opacity(gridOpacity ?? (dark ? 0.16 : 0.09))))
            var f = Path()
            for bar in Self.fBars { f.addRoundedRect(in: bar, cornerSize: CGSize(width: 22.2, height: 22.2)) }
            canvas.fill(f, with: .color(ink ?? (theme == .tulip ? Tulip.petal : (dark ? .white : .black))))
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
