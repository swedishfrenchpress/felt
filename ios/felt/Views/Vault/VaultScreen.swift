import SwiftUI

/// The vault, from the Wallet tab: what to know and the way in while it is
/// empty, and its one screen while it holds bitcoin.
struct VaultScreen: View {
    @EnvironmentObject private var walletManager: WalletManager
    @EnvironmentObject private var navigationManager: NavigationManager
    @ObservedObject private var vault = VaultManager.shared
    @ObservedObject private var espresso = EspressoChecks.shared
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        Group {
            if let status = vault.status {
                VaultView(
                    status: status,
                    search: vault.search,
                    blocks: walletManager.recentBlocks,
                    notice: vault.errorMessage,
                    explorerURL: status.payment.flatMap {
                        walletManager.network.transactionExplorerURL(txid: $0.id)
                    },
                    publicListURL: publicListURL,
                    espresso: espressoState,
                    isLookingUpEspresso: espresso.isLooking,
                    onLookAgain: { Task { await espresso.lookUp(force: true) } },
                    isPreparingMoveBack: vault.isPreparingMoveBack,
                    onMoveOut: vault.moveBack,
                    onCancel: vault.cancelSearch,
                    onDone: {
                        vault.finish()
                        dismiss()
                    }
                )
            } else {
                VaultIntroView(
                    way: way,
                    publicListURL: publicListURL,
                    requiresDisclaimer: walletManager.requiresVaultDisclaimer,
                    onAcceptDisclaimer: walletManager.acceptVaultDisclaimer,
                    onMoveIn: moveIn,
                    onReceive: receive
                )
            }
        }
        // Hold a move-out's finish when its block confirms while this screen is
        // open, even after leaving and reopening mid-move; release it on leave
        // so the vault resets once confirmed off screen or after viewing.
        .onChange(of: vault.status?.stage, initial: true) { _, stage in
            if stage == .movingOut { vault.holdResultWhileWatching() }
        }
        .onDisappear {
            if vault.status?.stage == .movedOut || vault.status?.stage == .movingOut {
                vault.finish()
            }
        }
        .onChange(of: scenePhase) { _, phase in
            // iOS suspends CPU threads shortly after backgrounding; save the
            // checkpoint cleanly so a Level 80 search resumes without loss.
            if phase == .background {
                vault.pauseSearch()
            }
        }
        .task {
            vault.attach(to: walletManager)
            await vault.refresh()
            if espressoState != nil { await espresso.lookUp() }
            // While this screen is waiting on the network (bitcoin on its way
            // to the wallet, or into the vault or back out of it), look often,
            // as the Receive tab does, so the screen does not sit still for
            // minutes.
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(20))
                if isWaitingOnTheNetwork { await walletManager.sync() }
                // Espresso's list, only while the vault's spend is in a block
                // and not yet found in it. At most once a minute.
                if espressoState != nil { await espresso.lookUp() }
            }
        }
    }

    /// The vault is filled from the wallet's own balance, so a wallet with
    /// too little has to receive bitcoin first, and wait for it to be in a block.
    /// Too little is less than the vault's minimum and the fee of the payment
    /// that moves it in: with only the minimum, Send could not pay that fee.
    private var way: VaultIntroView.Way {
        // Moving in is offered only for a vault read empty from the payments
        // on screen now: never, for a moment after a restore, one already used.
        guard walletManager.balance < vault.amountNeededToMoveIn else {
            return vault.addressForMovingIn() != nil ? .moveIn : .unknown
        }
        if hasBitcoinOnItsWay {
            return .waiting(note: "Your bitcoin is on its way. You can move it in once it is in a block.")
        }
        return .notEnough(VaultShortfall(
            least: vault.minimumAmount, held: walletManager.balance, moveInFee: vault.moveInFee
        ))
    }

    /// What Espresso's list says about the vault, once its bitcoin is moving
    /// back out: before that there is nothing of it anyone can check.
    /// Bitcoin's main network only.
    private var espressoState: EspressoChecks.State? {
        guard walletManager.network == .bitcoin, let status = vault.status, let spend = status.spendID,
              status.stage == .movingOut || status.stage == .movedOut else { return nil }
        return espresso.state(forTransaction: spend)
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
        case nil: walletManager.balance < vault.amountNeededToMoveIn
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
        navigationManager.deliver(BitcoinRequest(address: address, amountSats: nil), returningToVault: true)
    }
}
