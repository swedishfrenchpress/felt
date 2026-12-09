import SwiftUI

/// The vault, from the Wallet tab: what to know and the way in while it is
/// empty, and its one screen while it holds bitcoin.
struct VaultScreen: View {
    enum Rail: String, CaseIterable, Identifiable {
        case pqsb = "Bitcoin PQSB"
        case shrincs = "Liquid SHRINCS"

        var id: String { rawValue }
    }

    @EnvironmentObject private var walletManager: WalletManager
    @EnvironmentObject private var navigationManager: NavigationManager
    @ObservedObject private var vault = VaultManager.shared
    @ObservedObject private var espresso = EspressoChecks.shared
    @ObservedObject private var shrincs = ShrincsVaultController.shared
    @AppStorage("vault.selectedRail") private var rail: Rail = .pqsb
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase

    private var railPicker: some View {
        Picker("Vault protocol", selection: $rail) {
            ForEach(Rail.allCases) { item in
                Text(item.rawValue).tag(item)
            }
        }
        .pickerStyle(.segmented)
        .padding(.horizontal, 20)
        .padding(.top, 8)
        .padding(.bottom, 4)
        .accessibilityIdentifier("vault-rail-picker")
    }

    var body: some View {
        Group {
            switch rail {
            case .pqsb:
                VStack(spacing: 0) {
                    railPicker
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
                            selectedLevel: vault.selectedLevel,
                            publicListURL: publicListURL,
                            onSelectLevel: vault.selectLevel,
                            onMoveIn: moveIn,
                            onReceive: receive
                        )
                    }
                }
            case .shrincs:
                // Pass `railPicker` into ShrincsVaultView's base layer so the pushed
                // signing screen slides cleanly over it with zero 44pt vertical jump.
                ShrincsVaultView(
                    controller: shrincs,
                    way: shrincsWay,
                    onMoveIn: moveInShrincs,
                    onReceive: receive,
                    onDone: { dismiss() }
                ) {
                    railPicker
                }
            }
        }
        // A finished move resets once its screen is left: there is no Done
        // to tap, and the vault never sits on an old move.
        .onDisappear {
            if vault.status?.stage == .movedOut { vault.finish() }
        }
        .onChange(of: scenePhase) { _, phase in
            // iOS suspends CPU threads shortly after backgrounding; save the
            // checkpoint cleanly so a Level 80 search resumes without loss.
            if phase == .background {
                vault.pauseSearch()
            }
        }
        .task {
            if vault.status == nil, shrincs.hasActiveVault {
                rail = .shrincs
            }
            vault.attach(to: walletManager)
            await vault.refresh()
            await shrincs.attach(to: walletManager)
            if espressoState != nil { await espresso.lookUp() }
            // While this screen is waiting on the network (bitcoin on its way
            // to the wallet, or into the vault or back out of it), look often,
            // as the Receive tab does, so the screen does not sit still for
            // minutes. The quantum vault looks for itself, on every screen
            // (`ShrincsVaultController.startWatching`).
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(20))
                if isWaitingOnTheNetwork { await walletManager.sync() }
                // Espresso's list, only while the vault's spend is in a block
                // and not yet found in it. At most once a minute.
                if espressoState != nil { await espresso.lookUp() }
            }
        }
    }

    private var shrincsWay: VaultIntroView.Way {
        guard shrincs.isMainnet else { return .moveIn }
        if walletManager.balance >= shrincs.minimumMoveInSats {
            return .moveIn
        }
        if hasBitcoinOnItsWay {
            return .waiting(note: "Your bitcoin is on its way. You can move it in once it is in a block.")
        }
        return .receive
    }

    private func moveInShrincs() {
        guard shrincs.isMainnet else {
            shrincs.fundFromFaucet()
            return
        }
        Task {
            guard let pegAddress = await shrincs.prepareMainnetMoveInAddress() else { return }
            navigationManager.deliver(BitcoinRequest(address: pegAddress, amountSats: nil))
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
        navigationManager.deliver(BitcoinRequest(address: address, amountSats: nil))
    }
}
