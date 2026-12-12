import SwiftUI

/// The vault with nothing in it: the open padlock grid, a title and one line,
/// what to know behind Details for nerds, and the way in.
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
        /// Bitcoin is on its way to the wallet: nothing to do but wait.
        case waiting(note: String)
        /// The wallet's records have not been read yet: nothing is offered.
        case unknown
    }

    var way: Way = .moveIn
    /// Espresso's public list of vault spends, where it applies.
    var publicListURL: URL?
    /// True before the first mainnet move into the vault on this wallet.
    var requiresDisclaimer = false
    var onAcceptDisclaimer: () -> Void = {}
    let onMoveIn: () -> Void
    var onReceive: () -> Void = {}

    /// The shortfall the sheet shows, as it was when Move bitcoin in was tapped.
    @State private var shortfall: VaultShortfall?
    /// First-use mainnet disclaimer sheet shown before continuing to Send.
    @State private var showsDisclaimer = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                // The same sizes and type as `NativeEmptyState` at full screen,
                // so this and the Wallet tab's empty state are one family.
                VStack(spacing: 12) {
                    // The vault's padlock grid, open: the same 79 cells close
                    // into the guarding grid once bitcoin is in and protected.
                    PadlockGrid(open: true)
                        .frame(width: 115, height: 115)
                        .frame(width: 140, height: 140)
                        .accessibilityHidden(true)
                    VStack(spacing: 4) {
                        Text("Nothing in the Vault")
                            .font(.title2.weight(.semibold))
                            .multilineTextAlignment(.center)
                            .accessibilityAddTraits(.isHeader)
                        Text("Bitcoin here is locked by hashes, not by a signature a quantum computer could forge. It moves in, and back out, all at once.")
                            .font(.body)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(.horizontal, 8)
                .padding(.top, 20)
                .frame(maxWidth: .infinity)

                NerdDetails {
                    SectionHeader(title: "What to know")
                        .padding(.top, 32)
                        .padding(.bottom, 18)
                    VaultFactList(facts: VaultFact.beforeFirstUse)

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
                    Button("Move bitcoin in") {
                        if requiresDisclaimer {
                            showsDisclaimer = true
                        } else {
                            onMoveIn()
                        }
                    }
                        .flatSheetSecondaryButton()
                        .opaqueInBar()
                        .accessibilityIdentifier("vault-move-in")
                case .notEnough(let short):
                    Button("Move bitcoin in") { shortfall = short }
                        .flatSheetSecondaryButton()
                        .opaqueInBar()
                        .accessibilityIdentifier("vault-move-in")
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
        .backdropSheet(isPresented: $showsDisclaimer) {
            VaultDisclaimerSheet {
                onAcceptDisclaimer()
                onMoveIn()
            }
        }
        // State changed while a sheet was up: dismiss whichever no longer applies.
        .onChange(of: way) { _, newWay in
            if case .notEnough = newWay { } else { shortfall = nil }
            if case .moveIn = newWay { } else { showsDisclaimer = false }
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
