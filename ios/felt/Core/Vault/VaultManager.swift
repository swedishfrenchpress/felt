import Combine
import CryptoKit
import Foundation
import UIKit
import VaultKit

/// Runs the wallet's quantum vault: makes it, watches the bitcoin moved into
/// it, and moves it back.
///
/// There is one vault at a time, and each is used once. Its secrets are never
/// stored: they are worked out from the wallet's 12 words and the vault's
/// number, so the words alone bring a vault back. What the vault holds is read
/// from the wallet's own record of its payments, not kept here.
@MainActor
final class VaultManager: ObservableObject {
    static let shared = VaultManager()

    /// Default vault strength: level 72 opens in seconds on an iPhone.
    static let level: VaultLevel = .level72
    /// Levels a user can choose before funding a vault: level 72 (fast) or
    /// level 80 (Espresso's default, 256× the work).
    static let availableLevels: [VaultLevel] = [.level72, .level80]
    /// The least a vault's spend pays for each virtual byte. Its fee can never
    /// be raised afterwards: that would take a second, different spend.
    static let minimumFeeRate: Double = 2
    /// How often a running search saves its checkpoint to disk.
    private static let checkpointSaveInterval: TimeInterval = 2

    /// The least worth moving in: it has to be worth the fee of moving it
    /// back, which is about seven ordinary payments' worth.
    var minimumAmount: UInt64 {
        max(10_000, (feeEstimate ?? 0) * 3)
    }

    /// About the size of the payment that moves bitcoin in, in virtual bytes:
    /// one of the wallet's own inputs, the vault's output and change.
    static let moveInVirtualSize: Double = 153

    /// About what the payment that moves bitcoin in pays the network, at the
    /// speed Send starts on. `nil` until the fee rates are known.
    private(set) var moveInFee: UInt64?

    /// What the wallet has to hold before it can move in: the least the vault
    /// takes, and the fee of the payment that moves it in.
    var amountNeededToMoveIn: UInt64 {
        minimumAmount + (moveInFee ?? 0)
    }

    /// The vault as the screens draw it. `nil` while no bitcoin is in it.
    @Published private(set) var status: VaultStatus?
    /// Strength chosen for the next empty vault. Fixed once funded.
    @Published private(set) var selectedLevel: VaultLevel = .level72
    /// Why the last attempt to move bitcoin back did not go through.
    @Published var errorMessage: String?
    /// The wallet's payments as they were when its records were read and
    /// showed no payment into the current vault. `nil` until then: nothing is
    /// known, and nothing may be paid in.
    @Published private(set) var emptyAt: [WalletTransaction]?
    /// Addresses of this wallet's vaults seen used while the app ran. A vault
    /// is used once: a payment still being typed to one of them is refused.
    @Published private(set) var usedAddresses: Set<String> = []
    /// The search for the vault's spend, core by core, while it runs and once
    /// it has found the spend. `nil` when no search was run, or it was stopped.
    @Published private(set) var search: VaultSearchBoard?
    /// Every payment into or out of one of this wallet's vaults, by
    /// transaction ID: the vault in use and every one used before it, found
    /// again from the words after a restore.
    @Published private(set) var moves: [String: VaultMove] = [:]
    /// Move back was tapped and the search has not started yet: the fees are
    /// being decided, which may wait on the server. The button says so.
    @Published private(set) var isPreparingMoveBack = false

    private weak var wallet: WalletManager?
    private var watching: AnyCancellable?
    private var moveBackTask: Task<Void, Never>?
    private var isSearching = false
    /// The found spend is being handed to the network.
    private var isSending = false
    /// The wallet and network `usedAddresses` belong to.
    private var usedOwner = ""
    /// The spend went out in this session, so its result stays on screen
    /// until Done instead of the vault quietly making way for the next one.
    private var holdsResult = false
    private var feeEstimate: UInt64?
    /// New rates being asked for while the last estimate stays on screen.
    private var renewingEstimate: Task<Void, Never>?
    /// The going fees as the server last gave them, the network they are for,
    /// and when. The estimate on screen is worked out from them, and moving
    /// back uses the same rates while they are recent, so the tap pays what
    /// the screen said and does not wait on the server again.
    private var knownRates: (rates: FeeRates, network: BitcoinNetwork, at: Date)?
    /// How old those fees may be and still be what moving back pays: about
    /// one block. Older, the server is asked again.
    static let ratesMaxAge: TimeInterval = 10 * 60
    private var made: [String: Vault] = [:]
    private var lastCheckpointSavedAt: Date = .distantPast
    /// Context of the active search so periodic checkpoints save to the right wallet record.
    private var activeSearchContext: (mnemonic: String, network: BitcoinNetwork, priorElapsed: TimeInterval)?

    // MARK: - Following the wallet

    /// Follows this wallet: the vault is looked at again whenever the
    /// wallet's payments or network change.
    func attach(to wallet: WalletManager) {
        guard self.wallet !== wallet else { return }
        self.wallet = wallet
        watching = wallet.$transactions.map { _ in () }
            .merge(with: wallet.$network.map { _ in () })
            .merge(with: wallet.$needsOnboarding.map { _ in () })
            // After the wallet has taken the new value.
            .receive(on: DispatchQueue.main)
            .sink { [weak self] in Task { await self?.refresh() } }
    }

    /// Chooses the security level for the next empty vault. Ignored once
    /// bitcoin is in the vault, because the level is locked in the address.
    func selectLevel(_ level: VaultLevel) {
        guard Self.availableLevels.contains(level), status == nil else { return }
        selectedLevel = level
        guard let wallet, let mnemonic = wallet.mnemonic, !wallet.needsOnboarding else { return }
        var record = load(mnemonic: mnemonic, network: wallet.network)
        if record.level != level {
            record.level = level
            save(record, mnemonic: mnemonic, network: wallet.network)
        }
    }

    /// Reads the vault's state from the wallet's record of its payments.
    func refresh() async {
        await refresh(includeOnboarding: false)
    }

    /// Reads the vault's state during a restore scan (while onboarding is still
    /// up) and returns the sats currently held in or returning from the vault
    /// that are not yet counted in `wallet.balance`.
    func refreshForRestore() async -> UInt64 {
        await refresh(includeOnboarding: true)
        return activeVaultSats(status)
    }

    func activeVaultSats(_ status: VaultStatus?) -> UInt64 {
        guard let status else { return 0 }
        switch status.stage {
        case .movedOut:
            return 0
        case .movingOut:
            if let spendID = status.spendID,
               let row = wallet?.transactions.first(where: { $0.id == spendID }) {
                return row.amount
            }
            return status.received
        case .movingIn, .protected, .opening, .sending:
            return status.amount
        }
    }

    private func refresh(includeOnboarding: Bool) async {
        guard let wallet, let mnemonic = wallet.mnemonic, (!wallet.needsOnboarding || includeOnboarding) else {
            EspressoChecks.shared.use(owner: nil, network: .bitcoin)
            status = nil
            emptyAt = nil
            usedAddresses = []
            usedOwner = ""
            if !moves.isEmpty { moves = [:] }
            return
        }
        let network = wallet.network
        // The payments this look is made from. Moving in is offered only
        // while the wallet still shows exactly these.
        let seen = wallet.transactions
        let owner = "\(Self.walletTag(mnemonic)).\(network.rawValue)"
        if usedOwner != owner {
            usedOwner = owner
            usedAddresses = []
        }
        // The moves known from before, at once, so a row never reads as a
        // payment with someone else while the vaults are looked at again.
        show(loadTrips(mnemonic: mnemonic, network: network))
        EspressoChecks.shared.use(owner: owner, network: network)
        var record = load(mnemonic: mnemonic, network: network)
        // BDK only persists used state from transactions in its store; re-mark
        // a reserved move-back destination after restart until it is broadcast.
        if let destination = record.destination {
            await wallet.markVaultReceiveAddressUsed(destination)
            guard wallet.mnemonic == mnemonic, wallet.network == network else { return }
        }
        if let savedLevel = record.level, Self.availableLevels.contains(savedLevel) {
            selectedLevel = savedLevel
        }
        await registerEarlierVaults(mnemonic: mnemonic, network: network, below: record.index, owner: owner, wallet: wallet)
        guard wallet.mnemonic == mnemonic, wallet.network == network else { return }
        // Past every vault the wallet's payments show used, to the one in use
        // or the next empty one. After a restore there can be several, and
        // each index may have been funded at either level 72 or level 80.
        while true {
            let preferredLevel = record.level.flatMap { Self.availableLevels.contains($0) ? $0 : nil } ?? selectedLevel
            let candidates = [preferredLevel] + Self.availableLevels.filter { $0 != preferredLevel }

            var matched: (vault: Vault, coin: ScriptCoin)?
            for candidateLevel in candidates {
                guard let candidateVault = vault(mnemonic: mnemonic, network: network, index: record.index, level: candidateLevel) else {
                    status = nil
                    emptyAt = nil
                    return
                }
                let coin: ScriptCoin?
                do {
                    coin = try await wallet.engine.coin(paying: candidateVault.scriptPubKey)
                } catch {
                    // Not known: nothing is offered until it is.
                    emptyAt = nil
                    return
                }
                // The wallet may have been deleted or switched while it was asked.
                guard wallet.mnemonic == mnemonic, wallet.network == network else { return }
                if let coin {
                    matched = (candidateVault, coin)
                    break
                }
            }

            guard let (vault, coin) = matched else {
                guard let emptyVault = vault(mnemonic: mnemonic, network: network, index: record.index, level: preferredLevel) else {
                    status = nil
                    emptyAt = nil
                    return
                }
                if !isSearching, !isSending {
                    status = nil
                    emptyAt = seen
                }
                // Known before the first payment in, for the least it may be.
                if !includeOnboarding {
                    if feeEstimate == nil {
                        feeEstimate = await estimateFee(for: emptyVault, network: network)
                    } else if recentRates(for: network) == nil {
                        renewEstimate(for: emptyVault, mnemonic: mnemonic, network: network)
                    }
                }
                return
            }
            emptyAt = nil
            note(VaultTrip(fundingID: coin.txid, spendID: coin.spentBy, held: coin.amount, level: vault.level),
                 mnemonic: mnemonic, network: network)

            if record.level != vault.level {
                record.level = vault.level
                save(record, mnemonic: mnemonic, network: network)
            }

            // From its spend on, Espresso can check the vault: kept, with
            // the payment in, for the vault screen and both receipts.
            if let spend = coin.spentBy {
                EspressoChecks.shared.watch(
                    funding: coin.txid, spend: spend, spendConfirmed: coin.isSpendConfirmed,
                    spendHeight: height(spend, in: wallet)
                )
            }

            if coin.spentBy != nil, coin.isSpendConfirmed, !holdsResult {
                // Used up. Mark every level's address at this index as used so
                // switching levels later never collides with an earlier vault.
                for candidateLevel in Self.availableLevels {
                    if let used = self.vault(mnemonic: mnemonic, network: network, index: record.index, level: candidateLevel) {
                        usedAddresses.insert(used.address)
                    }
                }
                record = Record(index: record.index + 1, level: selectedLevel)
                save(record, mnemonic: mnemonic, network: network)
                feeEstimate = nil
                moveInFee = nil
                status = nil
                continue
            }
            if !includeOnboarding, record.fee == nil, coin.spentBy == nil {
                if feeEstimate == nil {
                    // The first estimate is waited for, so the screen opens with it.
                    feeEstimate = await estimateFee(for: vault, network: network)
                    guard wallet.mnemonic == mnemonic, wallet.network == network else { return }
                } else if recentRates(for: network) == nil {
                    // An old one is never waited on: the vault's screen is
                    // shown at once with it, and the new one replaces it.
                    renewEstimate(for: vault, mnemonic: mnemonic, network: network)
                }
            }

            let stage: VaultStatus.Stage
            if coin.spentBy != nil {
                stage = coin.isSpendConfirmed ? .movedOut : .movingOut
            } else if isSending {
                // Being handed to the network: the screen says so until the server answers.
                return
            } else if isSearching, case .opening = status?.stage {
                return
            } else {
                stage = coin.isConfirmed ? .protected : .movingIn
            }
            // While a block is waited for, the screen shows the payment itself.
            var payment: VaultStatus.Payment?
            if stage == .movingIn || stage == .movingOut, let id = stage == .movingIn ? coin.txid : coin.spentBy {
                let row = wallet.transactions.first { $0.id == id }
                let fee = stage == .movingIn ? (row?.fee ?? 0) : (record.fee ?? 0)
                let sentAt = row?.date ?? Date()
                let wait = await wallet.usualWait(forTransaction: id, fee: fee, sentAt: sentAt)
                guard wallet.mnemonic == mnemonic, wallet.network == network else { return }
                payment = VaultStatus.Payment(id: id, sentAt: sentAt, fee: fee, usualWait: wait)
            }
            let pausedTries: UInt64? = (stage == .protected && record.spendHex == nil && (record.checkpoint?.tries ?? 0) > 0)
                ? record.checkpoint?.tries : nil
            status = VaultStatus(
                stage: stage, payment: payment, spendID: coin.spentBy, amount: coin.amount,
                fee: record.fee ?? feeEstimate ?? 0, address: vault.address,
                level: vault.level,
                expectedTries: vault.level.expectedTries, forgeryBits: vault.level.forgeryBits,
                pausedTries: pausedTries,
                inHeight: height(coin.txid, in: wallet), outHeight: height(coin.spentBy, in: wallet)
            )
            return
        }
    }

    /// Wallets whose earlier vaults were all found this run.
    private var earlierFound: Set<String> = []

    /// The vaults this wallet used before the current one, looked for once
    /// per wallet each run: each one's trip is kept, so its payments read as
    /// vault moves (a vault used before trips were kept, or one found again
    /// after a restore), and on Bitcoin's main network it is handed to
    /// `EspressoChecks` so its receipts show Espresso's check too.
    ///
    /// Every vault below the one in use was used, so each must have a coin.
    /// One missing means the wallet's history is not all read yet, and the
    /// next look tries again.
    private func registerEarlierVaults(
        mnemonic: String, network: BitcoinNetwork, below index: Int, owner: String, wallet: WalletManager
    ) async {
        guard index > 0, !earlierFound.contains(owner) else { return }
        var foundAll = true
        for earlier in 0..<index {
            var found = false
            for candidateLevel in Self.availableLevels {
                guard let vault = vault(mnemonic: mnemonic, network: network, index: earlier, level: candidateLevel) else { continue }
                let coin: ScriptCoin?
                do {
                    coin = try await wallet.engine.coin(paying: vault.scriptPubKey)
                } catch {
                    // Not known now: tried again on the next look.
                    return
                }
                guard wallet.mnemonic == mnemonic, wallet.network == network else { return }
                guard let coin else { continue }
                found = true
                note(VaultTrip(fundingID: coin.txid, spendID: coin.spentBy, held: coin.amount, level: vault.level),
                     mnemonic: mnemonic, network: network)
                if EspressoChecks.shared.isFollowing, let spend = coin.spentBy {
                    EspressoChecks.shared.watch(
                        funding: coin.txid, spend: spend, spendConfirmed: coin.isSpendConfirmed,
                        spendHeight: height(spend, in: wallet)
                    )
                }
                break
            }
            if !found { foundAll = false }
        }
        if foundAll { earlierFound.insert(owner) }
    }

    // MARK: - Vault moves

    /// The vault move this payment is, if it is one. A payment to a vault's
    /// address counts even before its trip is kept: it is named the moment
    /// it is sent.
    func move(for transaction: WalletTransaction) -> VaultMove? {
        if let move = moves[transaction.id] { return move }
        guard transaction.type == .outgoing, !transaction.isSelfTransfer,
              let address = transaction.address, isNamedVault(address) else { return nil }
        return .into(VaultTrip(
            fundingID: transaction.id, spendID: nil, held: transaction.amount,
            level: status?.level ?? selectedLevel
        ))
    }

    /// True for a payment into or out of one of this wallet's vaults: never
    /// an arrival, whatever its direction.
    func isMove(_ txid: String) -> Bool { moves[txid] != nil }

    /// Keeps a trip, or what was learned about one, and shows it.
    private func note(_ trip: VaultTrip, mnemonic: String, network: BitcoinNetwork) {
        guard let trips = VaultMove.noting(trip, in: loadTrips(mnemonic: mnemonic, network: network)) else { return }
        if let data = try? JSONEncoder().encode(trips) {
            UserDefaults.standard.set(data, forKey: tripsKey(mnemonic: mnemonic, network: network))
        }
        show(trips)
    }

    #if DEBUG
    /// Made-up trips for the catalogue's vault move pages.
    func showTripsForPreview(_ trips: [VaultTrip]) { show(trips) }
    #endif

    private func show(_ trips: [VaultTrip]) {
        let index = VaultMove.index(trips)
        if index != moves { moves = index }
    }

    /// Trips are kept apart from the vault's record, which is saved whole
    /// from copies read earlier: a copy saved late never loses a trip.
    private func tripsKey(mnemonic: String, network: BitcoinNetwork) -> String {
        "vault.trips.v1.\(network.rawValue).\(Self.walletTag(mnemonic))"
    }

    private func loadTrips(mnemonic: String, network: BitcoinNetwork) -> [VaultTrip] {
        guard let data = UserDefaults.standard.data(forKey: tripsKey(mnemonic: mnemonic, network: network)),
              let trips = try? JSONDecoder().decode([VaultTrip].self, from: data) else { return [] }
        return trips
    }

    /// The height of the block a transaction of this wallet is in, for the block card.
    private func height(_ txid: String?, in wallet: WalletManager) -> UInt32? {
        txid.flatMap { id in wallet.transactions.first { $0.id == id }?.confirmedHeight }
    }

    // MARK: - Moving in

    /// The address to pay to move bitcoin in. `nil` while the vault holds
    /// bitcoin: a vault takes one payment. `nil` too unless the wallet's
    /// records were read and showed the vault empty, from exactly the payments
    /// the wallet shows now. Right after a restore the wallet's history
    /// arrives a moment before the vault is read again from it, and in that
    /// moment the vault on hand may be one the history shows was used. A used
    /// vault is never offered for a payment.
    func addressForMovingIn() -> String? {
        guard status == nil, let wallet, let emptyAt, emptyAt == wallet.transactions,
              let vault = currentVault() else { return nil }
        return vault.address
    }

    /// True for the address of the wallet's current vault.
    func isVault(_ address: String) -> Bool {
        status?.address == address || currentVault()?.address == address
    }

    /// True for the address of a vault this wallet was seen to use already.
    func isUsedVault(_ address: String) -> Bool {
        usedAddresses.contains(address)
    }

    /// True for the current vault or a used one: either is named "Quantum vault" on screen.
    func isNamedVault(_ address: String) -> Bool {
        isVault(address) || isUsedVault(address)
    }

    /// Whether this amount may be paid to this address as far as the vault
    /// is concerned: always, to anyone else; into the vault only while it is
    /// known to be empty, and only an amount worth moving back.
    func allowsPayment(to address: String, amount: UInt64) -> Bool {
        if isUsedVault(address) { return false }
        guard isVault(address) else { return true }
        return addressForMovingIn() == address && amount >= minimumAmount
    }

    // MARK: - Moving back

    /// Finds the vault's spend on this iPhone and sends it. The whole amount,
    /// less the fee, goes to the wallet's own address.
    func moveBack() {
        guard moveBackTask == nil, let wallet, let mnemonic = wallet.mnemonic,
              status?.stage == .protected else { return }
        errorMessage = nil
        // Said at once: the fees, and the wallet's turn with the server, may
        // be waited on before the search has anything to show.
        isPreparingMoveBack = true
        moveBackTask = Task { [weak self] in
            await self?.runMoveBack(wallet: wallet, mnemonic: mnemonic)
            self?.isPreparingMoveBack = false
            self?.moveBackTask = nil
        }
    }

    /// Stops or pauses the search. Any progress so far is kept in a checkpoint
    /// so opening can pick up where it left off; nothing has been sent.
    func cancelSearch() {
        guard isSearching else { return }
        moveBackTask?.cancel()
    }

    /// Pauses the search cleanly (for example on button tap or when backgrounding).
    func pauseSearch() {
        cancelSearch()
    }

    /// The result has been seen.
    func finish() {
        holdsResult = false
        Task { await refresh() }
    }

    private func runMoveBack(wallet: WalletManager, mnemonic: String) async {
        let network = wallet.network
        var record = load(mnemonic: mnemonic, network: network)
        let preferredLevel = record.level.flatMap { Self.availableLevels.contains($0) ? $0 : nil } ?? selectedLevel
        let candidates = [preferredLevel] + Self.availableLevels.filter { $0 != preferredLevel }

        var matched: (vault: Vault, coin: ScriptCoin)?
        for candidateLevel in candidates {
            if let candidateVault = vault(mnemonic: mnemonic, network: network, index: record.index, level: candidateLevel),
               let coin = try? await wallet.engine.coin(paying: candidateVault.scriptPubKey) {
                matched = (candidateVault, coin)
                break
            }
        }
        guard let (vault, coin) = matched, coin.spentBy == nil, coin.isConfirmed else { return }
        let activeLevel = vault.level
        let last = LastReport()
        let priorElapsed = record.elapsedBeforePause ?? 0
        do {
            let funding = try VaultFunding(txid: coin.txid, vout: coin.vout, amount: coin.amount)
            // Where it pays and what it pays in fees are decided once and
            // kept. Asking the engine again with the same answers gives the
            // same spend, byte for byte, so a search that was paused can be
            // resumed without ever making a second, different spend.
            if record.destination == nil || record.fee == nil {
                let rates = try await ratesForMovingBack(from: wallet, network: network)
                let previewAddress = try await wallet.engine.receiveAddress().address
                let previewSize = try vault.spendVirtualSize(to: .address(previewAddress))
                let previewFee = UInt64((max(rates.fast, Self.minimumFeeRate) * Double(previewSize)).rounded(.up))
                // Check spendability before reserving a dedicated address so a
                // refused request (e.g. fee >= amount) never consumes one.
                try vault.requireSpendable(funding: funding, to: .address(previewAddress), fee: previewFee)
                let destination = try await wallet.reserveVaultReceiveAddress().address
                let size = try vault.spendVirtualSize(to: .address(destination))
                let fee = UInt64((max(rates.fast, Self.minimumFeeRate) * Double(size)).rounded(.up))
                try vault.requireSpendable(funding: funding, to: .address(destination), fee: fee)
                record.level = activeLevel
                record.destination = destination
                record.fee = fee
                save(record, mnemonic: mnemonic, network: network)
            } else if record.spendHex == nil, let destination = record.destination, let fee = record.fee {
                try vault.requireSpendable(funding: funding, to: .address(destination), fee: fee)
            }
            guard let destination = record.destination, let fee = record.fee else { return }

            let raw: Data
            if let kept = record.spendHex.flatMap(Self.data(hex:)) {
                // Found before but not known to have gone out: the same spend again.
                raw = kept
            } else {
                let resumeCheckpoint = record.checkpoint
                let resumedTries = resumeCheckpoint?.tries ?? 0
                isSearching = true
                lastCheckpointSavedAt = Date()
                activeSearchContext = (mnemonic, network, priorElapsed)
                search = .starting(level: activeLevel, resumedFrom: resumedTries, priorElapsed: priorElapsed)
                UIApplication.shared.isIdleTimerDisabled = true
                // Pause and checkpoint on background even if the user navigated away from VaultScreen.
                let backgroundObserver = Task { @MainActor [weak self] in
                    for await _ in NotificationCenter.default.notifications(named: UIApplication.didEnterBackgroundNotification) {
                        self?.pauseSearch()
                        break
                    }
                }
                defer {
                    backgroundObserver.cancel()
                    isSearching = false
                    activeSearchContext = nil
                    UIApplication.shared.isIdleTimerDisabled = false
                    // A search that was paused or failed leaves nothing to show.
                    if search?.isFound != true { search = nil }
                }
                isPreparingMoveBack = false
                status = VaultStatus(
                    stage: .opening(tries: resumedTries), amount: coin.amount, fee: fee, address: vault.address,
                    level: activeLevel,
                    expectedTries: activeLevel.expectedTries, forgeryBits: activeLevel.forgeryBits,
                    inHeight: height(coin.txid, in: wallet)
                )
                let options = VaultSpendOptions(resumeFrom: resumeCheckpoint)
                let spend = try await vault.spend(
                    funding: funding, to: .address(destination), fee: fee, options: options
                ) { [weak self] progress in
                    last.keep(progress)
                    Task { @MainActor in self?.searched(progress) }
                }
                // The last report is made before the spend is handed back, so it
                // names the thread that found it and every piece gone through.
                if let report = last.value {
                    search?.lanes = report.piecesByThread
                    search?.tries = report.tries
                    search?.resumedFrom = report.resumedFrom
                    search?.elapsed = report.elapsed
                    search?.triesPerSecond = report.triesPerSecond
                }
                search?.foundBy = last.value?.foundBy ?? 0
                raw = spend.rawTransaction
                // Kept before it is sent. From here on this is the vault's one spend.
                record.spendHex = spend.rawTransactionHex
                record.checkpoint = nil
                record.elapsedBeforePause = nil
                save(record, mnemonic: mnemonic, network: network)
                // Known as a move back before the wallet first sees it, so
                // it never arrives as a payment received.
                note(VaultTrip(fundingID: coin.txid, spendID: spend.txid, held: coin.amount, level: activeLevel),
                     mnemonic: mnemonic, network: network)
            }

            // Shown as on its way only once the server has taken it: until
            // then it may never leave this phone (no network, say), and the
            // screen says it is being sent, with nothing to press.
            isSending = true
            defer { isSending = false }
            isPreparingMoveBack = false
            status = VaultStatus(
                stage: .sending, amount: coin.amount, fee: fee, address: vault.address,
                level: activeLevel,
                expectedTries: activeLevel.expectedTries, forgeryBits: activeLevel.forgeryBits,
                inHeight: height(coin.txid, in: wallet)
            )
            switch try await wallet.engine.broadcastRaw(raw) {
            case .sent:
                holdsResult = true
                // The spend's id was kept with the trip, before it was sent.
                if let spendID = loadTrips(mnemonic: mnemonic, network: network)
                    .first(where: { $0.fundingID == coin.txid })?.spendID {
                    PaymentNotifier.shared.vaultMoveSent(txid: spendID, amount: coin.amount > fee ? coin.amount - fee : 0)
                }
                if status?.stage == .sending {
                    status = VaultStatus(
                        stage: .movingOut, amount: coin.amount, fee: fee, address: vault.address,
                        level: activeLevel,
                        expectedTries: activeLevel.expectedTries, forgeryBits: activeLevel.forgeryBits,
                        inHeight: height(coin.txid, in: wallet)
                    )
                }
                isSending = false
                if wallet.receiveAddress?.address == destination {
                    await wallet.loadReceiveAddress()
                }
                await wallet.sync()
            case .unconfirmed:
                // It may never have left this phone, so it is not shown as on
                // its way. The same bytes are sent the next time.
                holdsResult = false
                errorMessage = Self.notKnownSent
            }
        } catch is CancellationError {
            // Paused or stopped by the user. Save the latest checkpoint so
            // resuming picks up right where the search left off.
            if let report = last.value, report.checkpoint.tries > 0 {
                var latest = load(mnemonic: mnemonic, network: network)
                if latest.index == record.index, latest.spendHex == nil {
                    latest.checkpoint = report.checkpoint
                    latest.elapsedBeforePause = priorElapsed + report.elapsed
                    save(latest, mnemonic: mnemonic, network: network)
                }
            }
        } catch WalletError.feesUnavailable {
            errorMessage = "Couldn't load network fees. Try again."
        } catch WalletError.broadcastRejected {
            holdsResult = false
            errorMessage = "The network did not take the payment. The bitcoin is still in the vault. Try again later."
        } catch {
            holdsResult = false
            errorMessage = (error as? LocalizedError)?.errorDescription ?? "Couldn't move the bitcoin back. Try again."
        }
        isPreparingMoveBack = false
        await refresh()
    }

    static let notKnownSent = "Couldn't reach the server, so the payment may not have gone out. Try again."

    private func searched(_ progress: VaultSearchProgress) {
        guard isSearching, var current = status, case .opening = current.stage else { return }
        let total = progress.resumedFrom + progress.tries
        current.stage = .opening(tries: total)
        status = current
        // Reports can arrive after the spend: the board it ended on stays.
        guard search?.isFound == false else { return }
        search?.lanes = progress.piecesByThread
        search?.tries = progress.tries
        search?.resumedFrom = progress.resumedFrom
        search?.elapsed = progress.elapsed
        search?.triesPerSecond = progress.triesPerSecond

        // Periodically save the checkpoint so a sudden suspension loses at most seconds.
        if let ctx = activeSearchContext, progress.checkpoint.tries > 0,
           Date().timeIntervalSince(lastCheckpointSavedAt) >= Self.checkpointSaveInterval {
            lastCheckpointSavedAt = Date()
            var record = load(mnemonic: ctx.mnemonic, network: ctx.network)
            if record.spendHex == nil, progress.checkpoint.tries > (record.checkpoint?.tries ?? 0) {
                record.checkpoint = progress.checkpoint
                record.elapsedBeforePause = ctx.priorElapsed + progress.elapsed
                save(record, mnemonic: ctx.mnemonic, network: ctx.network)
            }
        }
    }

    /// Works the estimate out again from new rates without holding up the
    /// screen: the last one stays shown until the new one is in, and one
    /// that cannot be loaded leaves it in place.
    private func renewEstimate(for vault: Vault, mnemonic: String, network: BitcoinNetwork) {
        guard renewingEstimate == nil else { return }
        renewingEstimate = Task { [weak self] in
            guard let self else { return }
            defer { self.renewingEstimate = nil }
            guard let estimate = await self.estimateFee(for: vault, network: network),
                  let wallet = self.wallet, wallet.mnemonic == mnemonic, wallet.network == network,
                  // Cleared meanwhile: the vault was used up and the next one starts afresh.
                  self.feeEstimate != nil else { return }
            self.feeEstimate = estimate
            // On screen at once, unless the vault moved on or its fee was decided meanwhile.
            guard var current = self.status, current.address == vault.address,
                  current.stage == .protected || current.stage == .movingIn,
                  self.load(mnemonic: mnemonic, network: network).fee == nil,
                  current.fee != estimate else { return }
            current.fee = estimate
            self.status = current
        }
    }

    /// The rates the estimate on screen came from, while they are recent enough to pay by.
    private func recentRates(for network: BitcoinNetwork) -> FeeRates? {
        guard let known = knownRates, known.network == network,
              (0...Self.ratesMaxAge).contains(Date().timeIntervalSince(known.at)) else { return nil }
        return known.rates
    }

    /// The recent rates, or the server's: asked only when there are none.
    private func ratesForMovingBack(from wallet: WalletManager, network: BitcoinNetwork) async throws -> FeeRates {
        if let recent = recentRates(for: network) { return recent }
        let rates = try await wallet.loadFeeRates()
        // Another network's fees, if the wallet was switched while it was asked.
        guard wallet.network == network else { throw WalletError.feesUnavailable }
        knownRates = (rates, network, Date())
        return rates
    }

    private func estimateFee(for vault: Vault, network: BitcoinNetwork) async -> UInt64? {
        guard let wallet, let rates = try? await ratesForMovingBack(from: wallet, network: network) else { return nil }
        moveInFee = UInt64((max(rates.normal, FeeRates.floorSatPerVb) * Self.moveInVirtualSize).rounded(.up))
        guard let destination = try? await wallet.engine.receiveAddress().address,
              let size = try? vault.spendVirtualSize(to: .address(destination)) else { return nil }
        return UInt64((max(rates.fast, Self.minimumFeeRate) * Double(size)).rounded(.up))
    }

    // MARK: - The vault and what is kept about it

    /// What has to outlive the app for the vault in use: which vault it is,
    /// its chosen level, and, once moving back has begun, its one spend and
    /// any saved search checkpoint.
    private struct Record: Codable, Equatable {
        var index = 0
        var level: VaultLevel?
        var destination: String?
        var fee: UInt64?
        var spendHex: String?
        var checkpoint: VaultSearchCheckpoint?
        var elapsedBeforePause: TimeInterval?
    }

    private func currentVault() -> Vault? {
        guard let wallet, let mnemonic = wallet.mnemonic else { return nil }
        let record = load(mnemonic: mnemonic, network: wallet.network)
        let activeLevel: VaultLevel
        if let status {
            activeLevel = status.level
        } else {
            activeLevel = selectedLevel
        }
        return vault(mnemonic: mnemonic, network: wallet.network, index: record.index, level: activeLevel)
    }

    private func vault(mnemonic: String, network: BitcoinNetwork, index: Int, level: VaultLevel) -> Vault? {
        let key = "\(Self.walletTag(mnemonic)).\(network.rawValue).\(index).\(level.rawValue)"
        if let cached = made[key] { return cached }
        guard let vaultNetwork = VaultNetwork(rawValue: network.rawValue),
              let vault = try? Vault(
                  entropy: Self.entropy(mnemonic: mnemonic, network: network, index: index),
                  level: level, network: vaultNetwork
              ) else { return nil }
        if made.count > 16 { made.removeAll(keepingCapacity: true) }
        made[key] = vault
        return vault
    }

    /// The 32 bytes a vault is made from: the wallet's words, the network and
    /// the vault's number, through HKDF-SHA256. Version 1; never change it,
    /// or the words stop bringing old vaults back.
    static func entropy(mnemonic: String, network: BitcoinNetwork, index: Int) -> Data {
        let key = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: Data(mnemonic.utf8)),
            salt: Data("felt quantum vault v1".utf8),
            info: Data("\(network.rawValue)/\(index)".utf8),
            outputByteCount: 32
        )
        return key.withUnsafeBytes { Data($0) }
    }

    /// Tells one wallet's records from another's without saying anything
    /// about its words.
    private static func walletTag(_ mnemonic: String) -> String {
        SHA256.hash(data: Data(("felt vault record|" + mnemonic).utf8))
            .prefix(8).map { String(format: "%02x", $0) }.joined()
    }

    private func storageKey(mnemonic: String, network: BitcoinNetwork) -> String {
        "vault.v1.\(network.rawValue).\(Self.walletTag(mnemonic))"
    }

    private func load(mnemonic: String, network: BitcoinNetwork) -> Record {
        guard let data = UserDefaults.standard.data(forKey: storageKey(mnemonic: mnemonic, network: network)),
              let record = try? JSONDecoder().decode(Record.self, from: data) else { return Record() }
        return record
    }

    private func save(_ record: Record, mnemonic: String, network: BitcoinNetwork) {
        guard let data = try? JSONEncoder().encode(record) else { return }
        UserDefaults.standard.set(data, forKey: storageKey(mnemonic: mnemonic, network: network))
    }

    private static func data(hex: String) -> Data? {
        guard hex.count % 2 == 0 else { return nil }
        var bytes: [UInt8] = []
        bytes.reserveCapacity(hex.count / 2)
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            guard let byte = UInt8(hex[index..<next], radix: 16) else { return nil }
            bytes.append(byte)
            index = next
        }
        return Data(bytes)
    }
}

/// The newest report from the search threads, read once the spend is back.
private final class LastReport: @unchecked Sendable {
    private let lock = NSLock()
    private var report: VaultSearchProgress?
    func keep(_ report: VaultSearchProgress) { lock.lock(); self.report = report; lock.unlock() }
    var value: VaultSearchProgress? { lock.lock(); defer { lock.unlock() }; return report }
}
