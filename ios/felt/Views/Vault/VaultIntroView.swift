import SwiftUI

/// The vault before its first use: what it is, what to know, and the way in.
struct VaultIntroView: View {
    /// What the wallet can do about the vault right now. The button always
    /// does something: it is never shown switched off. Only moving in is the
    /// screen's main action; receiving is offered quietly, since it belongs
    /// to the wallet and has its own tab.
    enum Way: Equatable {
        /// The wallet holds enough: move some in.
        case moveIn
        /// The wallet holds too little: receive bitcoin first.
        case receive(note: String)
        /// Bitcoin is on its way to the wallet: nothing to do but wait.
        case waiting(note: String)
    }

    var way: Way = .moveIn
    let onMoveIn: () -> Void
    var onReceive: () -> Void = {}

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                VaultMark(size: 60)
                    .padding(.top, 12)

                Text("Quantum vault")
                    .cashuText(.title)
                    .padding(.top, 20)
                    .accessibilityAddTraits(.isHeader)

                Text("Bitcoin in the vault is locked by hashes, not by a signature a quantum computer could forge. It moves in, and back out, all at once.")
                    .cashuText(.body)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 8)

                VaultFactList(facts: VaultFact.beforeFirstUse)
                    .padding(.top, 30)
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
                case .receive(let note):
                    self.note(note)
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
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 24)
            .padding(.top, 8)
            .padding(.bottom, 8)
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
