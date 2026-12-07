import SwiftUI

/// The vault with nothing in it: the app's empty state (a chrome object, a
/// title, one line), then what to know, and the way in.
struct VaultIntroView: View {
    /// What the wallet can do about the vault right now. The button always
    /// does something: it is never shown switched off. Only moving in is the
    /// screen's main action; receiving is offered quietly, since it belongs
    /// to the wallet and has its own tab.
    enum Way: Equatable {
        /// The wallet holds enough: move some in.
        case moveIn
        /// The wallet holds too little: receive bitcoin first. The button
        /// stands alone: a line above it would sit over the facts as they
        /// scroll under the bar.
        case receive
        /// Bitcoin is on its way to the wallet: nothing to do but wait.
        case waiting(note: String)
        /// The wallet's records have not been read yet: nothing is offered.
        case unknown
    }

    var way: Way = .moveIn
    /// Espresso's public list of vault spends, where it applies.
    var publicListURL: URL?
    let onMoveIn: () -> Void
    var onReceive: () -> Void = {}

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

                SectionHeader(title: "What to know")
                    .padding(.top, 36)
                    .padding(.bottom, 18)
                VaultFactList(facts: VaultFact.beforeFirstUse)

                if let publicListURL {
                    VaultPublicList(url: publicListURL, note: VaultExplainer.publicListNote(for: nil))
                        .padding(.top, 32)
                        .padding(.horizontal, -4)
                }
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
