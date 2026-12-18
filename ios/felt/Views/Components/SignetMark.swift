import SwiftUI

extension EnvironmentValues {
    /// The network the wallet is on, set once at the app's root so every
    /// screen and sheet can show the Signet mark without reaching for the
    /// wallet itself.
    @Entry var walletNetwork: BitcoinNetwork = .bitcoin
}

/// The mark that says the wallet is on a public signet, whose coins are worth
/// nothing: one rounded cell in Signet's colour and the network's name.
/// SHRINCSnet is a signet too, so it wears the same cell with its own name. It stays in the top bar of
/// every screen while the wallet is on Signet, as the title of the wallet's
/// home screen and under the title everywhere else. On Bitcoin nothing shows.
struct SignetMark: View {
    enum Size {
        /// The home screen, where the mark is the title.
        case title
        /// Under another screen's title.
        case subtitle
        /// Under a large title.
        case largeSubtitle
    }

    /// Bitcoin Core's colour for Signet: its orange icon turned 35° round the
    /// colour wheel, a yellow-green. Orange is Bitcoin's own colour, so a test
    /// network must not use it. It is the one colour felt takes from outside
    /// the system palette (DESIGN.md, The Signet Colour Exception).
    static let color = Color(red: 220 / 255, green: 247 / 255, blue: 41 / 255)

    /// SHRINCSnet's own colour, a cyan blue, so the two test networks are
    /// never mistaken for each other: yellow-green is Signet's alone.
    static let shrincsnetColor = Color(red: 33 / 255, green: 184 / 255, blue: 242 / 255)

    /// The cell's colour on a network.
    static func color(for network: BitcoinNetwork) -> Color {
        network == .shrincsnet ? shrincsnetColor : color
    }

    var size: Size = .subtitle
    var network: BitcoinNetwork = .signet

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        HStack(spacing: size == .subtitle ? 5 : 7) {
            RoundedRectangle(cornerRadius: cellSide * 0.28, style: .continuous)
                .fill(Self.color(for: network))
                .frame(width: cellSide, height: cellSide)
            Text(network.displayName)
                .foregroundStyle(Self.wordColor(colorScheme, network: network))
        }
        .font(font)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(network.displayName) network, test coins")
    }

    private var font: Font {
        switch size {
        case .title: .headline
        case .subtitle: .caption.weight(.medium)
        case .largeSubtitle: .subheadline.weight(.medium)
        }
    }

    private var cellSide: CGFloat {
        switch size {
        case .title: 9
        case .subtitle: 7
        case .largeSubtitle: 8
        }
    }

    /// The yellow-green is too faint to read as text on white, so in light
    /// mode the word is the label's ink and only the cell carries the colour.
    /// SHRINCSnet's cyan blue follows the same rule, for one behaviour.
    static func wordColor(_ scheme: ColorScheme, network: BitcoinNetwork = .signet) -> Color {
        scheme == .dark ? color(for: network) : .primary
    }
}

extension View {
    /// The screen's navigation title, with the Signet mark under it while the
    /// wallet is on Signet. Use it in place of `navigationTitle(_:)`.
    func screenTitle(_ title: String) -> some View {
        modifier(ScreenTitleModifier(title: title))
    }
}

private struct ScreenTitleModifier: ViewModifier {
    let title: String

    @Environment(\.walletNetwork) private var network

    func body(content: Content) -> some View {
        // Keep the network check inside `.toolbar` rather than branching
        // around `content`: switching branches tears down and recreates the
        // wrapped screen (resetting a ScrollView's offset behind a sheet).
        if #available(iOS 26, *) {
            // The system's own subtitle slots: under a centred title, and
            // under a large title, moving into the bar on scroll. A text
            // subtitle would lose the cell and its colour, so the mark
            // goes in as a view.
            content
                .navigationTitle(title)
                .toolbar {
                    if network.isSignet {
                        ToolbarItem(placement: .subtitle) { SignetMark(network: network) }
                            .withoutSharedBackground()
                        ToolbarItem(placement: .largeSubtitle) {
                            SignetMark(size: .largeSubtitle, network: network)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .withoutSharedBackground()
                    }
                }
        } else {
            content
                .navigationTitle(title)
                .toolbar {
                    if network.isSignet {
                        ToolbarItem(placement: .principal) {
                            VStack(spacing: 1) {
                                Text(title).font(.headline)
                                SignetMark(network: network)
                            }
                            .accessibilityElement(children: .combine)
                        }
                        .withoutSharedBackground()
                    }
                }
        }
    }
}
