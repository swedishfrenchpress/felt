import SwiftUI

/// The vault before its first use: what it is, what to know, and the way in.
struct VaultIntroView: View {
    /// What the wallet has to hold first, when it does not hold enough to
    /// move anything in. `nil` when it does.
    var needs: String?
    let onMoveIn: () -> Void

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
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 12) {
                if let needs {
                    Text(needs)
                        .cashuText(.metadata)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier("vault-needs")
                }
                Button("Move bitcoin in", action: onMoveIn)
                    .glassButton(prominent: true)
                    .disabled(needs != nil)
                    .accessibilityIdentifier("vault-move-in")
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 8)
        }
        .navigationBarTitleDisplayMode(.inline)
    }
}
