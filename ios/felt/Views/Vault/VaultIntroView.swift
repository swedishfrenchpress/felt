import SwiftUI

/// The vault before its first use: what it is, what to know, and the way in.
struct VaultIntroView: View {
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
            Button("Move bitcoin in", action: onMoveIn)
                .glassButton(prominent: true)
                .padding(.horizontal, 24)
                .padding(.bottom, 8)
                .accessibilityIdentifier("vault-move-in")
        }
        .navigationBarTitleDisplayMode(.inline)
    }
}
