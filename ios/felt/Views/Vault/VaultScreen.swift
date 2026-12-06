import SwiftUI

/// The vault, from the Wallet tab: what to know and the way in while it is
/// empty, and its one screen while it holds bitcoin.
struct VaultScreen: View {
    @EnvironmentObject private var walletManager: WalletManager
    @EnvironmentObject private var navigationManager: NavigationManager
    @ObservedObject private var vault = VaultManager.shared
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Group {
            if let status = vault.status {
                VaultView(
                    status: status,
                    notice: vault.errorMessage,
                    onMoveOut: vault.moveBack,
                    onCancel: vault.cancelSearch,
                    onDone: {
                        vault.finish()
                        dismiss()
                    }
                )
            } else {
                VaultIntroView(onMoveIn: moveIn)
            }
        }
        .task {
            vault.attach(to: walletManager)
            await vault.refresh()
        }
    }

    /// Moving in is an ordinary payment to the vault's address, so it uses
    /// the Send tab: the amount, the review and the fee are the ones the
    /// wallet already has.
    private func moveIn() {
        guard let address = vault.addressForMovingIn() else { return }
        navigationManager.deliver(BitcoinRequest(address: address, amountSats: nil))
    }
}
