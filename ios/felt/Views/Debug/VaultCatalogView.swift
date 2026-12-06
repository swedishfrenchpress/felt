import SwiftUI

#if DEBUG
/// The vault's screens with made-up states, for looking at them without a
/// vault: `SHOW_COMPONENT_CATALOG=vault-protected` and its siblings.
enum VaultCatalogPage: String {
    case row = "vault-row"
    case intro = "vault-intro"
    case movingIn = "vault-moving-in"
    case protected = "vault-protected"
    case opening = "vault-opening"
    case movingOut = "vault-moving-out"
    case movedOut = "vault-moved-out"
}

struct VaultCatalogView: View {
    let page: VaultCatalogPage

    private func sample(_ stage: VaultStatus.Stage) -> VaultStatus {
        VaultStatus(
            stage: stage,
            amount: 15_000,
            fee: 2_122,
            address: "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f"
        )
    }

    private func vault(_ stage: VaultStatus.Stage) -> some View {
        VaultView(status: sample(stage), onMoveOut: {}, onCancel: {}, onDone: {})
    }

    var body: some View {
        NavigationStack {
            switch page {
            case .row:
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        SectionHeader(title: "Vault")
                            .padding(.horizontal, 4)
                            .padding(.top, 16)
                            .padding(.bottom, 14)
                        VaultRow(status: sample(.protected)) {}
                        SectionHeader(title: "Recent activity")
                            .padding(.horizontal, 4)
                            .padding(.top, 16)
                            .padding(.bottom, 14)
                        ForEach(CatalogSamples.rows.prefix(3)) { transaction in
                            TransactionRowView(transaction: transaction) {}
                        }
                    }
                    .padding(.horizontal, 16)
                }
            case .intro:
                VaultIntroView {}
            case .movingIn:
                vault(.movingIn)
            case .protected:
                vault(.protected)
            case .opening:
                vault(.opening(tries: 1_204_518_400))
            case .movingOut:
                vault(.movingOut)
            case .movedOut:
                vault(.movedOut)
            }
        }
    }
}
#endif
