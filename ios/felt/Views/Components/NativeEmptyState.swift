import SwiftUI

// MARK: - Artwork

/// The illustrations empty states wear: small objects in liquid chrome with
/// roses wrapped round them, drawn in the app icon's look by `dev/artwork`.
enum Artwork: String {
    /// The crystal ball. Nothing to see in it yet.
    case ball = "ArtworkBall"
    case hourglass = "ArtworkHourglass"
    case magnifier = "ArtworkMagnifier"
    /// An empty flower pot. Nothing here.
    case pot = "ArtworkPot"
    /// A padlock. The quantum vault.
    case padlock = "ArtworkPadlock"
}

// MARK: - Native Empty State

struct NativeEmptyState: View {
    enum Style {
        case fullScreen
        case section
        case compact

        var iconSize: CGFloat {
            switch self {
            case .fullScreen: return 56
            case .section: return 42
            case .compact: return 30
            }
        }

        /// An illustration needs more room than a glyph to read as an object.
        var artworkSize: CGFloat {
            switch self {
            case .fullScreen: return 140
            case .section: return 104
            case .compact: return 72
            }
        }

        var titleFont: Font {
            switch self {
            case .fullScreen: return .title2.weight(.semibold)
            case .section: return .headline.weight(.semibold)
            case .compact: return .subheadline.weight(.semibold)
            }
        }

        var descriptionFont: Font {
            switch self {
            case .fullScreen: return .body
            case .section, .compact: return .subheadline
            }
        }

        var spacing: CGFloat {
            switch self {
            case .fullScreen: return 12
            case .section: return 10
            case .compact: return 8
            }
        }

        var verticalPadding: CGFloat {
            switch self {
            case .fullScreen: return 0
            case .section: return 32
            case .compact: return 24
            }
        }

        var maxHeight: CGFloat? {
            switch self {
            case .fullScreen: return .infinity
            case .section, .compact: return nil
            }
        }
    }

    let title: String
    let systemImage: String
    /// Shown in the glyph's place when set.
    var artwork: Artwork? = nil
    var description: String?
    var style: Style = .fullScreen
    // Optional text-only capsule CTA grouped inside the centered cluster. Both
    // nil by default, so icon+title+description call sites are unaffected.
    var actionTitle: String? = nil
    var action: (() -> Void)? = nil

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isPresented = false
    @State private var symbolTrigger = false

    private var allowsEntranceMotion: Bool {
        switch style {
        case .fullScreen: return false
        case .section, .compact: return true
        }
    }

    var body: some View {
        VStack(spacing: style.spacing) {
            VStack(spacing: style.spacing) {
                animatedIcon

                VStack(spacing: 4) {
                    Text(title)
                        .font(style.titleFont)
                        .multilineTextAlignment(.center)

                    if let description {
                        Text(description)
                            .font(style.descriptionFont)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            // Combine only the glyph + copy; the CTA below stays a separate,
            // activatable accessibility element.
            .accessibilityElement(children: .combine)

            if let actionTitle, let action {
                Button(actionTitle, action: action)
                    .capsuleButton()
                    .padding(.top, 8)
            }
        }
        .padding(.horizontal, 32)
        .padding(.vertical, style.verticalPadding)
        .opacity(!allowsEntranceMotion || isPresented ? 1 : 0)
        .scaleEffect(
            reduceMotion || !allowsEntranceMotion ? 1 : (isPresented ? 1 : 0.96)
        )
        .offset(
            y: reduceMotion || !allowsEntranceMotion ? 0 : (isPresented ? 0 : 8)
        )
        .animation(
            allowsEntranceMotion ? .spring(response: 0.36, dampingFraction: 0.82) : nil,
            value: isPresented
        )
        // Centering frame lives OUTSIDE the .animation scope: on a fresh mount
        // (e.g. the History tab remounting) the spring must not interpolate this
        // full-screen frame's origin, or the whole block flies in from the
        // top-left corner while layout settles. Only the content fades/rises.
        .frame(maxWidth: .infinity, maxHeight: style.maxHeight)
        .task {
            isPresented = true
            // Full-tab empty states remount during ordinary navigation. Keep
            // those still; reserve the one-shot entrance for rarer section
            // and compact states caused by an explicit user action.
            guard allowsEntranceMotion, !reduceMotion else { return }
            symbolTrigger.toggle()
        }
    }

    @ViewBuilder
    private var animatedIcon: some View {
        if let artwork {
            // Decoration: the title says what the picture shows.
            Image(artwork.rawValue)
                .resizable()
                .interpolation(.high)
                .scaledToFit()
                .frame(width: style.artworkSize, height: style.artworkSize)
                .accessibilityHidden(true)
        } else {
            symbolIcon
        }
    }

    @ViewBuilder
    private var symbolIcon: some View {
        let icon = Image(systemName: systemImage)
            .font(.system(size: style.iconSize, weight: .semibold))
            .symbolRenderingMode(.hierarchical)
            .foregroundStyle(.secondary)
            .opacity(0.62)

        if #available(iOS 17.0, macOS 14.0, *) {
            icon.symbolEffect(.bounce, value: symbolTrigger)
        } else {
            icon
        }
    }
}
