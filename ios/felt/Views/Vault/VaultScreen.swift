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
                    blocks: walletManager.recentBlocks,
                    notice: vault.errorMessage,
                    explorerURL: status.payment.flatMap {
                        walletManager.network.transactionExplorerURL(txid: $0.id)
                    },
                    publicListURL: publicListURL,
                    onMoveOut: vault.moveBack,
                    onCancel: vault.cancelSearch,
                    onDone: {
                        vault.finish()
                        dismiss()
                    }
                )
            } else {
                VaultIntroView(way: way, publicListURL: publicListURL, onMoveIn: moveIn, onReceive: receive)
            }
        }
        .task {
            vault.attach(to: walletManager)
            await vault.refresh()
            // While this screen is waiting on the network (bitcoin on its way
            // to the wallet, into the vault or back out of it), look often, as
            // the Receive tab does, so the screen does not sit still for minutes.
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(20))
                if isWaitingOnTheNetwork { await walletManager.sync() }
            }
        }
    }

    /// The vault is filled from the wallet's own balance, so a wallet with
    /// too little has to receive bitcoin first, and wait for it to be in a block.
    private var way: VaultIntroView.Way {
        // Moving in is offered only for a vault read empty from the payments
        // on screen now: never, for a moment after a restore, one already used.
        guard walletManager.balance < vault.minimumAmount else {
            return vault.addressForMovingIn() != nil ? .moveIn : .unknown
        }
        if hasBitcoinOnItsWay {
            return .waiting(note: "Your bitcoin is on its way. You can move it in once it is in a block.")
        }
        let least = AmountFormatter.sats(
            vault.minimumAmount, useBitcoinSymbol: SettingsManager.shared.useBitcoinSymbol
        )
        return .receive(note: "The vault is filled from your wallet. It takes \(least) or more.")
    }

    /// Espresso's explorer lists Bitcoin's main network only.
    private var publicListURL: URL? {
        walletManager.network == .bitcoin
            ? VaultExplainer.publicListURL(forSpend: vault.status?.spendID) : nil
    }

    private var hasBitcoinOnItsWay: Bool {
        walletManager.transactions.contains { $0.type == .incoming && $0.status == .pending }
    }

    private var isWaitingOnTheNetwork: Bool {
        switch vault.status?.stage {
        case .movingIn, .movingOut: true
        case .protected, .opening, .sending, .movedOut: false
        case nil: walletManager.balance < vault.minimumAmount
        }
    }

    private func receive() {
        navigationManager.selectedTab = .receive
    }

    /// Moving in is an ordinary payment to the vault's address, so it uses
    /// the Send tab: the amount, the review and the fee are the ones the
    /// wallet already has.
    private func moveIn() {
        guard let address = vault.addressForMovingIn() else { return }
        navigationManager.deliver(BitcoinRequest(address: address, amountSats: nil))
    }
}
