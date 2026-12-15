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

    /// Vault strength: level 80 is Espresso's default (1 in 2^80 per try).
    nonisolated static let level: VaultLevel = .level80
    /// How many consecutive unused Level 80 vault indices discovery walks past
    /// before deciding there are no further vaults, matching BIP84's stop gap.
    /// Keeps an abandoned or retired index from hiding vaults funded after it.
    nonisolated static let stopGap = 20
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
    @Published private(set) var moveInFee: UInt64?

    /// What the wallet has to hold before it can move in: the least the vault
    /// takes, and the fee of the payment that moves it in.
    var amountNeededToMoveIn: UInt64 {
        minimumAmount + (moveInFee ?? 0)
    }

    /// The vault as the screens draw it. `nil` while no bitcoin is in it.
    @Published private(set) var status: VaultStatus?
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
    /// True while `refreshForRestore(wallet:)` is inspecting the vault during
    /// onboarding, so queued Combine refreshes cannot clear `status`.
    private var isRefreshingForRestore = false
    /// The wallet and network `usedAddresses` belong to.
    private var usedOwner = ""
    /// The spend went out in this session, so its result stays on screen
    /// until Done instead of the vault quietly making way for the next one.
    private var holdsResult = false
    @Published private(set) var feeEstimate: UInt64?
    /// New rates being asked for while the last estimate stays on screen.
    private var renewingEstimate: Task<Void, Never>?
    /// The going fees as the server last gave them, the network they are for,
    /// and when (monotonic clock). The estimate on screen is worked out from
    /// them, and moving back uses the same rates while they are recent, so the
    /// tap pays what the screen said and does not wait on the server again.
    private var knownRates: (rates: FeeRates, network: BitcoinNetwork, at: ContinuousClock.Instant)?
    /// How old those fees may be and still be what moving back pays: about
    /// one block. Older, the server is asked again.
    static let ratesMaxAge: TimeInterval = 10 * 60
    private var made: [String: Vault] = [:]
    private var lastCheckpointSavedAt: ContinuousClock.Instant?
    /// Monotonic counter bumped on every refresh start, moveBack start, and
    /// cache clear so stale async refreshes never overwrite live state.
    private var refreshGeneration: UInt64 = 0
    /// Identifies the active `moveBack` task so a cancelled task's tail never
    /// clears a newer task's handle.
    private var activeMoveBackID: UUID?
    /// Context of the active search so periodic checkpoints save to the right wallet record.
    private var activeSearchContext: (mnemonic: String, network: BitcoinNetwork, priorElapsed: TimeInterval)?
    private let recordStore: VaultRecordStore

    init(recordStore: VaultRecordStore = VaultRecordStore()) {
        self.recordStore = recordStore
    }

    /// True when the active wallet has a signed vault spend saved locally on
    /// any network that has not yet been observed on the chain.
    var hasUnbroadcastVaultSpend: Bool {
        guard let wallet, let mnemonic = wallet.mnemonic else { return false }
        for network in BitcoinNetwork.allCases {
            let record = load(mnemonic: mnemonic, network: network)
            guard record.spendHex != nil else { continue }
            if network == wallet.network {
                if status?.spendID == nil { return true }
            } else {
                return true
            }
        }
        return false
    }

    /// Drops in-memory derived vault instances, active state, and cached scan
    /// markers (used when replacing or switching wallets or networks).
    func clearMemoryCache() {
        refreshGeneration &+= 1
        activeMoveBackID = nil
        moveBackTask?.cancel()
        moveBackTask = nil
        renewingEstimate?.cancel()
        renewingEstimate = nil
        isSearching = false
        isSending = false
        isPreparingMoveBack = false
        holdsResult = false
        status = nil
        emptyAt = nil
        moves = [:]
        search = nil
        errorMessage = nil
        feeEstimate = nil
        moveInFee = nil
        knownRates = nil
        lastCheckpointSavedAt = nil
        made.removeAll()
        earlierChecked.removeAll()
        matchedEarlierScripts.removeAll()
        gapScanned = nil
        usedAddresses.removeAll()
        usedOwner = ""
        activeSearchContext = nil
        EspressoChecks.shared.use(owner: nil, network: .bitcoin)
    }

    /// Wipes all locally stored vault records, trips, and in-memory vault state.
    /// Called when the user deletes or replaces the wallet on this device.
    func clearAll() {
        clearMemoryCache()
        recordStore.clearAll()
    }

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

    /// Reads the vault's state from the wallet's record of its payments.
    func refresh() async {
        guard !isRefreshingForRestore else { return }
        await refresh(includeOnboarding: false)
    }

    /// Reads the vault's state during a restore scan (while onboarding is still
    /// up) and returns the sats currently held in or returning from the vault
    /// that are not yet counted in `wallet.balance`.
    func refreshForRestore(wallet: WalletManager) async -> UInt64 {
        attach(to: wallet)
        isRefreshingForRestore = true
        defer { isRefreshingForRestore = false }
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
        refreshGeneration &+= 1
        let generation = refreshGeneration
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
            guard generation == refreshGeneration, wallet.mnemonic == mnemonic, wallet.network == network else { return }
        }
        let coinsByScript: [Data: ScriptCoin]
        do {
            coinsByScript = try await wallet.engine.p2wshCoins()
        } catch {
            // Not known: nothing is offered until it is.
            if generation == refreshGeneration { emptyAt = nil }
            return
        }
        guard generation == refreshGeneration, wallet.mnemonic == mnemonic, wallet.network == network else { return }

        await registerEarlierVaults(
            mnemonic: mnemonic, network: network, below: record.index,
            owner: owner, seen: seen, coinsByScript: coinsByScript, wallet: wallet
        )
        guard generation == refreshGeneration, wallet.mnemonic == mnemonic, wallet.network == network else { return }

        // Subtract scripts already matched to earlier vaults so lookahead stops
        // as soon as no unexplained P2WSH coins remain.
        let earlierScripts = matchedEarlierScripts[owner] ?? []
        let unmatchedCoins = earlierScripts.isEmpty
            ? coinsByScript
            : coinsByScript.filter { !earlierScripts.contains($0.key) }

        let startIndex = record.index
        let holdsResultSnapshot = holdsResult
        let currentStartVault = vault(mnemonic: mnemonic, network: network, index: startIndex)
        let currentCoin = currentStartVault.flatMap { unmatchedCoins[$0.scriptPubKey] }
        let scan: ForwardScanResult
        if let currentStartVault, let currentCoin,
           currentCoin.spentBy == nil || !currentCoin.isSpendConfirmed || holdsResultSnapshot {
            scan = ForwardScanResult(
                passedOver: [],
                active: DiscoveredVault(index: startIndex, vault: currentStartVault, coin: currentCoin),
                nextIndex: startIndex,
                exhaustedGap: false
            )
        } else if currentCoin == nil,
                  let cached = gapScanned,
                  cached.owner == owner, cached.index == startIndex, cached.transactions == seen {
            scan = ForwardScanResult(passedOver: [], active: nil, nextIndex: startIndex, exhaustedGap: true)
        } else if unmatchedCoins.isEmpty {
            scan = ForwardScanResult(passedOver: [], active: nil, nextIndex: startIndex, exhaustedGap: false)
        } else {
            scan = await Task.detached(priority: .userInitiated) {
                Self.scanForward(
                    from: startIndex,
                    holdsResult: holdsResultSnapshot,
                    coinsByScript: unmatchedCoins
                ) { index in
                    if index == startIndex, let currentStartVault {
                        return currentStartVault
                    }
                    return Self.makeVault(mnemonic: mnemonic, network: network, index: index)
                }
            }.value
            guard generation == refreshGeneration, wallet.mnemonic == mnemonic, wallet.network == network else { return }
        }

        // Re-read the persisted record after awaiting so an in-flight move-back
        // checkpoint or index advance is never overwritten.
        let latestRecord = load(mnemonic: mnemonic, network: network)
        guard latestRecord.index == startIndex else { return }
        record = latestRecord

        for passed in scan.passedOver {
            note(VaultTrip(fundingID: passed.coin.txid, spendID: passed.coin.spentBy, held: passed.coin.amount, level: passed.vault.level),
                 mnemonic: mnemonic, network: network)
            if let spend = passed.coin.spentBy {
                EspressoChecks.shared.watch(
                    funding: passed.coin.txid, spend: spend, spendConfirmed: passed.coin.isSpendConfirmed,
                    spendHeight: height(spend, in: wallet)
                )
            }
            usedAddresses.insert(passed.vault.address)
            matchedEarlierScripts[owner, default: []].insert(passed.vault.scriptPubKey)
        }

        if scan.nextIndex != record.index {
            record = Record(index: scan.nextIndex)
            try? save(record, mnemonic: mnemonic, network: network)
            feeEstimate = nil
            moveInFee = nil
            gapScanned = nil
            if !isSearching, !isSending {
                search = nil
                if scan.active == nil {
                    status = nil
                }
            }
        }

        guard let active = scan.active else {
            if scan.exhaustedGap {
                gapScanned = (owner: owner, index: record.index, transactions: seen)
            }
            guard let vault = vault(mnemonic: mnemonic, network: network, index: record.index) else {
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
                    let estimated = await estimateFee(for: vault, network: network)
                    guard generation == refreshGeneration, wallet.mnemonic == mnemonic, wallet.network == network else { return }
                    feeEstimate = estimated
                } else if recentRates(for: network) == nil {
                    renewEstimate(for: vault, mnemonic: mnemonic, network: network)
                }
            }
            return
        }

        let vault = active.vault
        let coin = active.coin
        cacheVault(vault, mnemonic: mnemonic, network: network, index: active.index)
        emptyAt = nil
        note(VaultTrip(fundingID: coin.txid, spendID: coin.spentBy, held: coin.amount, level: vault.level),
             mnemonic: mnemonic, network: network)

        // From its spend on, Espresso can check the vault: kept, with
        // the payment in, for the vault screen and both receipts.
        if let spend = coin.spentBy {
            EspressoChecks.shared.watch(
                funding: coin.txid, spend: spend, spendConfirmed: coin.isSpendConfirmed,
                spendHeight: height(spend, in: wallet)
            )
        }

        if coin.spentBy == nil, !isSearching, !isSending,
           Self.clearInvalidSavedFee(in: &record, vault: vault, coin: coin, network: network) {
            try? save(record, mnemonic: mnemonic, network: network)
        }

        if !includeOnboarding, record.fee == nil, coin.spentBy == nil {
            if feeEstimate == nil {
                // The first estimate is waited for, so the screen opens with it.
                let estimated = await estimateFee(for: vault, network: network)
                guard generation == refreshGeneration, wallet.mnemonic == mnemonic, wallet.network == network else { return }
                feeEstimate = estimated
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
            guard generation == refreshGeneration, wallet.mnemonic == mnemonic, wallet.network == network else { return }
            payment = VaultStatus.Payment(id: id, sentAt: sentAt, fee: fee, usualWait: wait)
        }
        // Re-check live search/send guards after async awaits so an overlapping
        // refresh never clobbers `.opening` or `.sending`.
        guard generation == refreshGeneration else { return }
        if coin.spentBy == nil && (isSearching || isSending) { return }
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
    }

    struct DiscoveredVault: Sendable {
        let index: Int
        let vault: Vault
        let coin: ScriptCoin
    }

    struct ForwardScanResult: Sendable {
        /// Confirmed-spent vaults at indices >= startIndex that were walked past.
        let passedOver: [DiscoveredVault]
        /// The active vault (unspent, pending, or movedOut while `holdsResult`), if any.
        let active: DiscoveredVault?
        /// The index the vault record should store after this scan.
        let nextIndex: Int
        /// True when lookahead hit `stopGap` consecutive misses with unexplained P2WSH coins still present.
        let exhaustedGap: Bool
    }

    /// Walks Level 80 vault indices from `startIndex`, skipping up to `stopGap`
    /// consecutive unused indices so a gap (for example a retired vault level)
    /// never hides vaults funded after it.
    nonisolated static func scanForward(
        from startIndex: Int,
        holdsResult: Bool,
        coinsByScript: [Data: ScriptCoin],
        stopGap: Int = VaultManager.stopGap,
        deriveVault: (Int) -> Vault?
    ) -> ForwardScanResult {
        guard !coinsByScript.isEmpty else {
            return ForwardScanResult(passedOver: [], active: nil, nextIndex: startIndex, exhaustedGap: false)
        }
        var remaining = coinsByScript
        var passedOver: [DiscoveredVault] = []
        var probe = startIndex
        var consecutiveMisses = 0
        var lastMatchedIndex: Int?

        while !remaining.isEmpty && consecutiveMisses < stopGap {
            guard let vault = deriveVault(probe) else { break }
            if let coin = remaining.removeValue(forKey: vault.scriptPubKey) {
                consecutiveMisses = 0
                lastMatchedIndex = probe
                let entry = DiscoveredVault(index: probe, vault: vault, coin: coin)
                let shouldHold = holdsResult && probe == startIndex
                if coin.spentBy != nil, coin.isSpendConfirmed, !shouldHold {
                    passedOver.append(entry)
                    probe += 1
                    continue
                }
                return ForwardScanResult(
                    passedOver: passedOver,
                    active: entry,
                    nextIndex: probe,
                    exhaustedGap: false
                )
            }
            consecutiveMisses += 1
            probe += 1
        }

        let nextIndex = lastMatchedIndex.map { $0 + 1 } ?? startIndex
        let exhaustedGap = !remaining.isEmpty && consecutiveMisses >= stopGap
        return ForwardScanResult(
            passedOver: passedOver,
            active: nil,
            nextIndex: nextIndex,
            exhaustedGap: exhaustedGap
        )
    }

    /// Last transaction snapshot and index checked by `registerEarlierVaults`, per owner.
    private var earlierChecked: [String: (below: Int, transactions: [WalletTransaction])] = [:]
    /// ScriptPubKeys already matched to earlier vaults below `record.index`, per owner.
    private var matchedEarlierScripts: [String: Set<Data>] = [:]
    /// Last transaction snapshot for which a full gap scan at `index` found nothing.
    private var gapScanned: (owner: String, index: Int, transactions: [WalletTransaction])?

    /// The vaults this wallet used before the current one, looked for once
    /// per wallet transaction snapshot: each one's trip is kept, so its payments
    /// read as vault moves (a vault used before trips were kept, or one found
    /// again after a restore), and on Bitcoin's main network it is handed to
    /// `EspressoChecks` so its receipts show Espresso's check too.
    ///
    /// Indices below `index` that have no Level 80 coin (for example a gap left
    /// by a retired level) are skipped cleanly instead of re-checking on every
    /// refresh until the wallet's transactions actually change.
    private func registerEarlierVaults(
        mnemonic: String,
        network: BitcoinNetwork,
        below index: Int,
        owner: String,
        seen: [WalletTransaction],
        coinsByScript: [Data: ScriptCoin],
        wallet: WalletManager
    ) async {
        guard index > 0 else { return }
        if let checked = earlierChecked[owner], checked.below == index, checked.transactions == seen {
            return
        }
        guard !coinsByScript.isEmpty else {
            earlierChecked[owner] = (below: index, transactions: seen)
            return
        }
        let found: [DiscoveredVault] = await Task.detached(priority: .userInitiated) {
            var matches: [DiscoveredVault] = []
            for earlier in 0..<index {
                guard let vault = Self.makeVault(mnemonic: mnemonic, network: network, index: earlier),
                      let coin = coinsByScript[vault.scriptPubKey] else { continue }
                matches.append(DiscoveredVault(index: earlier, vault: vault, coin: coin))
            }
            return matches
        }.value
        guard wallet.mnemonic == mnemonic, wallet.network == network else { return }

        for entry in found {
            usedAddresses.insert(entry.vault.address)
            matchedEarlierScripts[owner, default: []].insert(entry.vault.scriptPubKey)
            note(VaultTrip(fundingID: entry.coin.txid, spendID: entry.coin.spentBy, held: entry.coin.amount, level: entry.vault.level),
                 mnemonic: mnemonic, network: network)
            if EspressoChecks.shared.isFollowing, let spend = entry.coin.spentBy {
                EspressoChecks.shared.watch(
                    funding: entry.coin.txid, spend: spend, spendConfirmed: entry.coin.isSpendConfirmed,
                    spendHeight: height(spend, in: wallet)
                )
            }
        }
        earlierChecked[owner] = (below: index, transactions: seen)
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
            level: Self.level
        ))
    }

    /// True for a payment into or out of one of this wallet's vaults: never
    /// an arrival, whatever its direction.
    func isMove(_ txid: String) -> Bool { moves[txid] != nil }

    /// Keeps a trip, or what was learned about one, and shows it.
    private func note(_ trip: VaultTrip, mnemonic: String, network: BitcoinNetwork) {
        guard let trips = VaultMove.noting(trip, in: loadTrips(mnemonic: mnemonic, network: network)) else { return }
        if let data = try? JSONEncoder().encode(trips) {
            try? recordStore.write(data, key: tripsKey(mnemonic: mnemonic, network: network))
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
        guard let data = recordStore.read(key: tripsKey(mnemonic: mnemonic, network: network)),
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
    /// Also checks prior vault indices `0..<record.index` on cold launch before
    /// the first async refresh populates `usedAddresses`, so a spent vault can
    /// never be funded a second time right after opening the app.
    func isUsedVault(_ address: String) -> Bool {
        if usedAddresses.contains(address) { return true }
        guard Self.isLikelyP2WSHAddress(address),
              let wallet, let mnemonic = wallet.mnemonic else { return false }
        let network = wallet.network
        let record = load(mnemonic: mnemonic, network: network)
        guard record.index > 0 else { return false }
        let owner = "\(Self.walletTag(mnemonic)).\(network.rawValue)"
        if usedOwner != owner {
            usedOwner = owner
            usedAddresses = []
        }
        for earlier in 0..<record.index {
            if let prior = vault(mnemonic: mnemonic, network: network, index: earlier),
               prior.address == address {
                usedAddresses.insert(address)
                return true
            }
        }
        return false
    }

    private static func isLikelyP2WSHAddress(_ address: String) -> Bool {
        let lower = address.lowercased()
        return (lower.hasPrefix("bc1q") || lower.hasPrefix("tb1q") || lower.hasPrefix("bcrt1q"))
            && lower.count >= 60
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
        refreshGeneration &+= 1
        errorMessage = nil
        // Said at once: the fees, and the wallet's turn with the server, may
        // be waited on before the search has anything to show.
        isPreparingMoveBack = true
        let moveID = UUID()
        activeMoveBackID = moveID
        moveBackTask = Task { [weak self] in
            await self?.runMoveBack(wallet: wallet, mnemonic: mnemonic)
            guard let self, self.activeMoveBackID == moveID else { return }
            self.isPreparingMoveBack = false
            self.moveBackTask = nil
            self.activeMoveBackID = nil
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

    /// Keep a move-out's finish on screen when its block confirms while the
    /// vault screen is open, even if the screen was left and reopened mid-move.
    func holdResultWhileWatching() {
        if status?.stage == .movingOut { holdsResult = true }
    }

    /// The result has been seen.
    func finish() {
        holdsResult = false
        search = nil
        Task { await refresh() }
    }

    private func runMoveBack(wallet: WalletManager, mnemonic: String) async {
        let network = wallet.network
        var record = load(mnemonic: mnemonic, network: network)
        guard let vault = vault(mnemonic: mnemonic, network: network, index: record.index),
              let coin = try? await wallet.engine.coin(paying: vault.scriptPubKey),
              wallet.mnemonic == mnemonic, wallet.network == network, !Task.isCancelled,
              coin.spentBy == nil, coin.isConfirmed else { return }
        let last = LastReport()
        var priorElapsed = record.elapsedBeforePause ?? 0
        var pausedForThermal = false
        var checkpointBgTask: UIBackgroundTaskIdentifier = .invalid
        defer {
            if checkpointBgTask != .invalid {
                UIApplication.shared.endBackgroundTask(checkpointBgTask)
                checkpointBgTask = .invalid
            }
        }
        do {
            let funding = try VaultFunding(txid: coin.txid, vout: coin.vout, amount: coin.amount)
            if Self.clearInvalidSavedFee(in: &record, vault: vault, coin: coin, network: network) {
                try? save(record, mnemonic: mnemonic, network: network)
            }
            priorElapsed = record.elapsedBeforePause ?? 0
            // Where it pays and what it pays in fees are decided once and
            // kept. Asking the engine again with the same answers gives the
            // same spend, byte for byte, so a search that was paused can be
            // resumed without ever making a second, different spend.
            if record.destination == nil || record.fee == nil {
                let rates = try await ratesForMovingBack(from: wallet, network: network)
                guard wallet.mnemonic == mnemonic, wallet.network == network, !Task.isCancelled else { return }
                let destination: String
                if let existing = record.destination {
                    destination = existing
                } else {
                    let previewAddress = try await wallet.engine.receiveAddress().address
                    guard wallet.mnemonic == mnemonic, wallet.network == network, !Task.isCancelled else { return }
                    let previewSize = try vault.spendVirtualSize(to: .address(previewAddress))
                    guard let previewFee = Self.feeSats(
                        rate: rates.fast, floor: Self.minimumFeeRate, virtualSize: Double(previewSize)
                    ) else {
                        throw WalletError.feesUnavailable
                    }
                    // Check spendability before reserving a dedicated address so a
                    // refused request (e.g. fee >= amount) never consumes one.
                    try vault.requireSpendable(funding: funding, to: .address(previewAddress), fee: previewFee)
                    destination = try await wallet.reserveVaultReceiveAddress().address
                    guard wallet.mnemonic == mnemonic, wallet.network == network, !Task.isCancelled else { return }
                }
                let size = try vault.spendVirtualSize(to: .address(destination))
                guard let fee = Self.feeSats(
                    rate: rates.fast, floor: Self.minimumFeeRate, virtualSize: Double(size)
                ) else {
                    throw WalletError.feesUnavailable
                }
                try vault.requireSpendable(funding: funding, to: .address(destination), fee: fee)
                record.destination = destination
                record.fee = fee
                try save(record, mnemonic: mnemonic, network: network)
            } else if record.spendHex == nil, let destination = record.destination, let fee = record.fee {
                try vault.requireSpendable(funding: funding, to: .address(destination), fee: fee)
            }
            guard let destination = record.destination, let fee = record.fee else { return }
            guard wallet.mnemonic == mnemonic, wallet.network == network, !Task.isCancelled else { return }

            let raw: Data
            var resolvedSpendID = record.spendID
            if let kept = record.spendHex.flatMap(Self.data(hex:)) {
                // Found before but not known to have gone out: the same spend again.
                raw = kept
                if let keptSpendID = resolvedSpendID {
                    note(VaultTrip(fundingID: coin.txid, spendID: keptSpendID, held: coin.amount, level: vault.level),
                         mnemonic: mnemonic, network: network)
                }
            } else {
                // If the app moved to the background while loading fees, do not
                // start a background CPU search.
                guard UIApplication.shared.applicationState != .background else { return }
                let resumeCheckpoint = record.checkpoint
                let resumedTries = resumeCheckpoint?.tries ?? 0
                isSearching = true
                lastCheckpointSavedAt = ContinuousClock.now
                activeSearchContext = (mnemonic, network, priorElapsed)
                search = .starting(level: vault.level, resumedFrom: resumedTries, priorElapsed: priorElapsed)
                UIApplication.shared.isIdleTimerDisabled = true
                // Pause and checkpoint synchronously on background with a UIKit
                // background-task assertion so iOS gives us time to save progress.
                let backgroundObserver = NotificationCenter.default.addObserver(
                    forName: UIApplication.didEnterBackgroundNotification,
                    object: nil,
                    queue: .main
                ) { [weak self] _ in
                    MainActor.assumeIsolated {
                        if checkpointBgTask == .invalid {
                            checkpointBgTask = UIApplication.shared.beginBackgroundTask(withName: "vault-checkpoint") {
                                if checkpointBgTask != .invalid {
                                    UIApplication.shared.endBackgroundTask(checkpointBgTask)
                                    checkpointBgTask = .invalid
                                }
                            }
                        }
                        self?.pauseSearch()
                    }
                }
                // Pause cleanly if the device reaches critical thermal state.
                let thermalObserver = NotificationCenter.default.addObserver(
                    forName: ProcessInfo.thermalStateDidChangeNotification,
                    object: nil,
                    queue: .main
                ) { [weak self] _ in
                    MainActor.assumeIsolated {
                        guard ProcessInfo.processInfo.thermalState == .critical else { return }
                        pausedForThermal = true
                        self?.pauseSearch()
                    }
                }
                defer {
                    NotificationCenter.default.removeObserver(backgroundObserver)
                    NotificationCenter.default.removeObserver(thermalObserver)
                    isSearching = false
                    activeSearchContext = nil
                    UIApplication.shared.isIdleTimerDisabled = false
                    // A search that was paused or failed leaves nothing to show.
                    if search?.isFound != true { search = nil }
                }
                isPreparingMoveBack = false
                status = VaultStatus(
                    stage: .opening(tries: resumedTries), amount: coin.amount, fee: fee, address: vault.address,
                    level: vault.level,
                    expectedTries: vault.level.expectedTries, forgeryBits: vault.level.forgeryBits,
                    inHeight: height(coin.txid, in: wallet)
                )
                let options = VaultSpendOptions(resumeFrom: resumeCheckpoint)
                let spend = try await vault.spend(
                    funding: funding, to: .address(destination), fee: fee, options: options
                ) { [weak self] progress in
                    last.keep(progress)
                    Task { @MainActor in self?.searched(progress) }
                }
                guard wallet.mnemonic == mnemonic, wallet.network == network, !Task.isCancelled else {
                    throw CancellationError()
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
                resolvedSpendID = spend.txid
                // Kept before it is sent. From here on this is the vault's one spend.
                // Refuse to broadcast if persisting this record fails, so we never
                // risk signing a second conflicting spend later.
                record.spendHex = spend.rawTransactionHex
                record.spendID = spend.txid
                record.checkpoint = nil
                record.elapsedBeforePause = nil
                try save(record, mnemonic: mnemonic, network: network)
                // Known as a move back before the wallet first sees it, so
                // it never arrives as a payment received.
                note(VaultTrip(fundingID: coin.txid, spendID: spend.txid, held: coin.amount, level: vault.level),
                     mnemonic: mnemonic, network: network)
            }

            guard wallet.mnemonic == mnemonic, wallet.network == network, !Task.isCancelled else { return }

            // Shown as on its way only once the server has taken it: until
            // then it may never leave this phone (no network, say), and the
            // screen says it is being sent, with nothing to press.
            isSending = true
            defer { isSending = false }
            isPreparingMoveBack = false
            status = VaultStatus(
                stage: .sending, amount: coin.amount, fee: fee, address: vault.address,
                level: vault.level,
                expectedTries: vault.level.expectedTries, forgeryBits: vault.level.forgeryBits,
                inHeight: height(coin.txid, in: wallet)
            )
            var broadcastBgTask = UIApplication.shared.beginBackgroundTask(withName: "vault-broadcast") {
                // System will terminate the assertion if the broadcast stalls too long.
            }
            defer {
                if broadcastBgTask != .invalid {
                    UIApplication.shared.endBackgroundTask(broadcastBgTask)
                    broadcastBgTask = .invalid
                }
            }
            switch try await wallet.broadcastVaultRaw(raw, expectedNetwork: network) {
            case .sent(let txid):
                guard wallet.mnemonic == mnemonic, wallet.network == network else { return }
                let finalSpendID = resolvedSpendID ?? txid
                note(VaultTrip(fundingID: coin.txid, spendID: finalSpendID, held: coin.amount, level: vault.level),
                     mnemonic: mnemonic, network: network)
                holdsResult = true
                PaymentNotifier.shared.vaultMoveSent(
                    txid: finalSpendID,
                    amount: coin.amount > fee ? coin.amount - fee : 0
                )
                if status?.stage == .sending {
                    status = VaultStatus(
                        stage: .movingOut, spendID: finalSpendID, amount: coin.amount, fee: fee, address: vault.address,
                        level: vault.level,
                        expectedTries: vault.level.expectedTries, forgeryBits: vault.level.forgeryBits,
                        inHeight: height(coin.txid, in: wallet)
                    )
                }
                isSending = false
                if wallet.receiveAddress?.address == destination {
                    await wallet.loadReceiveAddress()
                }
                guard wallet.mnemonic == mnemonic, wallet.network == network else { return }
                await wallet.sync()
            case .unconfirmed:
                guard wallet.mnemonic == mnemonic, wallet.network == network else { return }
                // It may never have left this phone, so it is not shown as on
                // its way. The same bytes are sent the next time.
                holdsResult = false
                search = nil
                errorMessage = Self.notKnownSent
            }
        } catch is CancellationError {
            // Paused or stopped by the user. Save the latest checkpoint only if
            // this wallet and network are still active (never resurrect after delete/switch).
            if wallet.mnemonic == mnemonic, wallet.network == network,
               let report = last.value, report.checkpoint.tries > 0 {
                var latest = load(mnemonic: mnemonic, network: network)
                if latest.index == record.index, latest.spendHex == nil {
                    latest.checkpoint = report.checkpoint
                    latest.elapsedBeforePause = priorElapsed + report.elapsed
                    try? save(latest, mnemonic: mnemonic, network: network)
                }
            }
            if pausedForThermal, wallet.mnemonic == mnemonic, wallet.network == network {
                errorMessage = "Paused while your iPhone cools down. You can resume anytime."
            }
        } catch WalletError.feesUnavailable {
            search = nil
            errorMessage = "Couldn't load network fees. Try again."
        } catch WalletError.storage {
            holdsResult = false
            search = nil
            errorMessage = "Couldn't save vault state to this device. Free up storage space and try again."
        } catch WalletError.broadcastRejected {
            holdsResult = false
            search = nil
            errorMessage = "The network did not take the payment. The bitcoin is still in the vault. Try again later."
        } catch {
            holdsResult = false
            search = nil
            errorMessage = (error as? LocalizedError)?.errorDescription ?? "Couldn't move the bitcoin back. Try again."
        }
        isPreparingMoveBack = false
        if wallet.mnemonic == mnemonic, wallet.network == network {
            await refresh()
        }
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
        let now = ContinuousClock.now
        let elapsedSinceSave = lastCheckpointSavedAt.map { $0.duration(to: now) } ?? .seconds(Self.checkpointSaveInterval)
        if let ctx = activeSearchContext, progress.checkpoint.tries > 0,
           elapsedSinceSave >= .seconds(Self.checkpointSaveInterval) {
            lastCheckpointSavedAt = now
            var record = load(mnemonic: ctx.mnemonic, network: ctx.network)
            if record.spendHex == nil, progress.checkpoint.tries > (record.checkpoint?.tries ?? 0) {
                record.checkpoint = progress.checkpoint
                record.elapsedBeforePause = ctx.priorElapsed + progress.elapsed
                try? save(record, mnemonic: ctx.mnemonic, network: ctx.network)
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
        guard let known = knownRates, known.network == network else { return nil }
        let elapsed = known.at.duration(to: ContinuousClock.now)
        guard elapsed >= .zero, elapsed <= .seconds(Self.ratesMaxAge) else { return nil }
        return known.rates
    }

    /// The recent rates, or the server's: asked only when there are none.
    private func ratesForMovingBack(from wallet: WalletManager, network: BitcoinNetwork) async throws -> FeeRates {
        if let recent = recentRates(for: network) { return recent }
        let rates = try await wallet.loadFeeRates()
        // Another network's fees, if the wallet was switched while it was asked.
        guard wallet.network == network else { throw WalletError.feesUnavailable }
        knownRates = (rates, network, ContinuousClock.now)
        return rates
    }

    private func estimateFee(for vault: Vault, network: BitcoinNetwork) async -> UInt64? {
        guard let wallet, let rates = try? await ratesForMovingBack(from: wallet, network: network) else { return nil }
        guard wallet.network == network else { return nil }
        let nextMoveInFee = Self.feeSats(
            rate: rates.normal, floor: FeeRates.floorSatPerVb, virtualSize: Self.moveInVirtualSize
        )
        guard let destination = try? await wallet.engine.receiveAddress().address,
              wallet.network == network,
              let size = try? vault.spendVirtualSize(to: .address(destination)) else { return nil }
        moveInFee = nextMoveInFee
        return Self.feeSats(rate: rates.fast, floor: Self.minimumFeeRate, virtualSize: Double(size))
    }

    /// Drops a saved move-back fee before any spend exists when the vault
    /// engine refuses it (for example an early build saved a fee as large as
    /// the coin before checking spendability), or when a Signet record with no
    /// search progress carries a fee above Signet's rate ceiling.
    ///
    /// Never modifies a record that already holds a built spend (`spendHex`)
    /// or a paused search whose fee is still spendable.
    @discardableResult
    private static func clearInvalidSavedFee(
        in record: inout Record,
        vault: Vault,
        coin: ScriptCoin,
        network: BitcoinNetwork
    ) -> Bool {
        guard coin.spentBy == nil, record.spendHex == nil,
              let fee = record.fee,
              let funding = try? VaultFunding(txid: coin.txid, vout: coin.vout, amount: coin.amount) else {
            return false
        }
        guard let destination = record.destination else {
            record.fee = nil
            record.checkpoint = nil
            record.elapsedBeforePause = nil
            return true
        }

        do {
            try vault.requireSpendable(funding: funding, to: .address(destination), fee: fee)
        } catch VaultError.addressNotUnderstood,
                VaultError.addressOnAnotherNetwork,
                VaultError.destinationNotStandard,
                VaultError.destinationIsTheVault {
            record.destination = nil
            record.fee = nil
            record.checkpoint = nil
            record.elapsedBeforePause = nil
            return true
        } catch {
            record.fee = nil
            record.checkpoint = nil
            record.elapsedBeforePause = nil
            return true
        }

        if network == .signet,
           (record.checkpoint?.tries ?? 0) == 0,
           let size = try? vault.spendVirtualSize(to: .address(destination)),
           let ceilingFee = Self.feeSats(
               rate: FeeRates.signetCeilingSatPerVb,
               floor: Self.minimumFeeRate,
               virtualSize: Double(size)
           ),
           fee > ceilingFee {
            record.fee = nil
            record.elapsedBeforePause = nil
            return true
        }

        return false
    }

    /// Computes an integer satoshi fee from a sat/vB rate and virtual size,
    /// clamping the rate to `[floor, FeeRates.maxSatPerVb]` so non-finite or
    /// extreme values never trap.
    static func feeSats(rate: Double, floor: Double, virtualSize: Double) -> UInt64? {
        guard rate.isFinite, virtualSize.isFinite, virtualSize > 0 else { return nil }
        let clampedRate = min(max(rate, floor), FeeRates.maxSatPerVb)
        let total = (clampedRate * virtualSize).rounded(.up)
        guard total.isFinite, total >= 0, total < Double(UInt64.max) else { return nil }
        return UInt64(total)
    }

    // MARK: - The vault and what is kept about it

    /// What has to outlive the app for the vault in use: which vault it is
    /// and, once moving back has begun, its one spend and any saved search
    /// checkpoint.
    private struct Record: Codable, Equatable {
        var index = 0
        var destination: String?
        var fee: UInt64?
        var spendHex: String?
        var spendID: String?
        var checkpoint: VaultSearchCheckpoint?
        var elapsedBeforePause: TimeInterval?
    }

    private func currentVault() -> Vault? {
        guard let wallet, let mnemonic = wallet.mnemonic else { return nil }
        let record = load(mnemonic: mnemonic, network: wallet.network)
        return vault(mnemonic: mnemonic, network: wallet.network, index: record.index)
    }

    private func vault(mnemonic: String, network: BitcoinNetwork, index: Int) -> Vault? {
        let key = vaultCacheKey(mnemonic: mnemonic, network: network, index: index)
        if let cached = made[key] { return cached }
        guard let vault = Self.makeVault(mnemonic: mnemonic, network: network, index: index) else { return nil }
        cacheVault(vault, mnemonic: mnemonic, network: network, index: index)
        return vault
    }

    private func vaultCacheKey(mnemonic: String, network: BitcoinNetwork, index: Int) -> String {
        "\(Self.walletTag(mnemonic)).\(network.rawValue).\(index).\(Self.level.rawValue)"
    }

    private func cacheVault(_ vault: Vault, mnemonic: String, network: BitcoinNetwork, index: Int) {
        let key = vaultCacheKey(mnemonic: mnemonic, network: network, index: index)
        if made.count > 16 { made.removeAll(keepingCapacity: true) }
        made[key] = vault
    }

    nonisolated static func makeVault(mnemonic: String, network: BitcoinNetwork, index: Int) -> Vault? {
        guard let vaultNetwork = VaultNetwork(rawValue: network.rawValue) else { return nil }
        return try? Vault(
            entropy: entropy(mnemonic: mnemonic, network: network, index: index),
            level: level,
            network: vaultNetwork
        )
    }

    /// The 32 bytes a vault is made from: the wallet's words, the network and
    /// the vault's number, through HKDF-SHA256. Version 1; never change it,
    /// or the words stop bringing old vaults back.
    nonisolated static func entropy(mnemonic: String, network: BitcoinNetwork, index: Int) -> Data {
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
        guard let data = recordStore.read(key: storageKey(mnemonic: mnemonic, network: network)),
              let record = try? JSONDecoder().decode(Record.self, from: data) else { return Record() }
        return record
    }

    private func save(_ record: Record, mnemonic: String, network: BitcoinNetwork) throws {
        do {
            let data = try JSONEncoder().encode(record)
            try recordStore.write(data, key: storageKey(mnemonic: mnemonic, network: network))
        } catch {
            throw WalletError.storage
        }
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
