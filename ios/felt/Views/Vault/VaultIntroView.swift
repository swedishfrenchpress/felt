import SwiftUI
import VaultKit

/// The vault with nothing in it: the padlock grid, a title, the Pair strength
/// chooser (Level 72 vs Level 80), what to know, and the way in.
struct VaultIntroView: View {
    /// What the wallet can do about the vault right now. The button always
    /// does something: it is never shown switched off. Moving in is the
    /// screen's one action, so it is offered whatever the wallet holds.
    enum Way: Equatable {
        /// The wallet holds enough: move some in.
        case moveIn
        /// The wallet holds too little. Move bitcoin in is still there, and
        /// opens a sheet that says the least the vault takes, what the wallet
        /// holds and what is still needed, with Receive bitcoin as its button.
        case notEnough(VaultShortfall)
        /// The wallet holds too little, with nothing more to say: receive
        /// bitcoin first. The Liquid SHRINCS vault's screen uses it.
        case receive
        /// Bitcoin is on its way to the wallet: nothing to do but wait.
        case waiting(note: String)
        /// The wallet's records have not been read yet: nothing is offered.
        case unknown
    }

    var way: Way = .moveIn
    /// The security level chosen for the next empty vault.
    var selectedLevel: VaultLevel = .level72
    /// Espresso's public list of vault spends, where it applies.
    var publicListURL: URL?
    var onSelectLevel: (VaultLevel) -> Void = { _ in }
    let onMoveIn: () -> Void
    var onReceive: () -> Void = {}

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// The shortfall the sheet shows, as it was when Move bitcoin in was tapped.
    @State private var shortfall: VaultShortfall?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                // The same sizes and type as `NativeEmptyState` at full screen,
                // so this and the Wallet tab's empty state are one family.
                VStack(spacing: 12) {
                    // The vault's padlock grid, open: the same 79 cells close
                    // into the guarding grid once bitcoin is in and protected.
                    PadlockGrid(open: true, lock: selectedLevel == .level80 ? 0.78 : 0.55)
                        .frame(width: 115, height: 115)
                        .frame(width: 140, height: 140)
                        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: selectedLevel)
                        .accessibilityHidden(true)
                    // The title alone: the level tiles and the facts under
                    // them say what the vault is.
                    Text("Nothing in the Vault")
                        .font(.title2.weight(.semibold))
                        .multilineTextAlignment(.center)
                        .accessibilityAddTraits(.isHeader)
                }
                .padding(.horizontal, 8)
                .padding(.top, 20)
                .frame(maxWidth: .infinity)

                VaultLevelPairPicker(selectedLevel: selectedLevel, onSelect: onSelectLevel)
                    .padding(.top, 24)

                NerdDetails {
                    SectionHeader(title: "What to know")
                        .padding(.top, 32)
                        .padding(.bottom, 18)
                    VaultIntroFactList(selectedLevel: selectedLevel)

                    if let publicListURL {
                        VaultPublicList(url: publicListURL, note: VaultExplainer.publicListNote(for: nil))
                            .padding(.top, 32)
                            .padding(.horizontal, -4)
                    }
                }
                .padding(.top, 28)
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 24)
            .frame(maxWidth: 560, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .scrollBounceBehavior(.basedOnSize)
        // Named before the button is added: on the whole screen it would
        // replace the button's own identifier.
        .accessibilityIdentifier("vault-intro")
        .softBottomBar {
            VStack(spacing: 12) {
                switch way {
                case .moveIn:
                    Button("Move bitcoin in", action: onMoveIn)
                        .flatSheetSecondaryButton()
                        .opaqueInBar()
                        .accessibilityIdentifier("vault-move-in")
                case .notEnough(let short):
                    Button("Move bitcoin in") { shortfall = short }
                        .flatSheetSecondaryButton()
                        .opaqueInBar()
                        .accessibilityIdentifier("vault-move-in")
                case .receive:
                    Button("Receive bitcoin", action: onReceive)
                        .flatSheetSecondaryButton()
                        .opaqueInBar()
                        .accessibilityIdentifier("vault-receive")
                case .waiting(let note):
                    HStack(spacing: 8) {
                        ProgressView().controlSize(.small)
                        self.note(note)
                    }
                    .padding(.vertical, 18)
                case .unknown:
                    EmptyView()
                }
            }
            .frame(maxWidth: .infinity)
            // Where the Receive and Send tabs put theirs: the page's own
            // inset at the sides, 16 points above the bottom.
            .padding(.horizontal)
            .padding(.top, 8)
            .padding(.bottom, 16)
        }
        .navigationBarTitleDisplayMode(.inline)
        .backdropSheet(item: $shortfall) { short in
            VaultShortfallSheet(shortfall: short, onReceive: onReceive)
        }
        // Enough arrived while the sheet was up: it has nothing left to say.
        .onChange(of: way) { _, newWay in
            if case .notEnough = newWay { return }
            shortfall = nil
        }
        .bottomSheetBackdropHost()
    }

    private func note(_ text: String) -> some View {
        Text(text)
            .cashuText(.metadata)
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityIdentifier("vault-note")
    }
}

/// Pair strength selector: two borderless quiet tiles showing the 1-vs-256
/// work scale in felt's rounded-cell grammar, with inverted-ink level pills.
private struct VaultLevelPairPicker: View {
    let selectedLevel: VaultLevel
    let onSelect: (VaultLevel) -> Void

    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Group {
                if typeSize >= .xxxLarge {
                    VStack(spacing: 10) { tiles }
                } else {
                    HStack(alignment: .top, spacing: 10) { tiles }
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: selectedLevel)

            Text("Same network fee either way. The level is locked once funded.")
                .cashuText(.caption)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 2)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("vault-level-picker")
    }

    @ViewBuilder
    private var tiles: some View {
        VaultLevelTile(
            level: .level72,
            time: "Seconds",
            subtitle: "Lighter, 1 in 2⁷²",
            litSquares: 1,
            isSelected: selectedLevel == .level72,
            onTap: { pick(.level72) }
        )
        VaultLevelTile(
            level: .level80,
            time: "Minutes",
            subtitle: "Espresso's, 1 in 2⁸⁰",
            litSquares: 256,
            isSelected: selectedLevel == .level80,
            onTap: { pick(.level80) }
        )
    }

    private func pick(_ level: VaultLevel) {
        guard level != selectedLevel else { return }
        HapticFeedback.selection()
        onSelect(level)
    }
}

private struct VaultLevelTile: View {
    let level: VaultLevel
    let time: String
    let subtitle: String
    let litSquares: Int
    let isSelected: Bool
    let onTap: () -> Void

    @Environment(\.feltTheme) private var theme

    var body: some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .top) {
                    VaultWorkBlockGrid(litSquares: litSquares)
                        .frame(width: 64, height: 64)
                        .accessibilityHidden(true)
                    Spacer(minLength: 8)
                    ZStack {
                        Text("\(level.rawValue)")
                            .foregroundStyle(.secondary)
                            .opacity(isSelected ? 0 : 1)
                        Text("\(level.rawValue)")
                            .foregroundStyle(Color(.systemBackground))
                            .opacity(isSelected ? 1 : 0)
                    }
                    .font(.caption.weight(.semibold))
                    .monospacedDigit()
                    .lineLimit(1)
                    .fixedSize()
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(
                        isSelected ? Color.primary : Color(.secondarySystemFill),
                        in: Capsule()
                    )
                }
                .padding(.bottom, 13)

                Text(time)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(.primary)
                    .fixedSize(horizontal: false, vertical: true)
                Text(subtitle)
                    .cashuText(.caption)
                    .foregroundStyle(.secondary)
                    .monospacedDigit()
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 2)
            }
            .padding(14)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .background(
                Color(.secondarySystemFill).opacity(isSelected ? 0.9 : 0.48),
                in: RoundedRectangle(cornerRadius: 16, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .strokeBorder(Color.primary.opacity(isSelected ? 0.14 : 0), lineWidth: 1)
            )
            .opacity(isSelected ? 1 : 0.72)
            .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(PressableButtonStyle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Level \(level.rawValue), \(time) to open, \(subtitle)")
        .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : [.isButton])
        .accessibilityIdentifier("vault-level-\(level.rawValue)")
    }
}

/// 16×16 grid of felt's rounded cells: 1 cell lit for level 72, all 256 lit for level 80.
private struct VaultWorkBlockGrid: View {
    let litSquares: Int
    @Environment(\.feltTheme) private var theme

    var body: some View {
        Canvas { canvas, area in
            let cols = 16
            let pitch = min(area.width, area.height) / CGFloat(cols)
            let cell = pitch * 0.64
            let originX = (area.width - pitch * CGFloat(cols)) / 2
            let originY = (area.height - pitch * CGFloat(cols)) / 2
            let unitCell = theme.cell(in: CGRect(x: -cell / 2, y: -cell / 2, width: cell, height: cell))

            for index in 0..<256 {
                let row = index / cols
                let col = index % cols
                let isLit = index < litSquares
                let cx = originX + (CGFloat(col) + 0.5) * pitch
                let cy = originY + (CGFloat(row) + 0.5) * pitch
                let opacity = isLit ? (litSquares == 1 ? 0.96 : 0.84) : 0.14
                // Make the single lit cell in level 72 clearly legible at 64 pt.
                if litSquares == 1 && index == 0 {
                    let rect = CGRect(x: cx - cell / 2, y: cy - cell / 2, width: cell, height: cell)
                        .insetBy(dx: -0.6, dy: -0.6)
                    canvas.fill(theme.cell(in: rect), with: .color(.primary.opacity(opacity)))
                } else {
                    var cellCanvas = canvas
                    cellCanvas.translateBy(x: cx, y: cy)
                    cellCanvas.fill(unitCell, with: .color(.primary.opacity(opacity)))
                }
            }
        }
    }
}
