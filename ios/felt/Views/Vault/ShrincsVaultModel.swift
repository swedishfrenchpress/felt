import Combine
import Foundation
import ShrincsKit
import SwiftUI

/// Which signing path a SHRINCS key pair takes to authorize a spend.
///
/// Every SHRINCS public key commits to both a compact stateful unbalanced XMSS
/// tree (leaves `q = 1...190`) and a stateless SPHINCS+ fallback subtree under
/// a single 32-byte `(pk_seed, pk_root)`.
enum ShrincsPath: Equatable, Hashable {
    /// Normal everyday spend using the next unused leaf `q` on the shallow spine.
    case stateful(leaf: Int)
    /// Emergency fallback after restoring a 12-word seed without the local counter.
    case statelessFallback

    var isStateless: Bool {
        if case .statelessFallback = self { true } else { false }
    }

    /// Signature bytes for the SHRINCS payload itself (before Simplicity budget padding).
    var signatureBytes: Int {
        switch self {
        case .stateful(let leaf):
            1_076 + min(leaf, 190) * 16
        case .statelessFallback:
            5_777
        }
    }

    /// Pruned Simplicity program bytes executed on Liquid (`satisfy_with_env`).
    var prunedProgramBytes: Int {
        switch self {
        case .stateful: 3_202
        case .statelessFallback: 7_420
        }
    }

    /// Typical signing latency on Apple Silicon.
    var signingDurationMs: Int {
        switch self {
        case .stateful: 38
        case .statelessFallback: 369
        }
    }

    /// Static Simplicity execution cost in milli-weight units.
    var costMWU: Int {
        switch self {
        case .stateful: 26_388_706
        case .statelessFallback: 51_451_322
        }
    }

    var shortLabel: String {
        switch self {
        case .stateful(let leaf): "Stateful, leaf \(leaf)"
        case .statelessFallback: "Stateless fallback"
        }
    }
}

/// Live or preview state of a Liquid SHRINCS Simplicity vault.
struct ShrincsVaultState: Equatable {
    enum Stage: Equatable {
        /// Deriving key & compiling the Simplicity contract.
        case loading
        /// Nothing locked yet; ready to move bitcoin in.
        case empty
        /// Moving bitcoin in (SideSwap BTC → L-BTC on mainnet, or faucet on testnet).
        case funding
        /// L-BTC locked in the Simplicity P2TR (`0xbe`) contract.
        case protected
        /// Building the SHRINCS signature (WOTS+C chains + Merkle path) and verifying on BitMachine.
        case signing(path: ShrincsPath)
        /// Broadcast to Liquid; waiting for Liquid confirmation (and SideSwap BTC payout on mainnet).
        case confirming(path: ShrincsPath)
        /// Confirmed on Liquid (and returned to wallet on mainnet).
        case confirmed(path: ShrincsPath)
    }

    struct FundingUTXO: Equatable {
        let txid: String
        let vout: UInt32
        let value: UInt64
    }

    /// Maximum compact stateful leaves on the SHRINCS_L unbalanced XMSS spine.
    static let maxStatefulLeaves = 190

    var network: LiquidNetwork = .mainnet
    var stage: Stage
    var amountSats: UInt64
    var feeSats: UInt64
    /// Next unused stateful leaf index (`1...190`; `191` means all stateful leaves are spent).
    var nextLeaf: Int
    /// Whether local leaf state was lost (testnet/catalog simulation -> stateless fallback).
    var stateLost: Bool
    /// Simplicity Commitment Merkle Root (CMR) of the vault contract.
    var cmr: String
    /// Liquid P2TR (`0xbe`) vault address (`ex1p...` on mainnet, `tex1p...` on testnet).
    var address: String
    /// Confidential Liquid P2WPKH staging address (`lq1qq...` / `tlq1qq...`) accepted by
    /// SideSwap and Aqua; automatically unblinded and swept into `address`.
    var stagingAddress: String = ""
    /// Unconfidential form of `stagingAddress` (`ex1q...` / `tex1q...`) for Esplora UTXO lookup.
    var stagingUnconfidentialAddress: String = ""
    /// Live funding UTXO currently locked in the vault, when known.
    var utxo: FundingUTXO?
    /// Real Liquid spend transaction ID once broadcast.
    var spendTxid: String?
    /// Liquid block height when confirmed.
    var confirmedHeight: UInt32?
    /// Bitcoin mainnet payout transaction ID returned by SideSwap on peg-out.
    var btcPayoutTxid: String?
    /// Exact Bitcoin mainnet payout amount in sats returned by SideSwap on peg-out.
    var btcPayoutSats: UInt64?
    /// Measured values from the most recent real `ShrincsEngine.spend` call.
    var lastPrunedProgramBytes: Int?
    var lastWitnessBytes: Int?
    var lastCostMWU: UInt64?
    var lastSigningMs: UInt64?
    var lastVsize: Int?

    var statefulExhausted: Bool { nextLeaf > Self.maxStatefulLeaves }

    var activePath: ShrincsPath {
        if network == .mainnet {
            return statefulExhausted ? .statelessFallback : .stateful(leaf: nextLeaf)
        }
        return (stateLost || statefulExhausted) ? .statelessFallback : .stateful(leaf: nextLeaf)
    }

    /// The path of a spend already sent (on mainnet, swapping back through
    /// SideSwap): the one its stage names, or, when the app opens with such a
    /// spend under way, the leaf before the next unused one. Its leaf was
    /// marked spent when it signed, so `activePath` already names the next.
    var sentSpendPath: ShrincsPath {
        switch stage {
        case .signing(let path), .confirming(let path), .confirmed(let path):
            path
        case .loading, .empty, .funding, .protected:
            nextLeaf > 1 ? .stateful(leaf: min(nextLeaf - 1, Self.maxStatefulLeaves)) : activePath
        }
    }

    var receivedSats: UInt64 {
        amountSats > feeSats ? amountSats - feeSats : 0
    }

    var networkLabel: String {
        network == .mainnet ? "Liquid" : "Liquid Testnet"
    }

    /// Pre-populated with the real Liquid Testnet SHRINCS spend verified in the spike (for catalog previews).
    static let testnetSample = ShrincsVaultState(
        network: .testnet,
        stage: .protected,
        amountSats: 100_000,
        feeSats: 5_000,
        nextLeaf: 1,
        stateLost: false,
        cmr: "e9040d010a1dac33fbeabb497c650882ee35b718ba673c725592876cabb47027",
        address: "tex1pyphlnkuzm23uf6aam2fl3qu0hwqf4a7nrnpd9ma78qp8ntc2rzxsy5s0a3",
        utxo: nil,
        spendTxid: "c9ba05b2d46ccbfe718543e0393e3429146a6976368d1d8686aa59fb2093661f",
        confirmedHeight: 2_738_389
    )

    static let loadingInitial = ShrincsVaultState(
        network: .mainnet,
        stage: .loading,
        amountSats: 0,
        feeSats: 1_500,
        nextLeaf: 1,
        stateLost: false,
        cmr: "",
        address: "",
        utxo: nil,
        spendTxid: nil,
        confirmedHeight: nil
    )

    func explorerURL(txid: String) -> URL? {
        network.explorerTransactionURL(txid: txid)
    }
}

/// Live Liquid SHRINCS vault controller backed by `ShrincsKit`
/// (pure-Rust SHRINCS_L signer + `simplicityhl` compiler + local `BitMachine`
/// verification + Blockstream Esplora + SideSwap Mainnet BTC ↔ L-BTC swaps).
@MainActor
final class ShrincsVaultController: ObservableObject {
    /// App-wide shared controller (mirrors `VaultManager.shared`) so the Liquid
    /// SHRINCS balance, vault state, active SideSwap orders, and Esplora history
    /// persist across Home, History, SendView, TransactionDetailView, and VaultScreen.
    static let shared = ShrincsVaultController()

    /// Liquid Mainnet fee (~0.164 sat/vB for ~9,136 vB confidential SHRINCS spend — >1.6x Liquid's 0.1 sat/vB floor).
    static let mainnetLiquidFeeSats: UInt64 = 1_500
    /// Liquid sweep fee (~0.22 sat/vB for ~1,364 vB confidential staging -> explicit vault sweep).
    static let stagingSweepFeeSats: UInt64 = 300
    /// Liquid Testnet fee.
    static let testnetLiquidFeeSats: UInt64 = 5_000
    /// Minimum BTC → L-BTC move-in on mainnet so every deposit stays safely above
    /// SideSwap's 25,000 sat peg-out minimum after peg-in + Liquid spend fees.
    static let mainnetMinimumMoveInSats: UInt64 = 30_000
    /// SideSwap Mainnet minimum peg-out (`min_peg_out_amount`).
    static let mainnetMinimumPegOutSats: UInt64 = 25_000
    /// Liquid Testnet faucet return address used only when the app is on Testnet/Signet.
    static let faucetReturnAddress =
        "tlq1qq2tmze58e74rl0tw9cx23j47zxk0ddas95gdy0j2wzkcuejxwj8yypv93ju8yay2s3r4y6fwpuw0l322965qvse6u6zdd5mf5"

    @Published var state: ShrincsVaultState
    @Published var errorMessage: String?
    /// Independent verification read from Blockstream's Liquid Esplora JSON API.
    @Published var blockstreamCheck: BlockstreamCheckState
    @Published var isLookingUpBlockstream = false
    /// Cached per-spend Blockstream Esplora verification results for receipts.
    @Published private(set) var checksByTxid: [String: BlockstreamCheckState] = [:]
    /// Live Liquid deposits into and SHRINCS spends out of this vault,
    /// surfaced in Home Recent Activity and History.
    @Published private(set) var transactions: [WalletTransaction] = []
    /// Newest Liquid blocks from Blockstream Esplora (`GET /blocks`),
    /// so `BlockConfirmationCard` renders the real 4-block strip identically to Bitcoin L1.
    @Published private(set) var recentBlocks: [ChainBlock] = []
    /// Live status label while funding (SideSwap peg-in on mainnet or faucet on testnet).
    @Published private(set) var fundingStatusText = "Moving bitcoin in…"
    /// Live status label while SideSwap completes a mainnet peg-out back to Bitcoin L1.
    @Published private(set) var pegOutStatusText: String?
    /// Which step a sent spend is on, for the ring over the picture's words.
    @Published private(set) var sendProgress = ShrincsSendProgress()
    /// The move back out under way, step by step, for the timeline under the
    /// picture (`ShrincsMoveTimelineCard`).
    @Published private(set) var moveTimeline: ShrincsMoveTimeline?
    /// What is moving back out, from the moment it leaves the vault until
    /// Done: the vault's own coin is spent at once, but the bitcoin is not
    /// in the wallet until SideSwap pays it out.
    @Published private(set) var movingSats: UInt64?
    /// While a move found partway through is being picked up: the time its
    /// already-done steps are stamped with, so they show no made-up time.
    private var resumeStamp: Date?
    /// Every move's timeline by its spend, kept so each receipt shows its own.
    private var timelinesByTxid: [String: ShrincsMoveTimeline] = ShrincsVaultController.loadTimelines()
    /// True while creating a SideSwap peg-in order before handing off to the Send tab.
    @Published private(set) var isPreparingMoveIn = false
    /// Active SideSwap mainnet peg-in (`BTC → L-BTC`), persisted across restarts.
    @Published private(set) var activePegIn: SideSwapClient.PegOrder?
    /// Active SideSwap mainnet peg-out (`L-BTC → BTC`), persisted across restarts.
    @Published private(set) var activePegOut: SideSwapClient.PegOrder?
    /// Where the spend being signed has got to, for the vault's picture
    /// (`ShrincsVaultPicture`): getting ready, the signer running, signed.
    @Published private(set) var signingStep: ShrincsSigningStep = .preparing

    let isLive: Bool
    private weak var wallet: WalletManager?
    private var watching: AnyCancellable?
    private var seed: Data?
    private var attachedNetwork: LiquidNetwork?
    private var isConfiguring = false
    private var isRefreshing = false
    private var task: Task<Void, Never>?
    private var watchTask: Task<Void, Never>?
    private var spendTxids: Set<String> = []
    private var fundingToSpend: [String: String] = [:]
    private var knownPegInAddresses: Set<String> = []
    private var sweptStagingOutpoints: Set<String> = []
    private var replacedStuckSweepTxids: Set<String> = []
    private var unblindedValuesByOutpoint: [String: UInt64] = [:]
    private var isSweepingStaging = false
    private var firstSeenAt: [String: Date] = [:]
    private var fundingStartedAt: Date?
    private var spendStartedAt: Date?
    /// True while the spend's own task is following the move it sent.
    private var isFollowingSpend = false
    /// Follows an open peg-out the spend's own task is not following: one
    /// found after a restart, or one the spend's task was stopped on. It
    /// asks SideSwap until the peg-out ends, wherever the app is showing.
    private var pegOutWatch: Task<Void, Never>?

    var isMainnet: Bool { state.network == .mainnet }

    /// A move out is still with SideSwap: its order lives only on this
    /// phone, so deleting the wallet or restoring another loses track of it.
    var hasOpenPegOut: Bool { activePegOut?.spendTxid != nil }

    /// Added to Settings' delete and replace confirmations while a move out
    /// is still with SideSwap; empty otherwise.
    static var openMoveWarning: String {
        guard shared.hasOpenPegOut else { return "" }
        return "\n\nA move out of the Liquid vault is still with SideSwap, and only this iPhone is following it. Copy its SideSwap order ID from the move's receipt first."
    }

    var minimumMoveInSats: UInt64 {
        isMainnet ? Self.mainnetMinimumMoveInSats : 10_000
    }

    /// True while the SHRINCS vault currently holds or is moving coins.
    var hasActiveVault: Bool {
        switch state.stage {
        case .funding, .protected, .signing, .confirming: true
        case .loading, .empty, .confirmed: false
        }
    }

    /// Adapter for Home's `VaultRow` so the Liquid SHRINCS balance and stage
    /// remain visible on the Home screen just like Bitcoin PQSB.
    /// The amount the vault screen and Home's vault row show: while bitcoin
    /// moves back out, what is moving, not the empty vault it left.
    var shownSats: UInt64 {
        switch state.stage {
        case .confirming, .confirmed:
            if let movingSats, movingSats > 0 { return movingSats }
            if let txid = state.spendTxid, let spend = transactions.first(where: { $0.id == txid }), spend.amount > 0 {
                return spend.amount
            }
            return state.amountSats
        default:
            return state.amountSats
        }
    }

    var vaultRowStatus: VaultStatus? {
        switch state.stage {
        case .loading, .empty, .confirmed:
            return nil
        case .funding:
            return VaultStatus(
                stage: .movingIn,
                payment: VaultStatus.Payment(
                    id: activePegIn?.orderId ?? state.utxo?.txid ?? "liquid-funding",
                    sentAt: fundingStartedAt ?? activePegIn?.createdAt ?? Date(),
                    fee: 0,
                    usualWait: isMainnet ? 20 * 60 : 20
                ),
                spendID: nil,
                amount: state.amountSats > 0 ? state.amountSats : (activePegIn?.expectedAmountSats ?? 0),
                fee: state.feeSats,
                address: state.address
            )
        case .protected:
            return VaultStatus(
                stage: .protected,
                payment: nil,
                spendID: nil,
                amount: state.amountSats,
                fee: state.feeSats,
                address: state.address
            )
        case .signing:
            return VaultStatus(
                stage: .opening(tries: 0),
                payment: nil,
                spendID: nil,
                amount: state.amountSats,
                fee: state.feeSats,
                address: state.address
            )
        case .confirming:
            return VaultStatus(
                stage: .movingOut,
                payment: VaultStatus.Payment(
                    id: state.spendTxid ?? "liquid-spend",
                    sentAt: spendStartedAt ?? activePegOut?.createdAt ?? Date(),
                    fee: state.feeSats,
                    usualWait: isMainnet ? 120 : 60
                ),
                spendID: state.spendTxid,
                amount: shownSats,
                fee: state.feeSats,
                address: state.address
            )
        }
    }

    /// True when `address` is a SideSwap peg-in address created for this SHRINCS vault.
    func isPegInAddress(_ address: String) -> Bool {
        if activePegIn?.pegAddress == address { return true }
        return knownPegInAddresses.contains(address)
    }

    /// Mirrors `VaultManager.allowsPayment(to:amount:)` for SendView guardrails.
    func allowsPayment(to address: String, amount: UInt64) -> Bool {
        guard isPegInAddress(address) else { return true }
        guard case .empty = state.stage else { return false }
        return amount >= minimumMoveInSats
    }

    /// True when `txid` belongs to this SHRINCS Simplicity vault on Liquid.
    func isShrincsTransaction(_ txid: String) -> Bool {
        if spendTxids.contains(txid) || fundingToSpend[txid] != nil { return true }
        if state.spendTxid == txid || state.utxo?.txid == txid { return true }
        return transactions.contains { $0.id == txid }
    }

    /// Returns the SHRINCS spend transaction ID associated with `txid`, if any.
    func blockstreamSpendTxid(forTransaction txid: String) -> String? {
        if spendTxids.contains(txid) || state.spendTxid == txid {
            return txid
        }
        return fundingToSpend[txid]
    }

    /// Blockstream verification state for a receipt in `TransactionDetailView`:
    /// - SHRINCS spend tx: always shows Checked by Blockstream (live lookup).
    /// - Funding tx spent by a SHRINCS spend: shows Checked by Blockstream once
    ///   that spend exists (mirrors `EspressoChecks.state(forTransaction:)`).
    /// - Any unrelated transaction: `nil` (never shown).
    func blockstreamState(forTransaction txid: String) -> BlockstreamCheckState? {
        if spendTxids.contains(txid) || state.spendTxid == txid {
            if let cached = checksByTxid[txid] { return cached }
            if txid == state.spendTxid {
                switch blockstreamCheck {
                case .waitingForSpend: return .looking
                default: return blockstreamCheck
                }
            }
            return .looking
        }
        if let spendTxid = fundingToSpend[txid] {
            return checksByTxid[spendTxid] ?? .looking
        }
        return nil
    }

    init(initial: ShrincsVaultState = .loadingInitial, isLive: Bool = true, signingStep: ShrincsSigningStep = .preparing) {
        self.state = initial
        self.isLive = isLive
        self.signingStep = signingStep
        if !isLive {
            self.blockstreamCheck = .checked(.liveTestnetSample)
        } else {
            self.blockstreamCheck = .waitingForSpend(
                cmr: initial.cmr,
                prunedBytes: initial.activePath.prunedProgramBytes,
                costMWU: initial.activePath.costMWU
            )
        }
    }

    // MARK: - Watching the network

    /// How long to leave between looks while bitcoin is moving into or out of
    /// the vault.
    static let watchInterval: Duration = .seconds(20)

    /// True while bitcoin is on its way into or out of the vault, so the
    /// next change comes from the network and not from a tap.
    var isWaitingOnNetwork: Bool {
        switch state.stage {
        case .funding, .confirming: true
        default: activePegIn != nil || activePegOut != nil
        }
    }

    /// Looks once now, then keeps looking while bitcoin is moving into or out
    /// of the vault, on every screen, not only the vault's. A deposit lands
    /// (and is locked into the vault) without the owner having to pull to
    /// refresh. Called when the app opens and whenever it returns to the
    /// foreground.
    func startWatching() {
        guard isLive, watchTask == nil, IntegrationTestConfig.shouldSyncWithServer else { return }
        watchTask = Task { [weak self] in
            await self?.refresh()
            while !Task.isCancelled {
                try? await Task.sleep(for: Self.watchInterval)
                guard !Task.isCancelled, let self else { return }
                if self.isWaitingOnNetwork { await self.refresh() }
            }
        }
    }

    /// Stops looking while the app is in the background.
    func stopWatching() {
        watchTask?.cancel()
        watchTask = nil
    }

    // MARK: - Following the wallet

    /// Attach to `WalletManager`, matching `wallet.network` (Bitcoin mainnet -> Liquid mainnet
    /// with live SideSwap swaps; non-mainnet -> Liquid Testnet with faucet).
    func attach(to wallet: WalletManager) async {
        guard isLive else { return }
        if self.wallet !== wallet {
            self.wallet = wallet
            watching = wallet.$transactions.map { _ in () }
                .merge(with: wallet.$network.map { _ in () })
                .merge(with: wallet.$needsOnboarding.map { _ in () })
                .receive(on: DispatchQueue.main)
                .sink { [weak self] in
                    guard let self, let wallet = self.wallet else { return }
                    Task { await self.attach(to: wallet) }
                }
        }

        guard let mnemonic = wallet.mnemonic, !wallet.needsOnboarding else {
            resetForDisconnectedWallet()
            return
        }

        let targetNetwork: LiquidNetwork = (wallet.network == .bitcoin) ? .mainnet : .testnet
        await configure(mnemonic: mnemonic, network: targetNetwork)
    }

    private func resetForDisconnectedWallet() {
        pegOutWatch?.cancel()
        pegOutWatch = nil
        seed = nil
        attachedNetwork = nil
        activePegIn = nil
        activePegOut = nil
        transactions = []
        recentBlocks = []
        spendTxids = []
        fundingToSpend = [:]
        checksByTxid = [:]
        state = .loadingInitial
        state.stage = .empty
    }

    private func configure(mnemonic: String, network: LiquidNetwork) async {
        let derived = ShrincsEngine.deriveSeed(from: Data(mnemonic.utf8))
        if seed == derived, attachedNetwork == network {
            if isConfiguring { return }
            if !state.address.isEmpty {
                await refresh()
                return
            }
        }

        seed = derived
        attachedNetwork = network
        pegOutWatch?.cancel()
        pegOutWatch = nil
        isConfiguring = true
        defer { isConfiguring = false }
        errorMessage = nil
        transactions = []
        recentBlocks = []
        spendTxids = []
        fundingToSpend = [:]
        checksByTxid = [:]
        pegOutStatusText = nil
        sendProgress = ShrincsSendProgress()
        state = ShrincsVaultState(
            network: network,
            stage: .loading,
            amountSats: 0,
            feeSats: network == .mainnet ? Self.mainnetLiquidFeeSats : Self.testnetLiquidFeeSats,
            nextLeaf: 1,
            stateLost: false,
            cmr: "",
            address: "",
            utxo: nil,
            spendTxid: nil,
            confirmedHeight: nil
        )

        do {
            let info = try await Task.detached(priority: .userInitiated) {
                try ShrincsEngine.vaultInfo(seed: derived, network: network)
            }.value
            guard seed == derived, attachedNetwork == network else { return }
            state.cmr = info.cmr
            state.address = info.address
            state.stagingAddress = info.stagingAddress
            state.stagingUnconfidentialAddress = info.stagingUnconfidentialAddress
            #if DEBUG
            let initMsg = "[shrincs] configured network=\(state.networkLabel) vault=\(info.address) staging=\(info.stagingAddress)"
            AppLogger.network.notice("\(initMsg, privacy: .public)")
            print(initMsg)
            #endif
            state.nextLeaf = Self.loadNextLeaf(forCMR: info.cmr, network: network)
            knownPegInAddresses = Self.loadKnownPegInAddresses(forCMR: info.cmr, network: network)
            let loadedPegIn = Self.loadOrder(key: Self.pegInKey(cmr: info.cmr, network: network))
            if let loadedPegIn, loadedPegIn.receiveAddress == info.stagingAddress {
                activePegIn = loadedPegIn
            } else {
                // Drop any legacy peg-in targeting an unconfidential ex1p... address so
                // it never blocks new confidential lq1q... swaps.
                activePegIn = nil
                UserDefaults.standard.removeObject(forKey: Self.pegInKey(cmr: info.cmr, network: network))
            }
            activePegOut = Self.loadOrder(key: Self.pegOutKey(cmr: info.cmr, network: network))
            if let pegOut = activePegOut, let spend = pegOut.spendTxid {
                state.spendTxid = spend
            }
            blockstreamCheck = .waitingForSpend(
                cmr: info.cmr,
                prunedBytes: state.activePath.prunedProgramBytes,
                costMWU: state.activePath.costMWU
            )
            await refresh()
        } catch {
            errorMessage = error.localizedDescription
            state.stage = .empty
        }
    }

    /// Poll Blockstream Esplora (and active SideSwap orders on mainnet) for live vault state.
    ///
    /// Screens ask for this from their own tasks, which are cancelled when the
    /// screen goes (the Wallet tab's, as soon as the vault is pushed over it).
    /// The look belongs to the vault, which every screen shares, so it runs in
    /// a task of its own and always finishes: one cut short would leave a vault
    /// being read for the first time preparing until a pull to refresh.
    func refresh() async {
        await Task { await lookAtTheChain() }.value
    }

    private func lookAtTheChain() async {
        guard isLive, !state.address.isEmpty, !isRefreshing else { return }
        isRefreshing = true
        defer { isRefreshing = false }
        errorMessage = nil
        let address = state.address
        let network = state.network
        do {
            #if DEBUG
            let startMsg = "[shrincs] refresh network=\(state.networkLabel) addr=\(address)"
            AppLogger.network.notice("\(startMsg, privacy: .public)")
            print(startMsg)
            #endif
            async let utxosCall = LiquidEsplora.utxos(for: address, network: network)
            async let txsCall = LiquidEsplora.addressTransactions(for: address, network: network)
            async let blocksCall = LiquidEsplora.recentBlocks(network: network)
            let stagingLookup = state.stagingUnconfidentialAddress
            async let stagingUtxosCall: [LiquidEsplora.UTXO] = stagingLookup.isEmpty
                ? []
                : ((try? await LiquidEsplora.utxos(for: stagingLookup, network: network)) ?? [])
            async let stagingTxsCall: [LiquidEsplora.AddressTx] = stagingLookup.isEmpty
                ? []
                : ((try? await LiquidEsplora.addressTransactions(for: stagingLookup, network: network)) ?? [])
            let utxos = try await utxosCall
            let rawTxs = try? await txsCall
            if let blocks = try? await blocksCall, !blocks.isEmpty {
                recentBlocks = blocks
            }
            let stagingUtxos = await stagingUtxosCall
            let stagingTxs = await stagingTxsCall

            // Rescue any legacy unconfirmed staging sweep that used a confidential OP_RETURN
            // balancer (which Liquid Mainnet functionaries skip) by RBF-replacing it with a
            // clean confidential v1_p2tr sweep.
            if !stagingTxs.isEmpty,
               await replaceStuckLegacySweepIfNeeded(
                   stagingTxs: stagingTxs,
                   vaultTxs: rawTxs ?? [],
                   stagingAddress: stagingLookup,
                   network: network
               ) {
                return
            }

            if let rawTxs {
                await unblindMissingVaultOutputs(in: rawTxs, vaultAddress: address, network: network)
                applyAddressHistory(rawTxs, vaultAddress: address, network: network)
            }
            #if DEBUG
            let utxoDesc = utxos.map { "\($0.txid.prefix(8)):\($0.vout)=\($0.value.map(String.init) ?? "blinded")" }.joined(separator: ",")
            let resMsg = "[shrincs] utxos=\(utxos.count) [\(utxoDesc)] staging=\(stagingUtxos.count) txs=\(rawTxs?.count ?? -1) stage=\(state.stage)"
            AppLogger.network.notice("\(resMsg, privacy: .public)")
            print(resMsg)
            #endif

            // If L-BTC arrived at our confidential staging address (from SideSwap or Aqua),
            // automatically unblind and sweep it into our confidential SHRINCS Simplicity vault!
            if !stagingUtxos.isEmpty, await sweepConfidentialStagingIfNeeded(stagingUtxos, network: network) {
                return
            }

            // Resolve confidential vault UTXO amounts locally using our deterministic blinding key.
            var resolvedUtxos: [(txid: String, vout: UInt32, value: UInt64)] = []
            for u in utxos {
                let value: UInt64?
                if let explicit = u.value {
                    value = explicit
                } else {
                    value = await resolveOutpointValue(txid: u.txid, vout: u.vout, network: network)
                }
                if let value, value > state.feeSats {
                    resolvedUtxos.append((u.txid, u.vout, value))
                }
            }
            let spendableUtxos = resolvedUtxos.sorted { $0.value > $1.value }

            if let spendable = spendableUtxos.first {
                state.utxo = ShrincsVaultState.FundingUTXO(
                    txid: spendable.txid,
                    vout: spendable.vout,
                    value: spendable.value
                )
                state.amountSats = spendable.value

                // If a peg-in was in flight and L-BTC has now landed, clear the pending order.
                if activePegIn != nil {
                    clearActivePegIn()
                }

                if case .confirming = state.stage {
                    // Wait for broadcast spend to consume the UTXO.
                } else if case .signing = state.stage {
                    // Keep active signing flow untouched.
                } else {
                    state.stage = .protected
                }
            } else if case .signing = state.stage {
                // A signed spend is sent at once, so its coin leaves the list
                // while the picture still plays to the key. The spend's own task
                // moves the vault on; reading it as empty here would drop it.
            } else {
                state.utxo = nil
                if isMainnet {
                    await syncMainnetOrdersWhenVaultEmpty()
                } else {
                    await syncTestnetStateWhenVaultEmpty()
                }
            }
        } catch is CancellationError {
            return
        } catch let urlError as URLError where urlError.code == .cancelled {
            return
        } catch {
            #if DEBUG
            let errMsg = "[shrincs] refresh error=\(error.localizedDescription)"
            AppLogger.network.error("\(errMsg, privacy: .public)")
            print(errMsg)
            #endif
            errorMessage = "Couldn't reach Blockstream \(state.networkLabel) Esplora: \(error.localizedDescription)"
            if case .loading = state.stage { state.stage = .empty }
        }
    }

    /// Unblind any confidential (or explicit) L-BTC UTXO arriving at `stagingAddress`
    /// (`lq1qq...` / `tlq1qq...`) and sweep it into our explicit SHRINCS Simplicity vault.
    private func sweepConfidentialStagingIfNeeded(
        _ stagingUtxos: [LiquidEsplora.UTXO],
        network: LiquidNetwork
    ) async -> Bool {
        guard !isSweepingStaging, let seed else { return false }
        guard let candidate = stagingUtxos.first(where: { !sweptStagingOutpoints.contains("\($0.txid):\($0.vout)") }) else {
            return false
        }
        let outpointKey = "\(candidate.txid):\(candidate.vout)"
        isSweepingStaging = true
        defer { isSweepingStaging = false }

        do {
            fundingStatusText = "Locking into SHRINCS vault…"
            let fundingHex = try await LiquidEsplora.transactionHex(txid: candidate.txid, network: network)
            let sweepFee = Self.stagingSweepFeeSats
            let sweep = try await Task.detached(priority: .userInitiated) {
                try ShrincsEngine.sweepStaging(
                    seed: seed,
                    fundingTxHex: fundingHex,
                    vout: candidate.vout,
                    feeSats: sweepFee,
                    network: network
                )
            }.value
            let sweepTxid = try await LiquidEsplora.broadcast(rawHex: sweep.rawHex, network: network)
            sweptStagingOutpoints.insert(outpointKey)
            unblindedValuesByOutpoint["\(sweepTxid):0"] = sweep.amountOut
            #if DEBUG
            let okMsg = "[shrincs] swept staging \(outpointKey) -> \(sweepTxid) in=\(sweep.amountIn) out=\(sweep.amountOut) fee=\(sweep.fee)"
            AppLogger.network.notice("\(okMsg, privacy: .public)")
            print(okMsg)
            #endif
            state.utxo = ShrincsVaultState.FundingUTXO(
                txid: sweepTxid,
                vout: 0,
                value: sweep.amountOut
            )
            state.amountSats = sweep.amountOut
            if activePegIn?.receiveAddress == state.stagingAddress {
                clearActivePegIn()
            }
            state.stage = .protected
            fundingStatusText = "Moving bitcoin in…"
            HapticFeedback.notification(.success)
            if let rawTxs = try? await LiquidEsplora.addressTransactions(for: state.address, network: network) {
                await unblindMissingVaultOutputs(in: rawTxs, vaultAddress: state.address, network: network)
                applyAddressHistory(rawTxs, vaultAddress: state.address, network: network)
            }
            return true
        } catch {
            #if DEBUG
            let errMsg = "[shrincs] sweep error for \(outpointKey): \(error.localizedDescription)"
            AppLogger.network.error("\(errMsg, privacy: .public)")
            print(errMsg)
            #endif
            // Ignore non-L-BTC or dust staging UTXOs so they don't loop forever.
            if error.localizedDescription.contains("not L-BTC") || error.localizedDescription.contains("cover sweep fee") {
                sweptStagingOutpoints.insert(outpointKey)
            } else {
                errorMessage = "Couldn't lock staged L-BTC into vault: \(error.localizedDescription)"
            }
            return false
        }
    }

    /// Detect any legacy unconfirmed staging sweep carrying a confidential `OP_RETURN` balancer
    /// (which Liquid Mainnet functionaries skip) and RBF-replace it with a clean confidential
    /// `v1_p2tr` sweep so the funds confirm in the next Liquid block.
    private func replaceStuckLegacySweepIfNeeded(
        stagingTxs: [LiquidEsplora.AddressTx],
        vaultTxs: [LiquidEsplora.AddressTx],
        stagingAddress: String,
        network: LiquidNetwork
    ) async -> Bool {
        guard !isSweepingStaging, let seed else { return false }
        guard let stuckSweep = stagingTxs.first(where: { tx in
            !tx.status.confirmed
                && !replacedStuckSweepTxids.contains(tx.txid)
                && tx.vin.contains(where: { $0.prevout?.scriptpubkey_address == stagingAddress })
                && tx.vout.contains(where: { $0.scriptpubkey_type == "op_return" && $0.value == nil })
        }),
        let parentInput = stuckSweep.vin.first(where: { $0.prevout?.scriptpubkey_address == stagingAddress }),
        let parentTxid = parentInput.txid,
        let parentVout = parentInput.vout else {
            return false
        }

        isSweepingStaging = true
        defer { isSweepingStaging = false }

        let children = vaultTxs.filter { tx in
            !tx.status.confirmed && tx.vin.contains(where: { $0.txid == stuckSweep.txid })
        }
        let childFees = children.reduce(UInt64(0)) { $0 + ($1.fee ?? Self.mainnetLiquidFeeSats) }
        let packageFee = (stuckSweep.fee ?? Self.stagingSweepFeeSats) + childFees
        let rbfFee = packageFee + 300

        do {
            #if DEBUG
            let msg = "[shrincs] RBF-replacing stuck legacy sweep \(stuckSweep.txid.prefix(10)) (pkgFee=\(packageFee), rbfFee=\(rbfFee)) parent=\(parentTxid.prefix(10)):\(parentVout)"
            AppLogger.network.notice("\(msg, privacy: .public)")
            print(msg)
            #endif
            let fundingHex = try await LiquidEsplora.transactionHex(txid: parentTxid, network: network)
            let sweep = try await Task.detached(priority: .userInitiated) {
                try ShrincsEngine.sweepStaging(
                    seed: seed,
                    fundingTxHex: fundingHex,
                    vout: parentVout,
                    feeSats: rbfFee,
                    network: network
                )
            }.value
            let newTxid = try await LiquidEsplora.broadcast(rawHex: sweep.rawHex, network: network)
            replacedStuckSweepTxids.insert(stuckSweep.txid)
            unblindedValuesByOutpoint["\(newTxid):0"] = sweep.amountOut
            #if DEBUG
            let okMsg = "[shrincs] RBF sweep broadcast! newTxid=\(newTxid) in=\(sweep.amountIn) out=\(sweep.amountOut) fee=\(sweep.fee)"
            AppLogger.network.notice("\(okMsg, privacy: .public)")
            print(okMsg)
            #endif

            // Clear any evicted child spend & SideSwap peg-out so the user can cleanly spend the
            // newly confirmed confidential vault UTXO.
            let evictedIds = Set(children.map(\.txid))
            if let oldSpend = state.spendTxid, evictedIds.contains(oldSpend) {
                state.spendTxid = nil
                state.confirmedHeight = nil
                state.btcPayoutTxid = nil
                state.btcPayoutSats = nil
                pegOutStatusText = nil
                sendProgress = ShrincsSendProgress()
                blockstreamCheck = .waitingForSpend(
                    cmr: state.cmr,
                    prunedBytes: state.activePath.prunedProgramBytes,
                    costMWU: state.activePath.costMWU
                )
            }
            if let pegOut = activePegOut, let oldSpend = pegOut.spendTxid, evictedIds.contains(oldSpend) {
                clearActivePegOut()
            }

            state.utxo = ShrincsVaultState.FundingUTXO(
                txid: newTxid,
                vout: 0,
                value: sweep.amountOut
            )
            state.amountSats = sweep.amountOut
            state.stage = .protected
            HapticFeedback.notification(.success)
            if let rawTxs = try? await LiquidEsplora.addressTransactions(for: state.address, network: network) {
                await unblindMissingVaultOutputs(in: rawTxs, vaultAddress: state.address, network: network)
                applyAddressHistory(rawTxs, vaultAddress: state.address, network: network)
            }
            return true
        } catch {
            #if DEBUG
            let errMsg = "[shrincs] RBF replacement error: \(error.localizedDescription)"
            AppLogger.network.error("\(errMsg, privacy: .public)")
            print(errMsg)
            #endif
            errorMessage = "Couldn't replace stuck sweep: \(error.localizedDescription)"
            return false
        }
    }

    private func resolveOutpointValue(txid: String, vout: UInt32, network: LiquidNetwork) async -> UInt64? {
        let key = "\(txid):\(vout)"
        if let cached = unblindedValuesByOutpoint[key] { return cached }
        guard let seed else { return nil }
        guard let txHex = try? await LiquidEsplora.transactionHex(txid: txid, network: network) else {
            return nil
        }
        let unblinded = try? await Task.detached(priority: .userInitiated) {
            try ShrincsEngine.unblindOutput(seed: seed, txHex: txHex, vout: vout, network: network)
        }.value
        guard let unblinded, unblinded.isLBTC else { return nil }
        unblindedValuesByOutpoint[key] = unblinded.value
        return unblinded.value
    }

    private func unblindMissingVaultOutputs(
        in rawTxs: [LiquidEsplora.AddressTx],
        vaultAddress: String,
        network: LiquidNetwork
    ) async {
        for tx in rawTxs {
            for (index, out) in tx.vout.enumerated() where out.scriptpubkey_address == vaultAddress && out.value == nil {
                _ = await resolveOutpointValue(txid: tx.txid, vout: UInt32(index), network: network)
            }
            for input in tx.vin where input.prevout?.scriptpubkey_address == vaultAddress && input.prevout?.value == nil {
                if let prevTxid = input.txid, let prevVout = input.vout {
                    _ = await resolveOutpointValue(txid: prevTxid, vout: prevVout, network: network)
                }
            }
        }
    }

    private func syncTestnetStateWhenVaultEmpty() async {
        if case .confirming(let path) = state.stage, let txid = state.spendTxid {
            resumeTimeline(spendTxid: txid, swap: false, sentAbout: spendStartedAt ?? Date())
            defer { resumeStamp = nil }
            if let height = try? await LiquidEsplora.confirmedHeight(txid: txid, network: .testnet) {
                state.confirmedHeight = height
                noteBlock(height, txid: txid)
                state.stage = .confirmed(path: path)
            }
        } else if case .confirmed = state.stage {
            // Keep confirmed receipt until user taps Done.
        } else if case .funding = state.stage {
            // Keep active faucet flow untouched.
        } else {
            state.amountSats = 0
            state.stage = .empty
        }
    }

    private func syncMainnetOrdersWhenVaultEmpty() async {
        // 1) Check active peg-out (L-BTC -> BTC back to felt wallet).
        if let pegOut = activePegOut {
            let path = state.sentSpendPath
            defer { resumeStamp = nil }
            if let spendTxid = pegOut.spendTxid {
                state.spendTxid = spendTxid
                resumeTimeline(spendTxid: spendTxid, swap: true, sentAbout: pegOut.createdAt, orderId: pegOut.orderId)
                if movingSats == nil, let expected = pegOut.expectedAmountSats, expected > 0 { movingSats = expected }
                if let height = try? await LiquidEsplora.confirmedHeight(txid: spendTxid, network: .mainnet) {
                    state.confirmedHeight = height
                    noteBlock(height, txid: spendTxid)
                }
            }
            // Whatever SideSwap says, or if it cannot be reached, the order
            // is followed until it ends: not only while a screen is open.
            defer { keepWatchingOpenPegOut() }
            if let status = try? await SideSwapClient.pegStatus(orderId: pegOut.orderId, isPegIn: false),
               let entry = status.list.first {
                if await applyPegOut(entry, order: pegOut, path: path, announce: pegOutWatch != nil) {
                    return
                }
                if case .confirmed = state.stage {
                    // Already marked confirmed.
                } else {
                    state.stage = .confirming(path: path)
                }
                return
            }
            if case .confirming = state.stage { return }
            if pegOut.spendTxid != nil {
                state.stage = .confirming(path: path)
                pegOutStatusText = pegOutStatusText ?? "Confirming on Liquid…"
                if !sendProgress.swap {
                    sendProgress = ShrincsSendProgress(count: 3, stepStartedAt: spendStartedAt, swap: true)
                }
                return
            }
        }

        // 2) Check active peg-in (BTC -> L-BTC into our SHRINCS ex1p... address).
        if let pegIn = activePegIn {
            let localTx = wallet?.transactions.first {
                $0.type == .outgoing && $0.address == pegIn.pegAddress
            }
            let sideSwapStatus = try? await SideSwapClient.pegStatus(orderId: pegIn.orderId, isPegIn: true)
            let remoteEntry = sideSwapStatus?.list.first

            if localTx != nil || remoteEntry != nil {
                let amount = remoteEntry?.amount ?? localTx?.amount ?? pegIn.expectedAmountSats ?? 0
                state.amountSats = amount
                fundingStartedAt = fundingStartedAt ?? localTx?.date ?? pegIn.createdAt
                if let entry = remoteEntry {
                    fundingStatusText = Self.describePegIn(entry)
                } else if localTx?.status == .completed {
                    fundingStatusText = "Confirming on Bitcoin (1/2)…"
                } else {
                    fundingStatusText = "Confirming on Bitcoin (0/2)…"
                }
                state.stage = .funding
                return
            }
        }

        if case .confirmed = state.stage {
            // Keep confirmed receipt until Done.
        } else {
            state.amountSats = 0
            state.stage = .empty
        }
    }

    private func applyAddressHistory(_ rawTxs: [LiquidEsplora.AddressTx], vaultAddress: String, network: LiquidNetwork) {
        var mapped: [WalletTransaction] = []
        var spends: Set<String> = []
        var fundingMap: [String: String] = [:]

        for tx in rawTxs {
            let spendingInputs = tx.vin.filter { $0.prevout?.scriptpubkey_address == vaultAddress }
            let isSpend = !spendingInputs.isEmpty
            let confirmed = tx.status.confirmed
            let confirmedAt = tx.status.block_time.map { Date(timeIntervalSince1970: TimeInterval($0)) }
            let date: Date
            if let confirmedAt {
                date = confirmedAt
            } else {
                if firstSeenAt[tx.txid] == nil { firstSeenAt[tx.txid] = Date() }
                date = firstSeenAt[tx.txid] ?? Date()
            }

            if isSpend {
                spends.insert(tx.txid)
                for input in spendingInputs {
                    if let prevTxid = input.txid {
                        fundingMap[prevTxid] = tx.txid
                    }
                }
                let spentTotal = spendingInputs.reduce(UInt64(0)) { acc, input in
                    if let explicit = input.prevout?.value { return acc + explicit }
                    if let prevTxid = input.txid, let prevVout = input.vout,
                       let unblinded = unblindedValuesByOutpoint["\(prevTxid):\(prevVout)"] {
                        return acc + unblinded
                    }
                    return acc
                }
                let fee = tx.fee ?? state.feeSats
                let netAmount = spentTotal > fee ? spentTotal - fee : spentTotal
                let destination = tx.vout.first(where: {
                    $0.scriptpubkey_type != "fee" && $0.scriptpubkey_address != vaultAddress
                })?.scriptpubkey_address

                // On mainnet the move is done only once SideSwap has paid the
                // bitcoin out: until then the row stays pending, so it is
                // plain that the money is still on its way.
                let awaitingPayout = activePegOut?.spendTxid == tx.txid && state.btcPayoutTxid == nil
                mapped.append(WalletTransaction(
                    id: tx.txid,
                    amount: netAmount,
                    type: .outgoing,
                    isSelfTransfer: true,
                    date: date,
                    status: confirmed && !awaitingPayout ? .completed : .pending,
                    fee: fee,
                    address: destination,
                    confirmedHeight: tx.status.block_height,
                    confirmedAt: confirmedAt
                ))
            } else {
                let fundedTotal = tx.vout.enumerated().reduce(UInt64(0)) { acc, pair in
                    let (idx, out) = pair
                    guard out.scriptpubkey_address == vaultAddress else { return acc }
                    if let explicit = out.value { return acc + explicit }
                    if let unblinded = unblindedValuesByOutpoint["\(tx.txid):\(idx)"] {
                        return acc + unblinded
                    }
                    return acc
                }
                guard fundedTotal > 0 else { continue }
                mapped.append(WalletTransaction(
                    id: tx.txid,
                    amount: fundedTotal,
                    type: .incoming,
                    isSelfTransfer: false,
                    date: date,
                    status: confirmed ? .completed : .pending,
                    fee: 0,
                    address: vaultAddress,
                    confirmedHeight: tx.status.block_height,
                    confirmedAt: confirmedAt
                ))
            }
        }

        spendTxids = spends
        fundingToSpend = fundingMap
        transactions = mapped.sorted { $0.date > $1.date }

        // Never reuse a stateful leaf if chain history shows more spends than local storage.
        let floorNextLeaf = min(spends.count + 1, ShrincsVaultState.maxStatefulLeaves + 1)
        if floorNextLeaf > state.nextLeaf, !state.cmr.isEmpty {
            state.nextLeaf = floorNextLeaf
            Self.saveNextLeaf(floorNextLeaf, forCMR: state.cmr, network: network)
        }
    }

    // MARK: - Moving bitcoin in

    /// Mainnet: create (or reuse) a SideSwap BTC → L-BTC peg-in order paying into our
    /// confidential Liquid Mainnet staging address (`lq1qq...`), which `felt` automatically
    /// unblinds and sweeps into the explicit SHRINCS Simplicity vault (`ex1p...`).
    func prepareMainnetMoveInAddress() async -> String? {
        guard isLive, isMainnet, !state.stagingAddress.isEmpty else { return nil }
        if let existing = activePegIn, existing.receiveAddress == state.stagingAddress {
            return existing.pegAddress
        }
        errorMessage = nil
        isPreparingMoveIn = true
        defer { isPreparingMoveIn = false }
        do {
            let order = try await SideSwapClient.createPegIn(liquidReceiveAddress: state.stagingAddress)
            activePegIn = order
            knownPegInAddresses.insert(order.pegAddress)
            Self.saveOrder(order, key: Self.pegInKey(cmr: state.cmr, network: .mainnet))
            Self.saveKnownPegInAddresses(knownPegInAddresses, forCMR: state.cmr, network: .mainnet)
            return order.pegAddress
        } catch {
            errorMessage = error.localizedDescription
            return nil
        }
    }

    /// Testnet only: request 100,000 sat tL-BTC from the public Liquid Testnet faucet.
    func fundFromFaucet() {
        guard isLive, !state.address.isEmpty else {
            state.amountSats = 100_000
            state.stage = .protected
            return
        }
        guard !isMainnet else { return }
        task?.cancel()
        errorMessage = nil
        fundingStartedAt = Date()
        fundingStatusText = "Requesting test sats…"
        state.stage = .funding
        let address = state.address

        task = Task { [weak self] in
            guard let self else { return }
            do {
                _ = try await LiquidEsplora.requestFaucet(address: address)
                guard !Task.isCancelled else { return }
                self.fundingStatusText = "Waiting for Liquid mempool…"
                for _ in 0..<15 {
                    try? await Task.sleep(for: .seconds(2))
                    guard !Task.isCancelled else { return }
                    let utxos = (try? await LiquidEsplora.utxos(for: address, network: .testnet)) ?? []
                    if let spendable = utxos.first(where: { ($0.value ?? 0) > self.state.feeSats }),
                       let value = spendable.value {
                        self.state.utxo = ShrincsVaultState.FundingUTXO(
                            txid: spendable.txid,
                            vout: spendable.vout,
                            value: value
                        )
                        self.state.amountSats = value
                        self.state.stage = .protected
                        self.fundingStatusText = "Moving bitcoin in…"
                        HapticFeedback.notification(.success)
                        if let rawTxs = try? await LiquidEsplora.addressTransactions(for: address, network: .testnet) {
                            self.applyAddressHistory(rawTxs, vaultAddress: address, network: .testnet)
                        }
                        return
                    }
                }
                self.fundingStatusText = "Moving bitcoin in…"
                self.errorMessage = "Faucet sent coins, still waiting for Liquid Testnet Esplora. Pull to refresh in a moment."
                self.state.stage = .empty
            } catch {
                self.fundingStatusText = "Moving bitcoin in…"
                self.errorMessage = error.localizedDescription
                self.state.stage = .empty
            }
        }
    }

    // MARK: - Moving bitcoin back to wallet

    /// Sign on-device with `ShrincsKit` (BitMachine-verified) and broadcast live.
    /// On Mainnet, creates a SideSwap L-BTC → BTC peg-out straight back to a fresh
    /// Bitcoin Mainnet receive address from `felt`'s wallet.
    func signAndMoveBack(reduceMotion: Bool) {
        guard case .protected = state.stage else { return }
        let path = state.activePath
        errorMessage = nil

        // A live vault only ever signs for real. felt's stateless branch is a
        // placeholder, so once the 190 leaves are spent there is nothing to sign with.
        if isLive {
            guard !path.isStateless else {
                errorMessage = "All 190 stateful leaves have been spent. Stateless proving is not yet enabled."
                return
            }
            guard seed != nil, state.utxo != nil else {
                errorMessage = "No spendable Liquid UTXO found in vault."
                return
            }
        }

        if isLive, isMainnet, let utxo = state.utxo {
            guard utxo.value > state.feeSats, (utxo.value - state.feeSats) >= Self.mainnetMinimumPegOutSats else {
                errorMessage = "Vault balance (\(utxo.value.formatted()) sat) is below SideSwap's \(Self.mainnetMinimumPegOutSats.formatted()) sat peg-out minimum after fees."
                return
            }
            guard wallet != nil else {
                errorMessage = "Wallet is not ready yet."
                return
            }
        }

        task?.cancel()
        signingStep = .preparing
        pegOutStatusText = nil
        sendProgress = ShrincsSendProgress()
        state.btcPayoutTxid = nil
        state.btcPayoutSats = nil
        state.stage = .signing(path: path)

        // Live stateful spend on Liquid (Mainnet via SideSwap, or Testnet via faucet return).
        if isLive, !path.isStateless, let seed, let utxo = state.utxo {
            let leaf = UInt32(state.nextLeaf)
            let fee = state.feeSats
            let cmr = state.cmr
            let address = state.address
            let network = state.network

            task = Task { [weak self] in
                guard let self else { return }
                do {
                    // 1) Resolve destination Liquid address:
                    //    - Mainnet: create SideSwap L-BTC -> BTC peg-out to our own felt Bitcoin address!
                    //    - Testnet: return to Liquid Testnet faucet address.
                    let destinationLiquidAddress: String
                    var createdPegOut: SideSwapClient.PegOrder?
                    if network == .mainnet {
                        guard let wallet = self.wallet else {
                            throw SideSwapClient.ClientError.serverError("Wallet unavailable.")
                        }
                        let btcReturnAddress = try await wallet.engine.receiveAddress().address
                        let order = try await SideSwapClient.createPegOut(
                            bitcoinReceiveAddress: btcReturnAddress,
                            blocks: 2
                        )
                        createdPegOut = order
                        self.activePegOut = order
                        Self.saveOrder(order, key: Self.pegOutKey(cmr: cmr, network: .mainnet))
                        destinationLiquidAddress = order.pegAddress
                    } else {
                        destinationLiquidAddress = Self.faucetReturnAddress
                    }

                    guard !Task.isCancelled else { return }

                    let fundingHex = try await LiquidEsplora.transactionHex(txid: utxo.txid, network: network)
                    guard !Task.isCancelled else { return }
                    self.signingStep = .grinding

                    let result = try await Task.detached(priority: .userInitiated) {
                        try ShrincsEngine.spend(
                            seed: seed,
                            leafIndex: leaf,
                            fundingTxHex: fundingHex,
                            vout: utxo.vout,
                            destinationAddress: destinationLiquidAddress,
                            feeSats: fee,
                            network: network
                        )
                    }.value
                    guard !Task.isCancelled else { return }

                    // Signed and checked here: the picture starts playing the signature's
                    // own digits through to the key. Nothing below waits for it to begin.
                    self.signingStep = .found(chainSteps: result.chainSteps.map { Int($0) })
                    let foundAt = Date()
                    self.state.lastPrunedProgramBytes = result.prunedProgramBytes
                    self.state.lastWitnessBytes = result.witnessBytes
                    self.state.lastCostMWU = result.costMwu
                    self.state.lastSigningMs = result.signingMs
                    self.state.lastVsize = result.vsize

                    // The leaf is spent once its signature can leave this iPhone, so it is
                    // marked spent before the broadcast, not after. A broadcast that fails
                    // may still have reached the network, and the next try can pay a
                    // different address: a one-time leaf must never sign a second spend.
                    let next = min(Int(leaf) + 1, ShrincsVaultState.maxStatefulLeaves + 1)
                    Self.saveNextLeaf(next, forCMR: cmr, network: network)
                    self.state.nextLeaf = next

                    // 2) Broadcast real signed Elements transaction to Liquid immediately (no artificial sleep).
                    let broadcastStartedAt = Date()
                    let broadcastTxid = try await LiquidEsplora.broadcast(rawHex: result.rawHex, network: network)
                    guard !Task.isCancelled else { return }
                    var started = ShrincsMoveTimeline(
                        txid: broadcastTxid,
                        swap: createdPegOut != nil,
                        broadcastStartedAt: broadcastStartedAt,
                        sentAt: Date()
                    )
                    started.sideSwapOrderId = createdPegOut?.orderId
                    self.startTimeline(started)

                    self.state.spendTxid = broadcastTxid
                    self.movingSats = utxo.value > fee ? utxo.value - fee : nil
                    self.state.confirmedHeight = nil
                    self.spendStartedAt = Date()
                    self.sendProgress = ShrincsSendProgress(
                        count: createdPegOut == nil ? 1 : 3,
                        stepStartedAt: Date(),
                        swap: createdPegOut != nil
                    )
                    self.spendTxids.insert(broadcastTxid)
                    self.fundingToSpend[utxo.txid] = broadcastTxid

                    if var order = createdPegOut {
                        order.spendTxid = broadcastTxid
                        order.expectedAmountSats = utxo.value > fee ? utxo.value - fee : 0
                        self.activePegOut = order
                        Self.saveOrder(order, key: Self.pegOutKey(cmr: cmr, network: .mainnet))
                        self.pegOutStatusText = "Confirming on Liquid (0/2)…"
                    }

                    // The spend is already sent. The screen says Sending once the picture
                    // has played through to the key and held there a moment.
                    let hold = ShrincsUnfold.holdAfterFound(path: path, reduceMotion: reduceMotion)
                    let shown = Date().timeIntervalSince(foundAt)
                    if shown < hold { try? await Task.sleep(for: .seconds(hold - shown)) }
                    guard !Task.isCancelled else { return }
                    self.updateTimeline(broadcastTxid) { $0.lookupStartedAt = $0.lookupStartedAt ?? Date() }
                    self.state.stage = .confirming(path: path)
                    await self.refreshBlockstreamCheck()
                    await self.refreshRecentBlocks()
                    if let rawTxs = try? await LiquidEsplora.addressTransactions(for: address, network: network) {
                        await self.unblindMissingVaultOutputs(in: rawTxs, vaultAddress: address, network: network)
                        self.applyAddressHistory(rawTxs, vaultAddress: address, network: network)
                    }

                    // 3) Follow the move until it ends: Liquid's block, and on mainnet
                    //    SideSwap's payout, however long that takes. Often at first,
                    //    gently after (`pegOutPollInterval`).
                    self.isFollowingSpend = true
                    defer {
                        // Stopped before the move ended: the watch takes over.
                        self.isFollowingSpend = false
                        self.keepWatchingOpenPegOut()
                    }
                    while !Task.isCancelled {
                        let failed = self.moveTimeline?.sideSwapFailed ?? false
                        let wait = Self.pegOutPollInterval(sinceSpend: Date().timeIntervalSince(broadcastStartedAt), failed: failed)
                        try? await Task.sleep(for: .seconds(wait))
                        guard !Task.isCancelled else { return }
                        // A refresh found the payout first: the move is done.
                        if network == .mainnet, self.activePegOut?.spendTxid != broadcastTxid { return }

                        // Blockstream not reached yet: ask again, so the
                        // timeline's second step does not wait on a tap.
                        if self.moveTimeline?.txid == broadcastTxid, self.moveTimeline?.seenAt == nil {
                            await self.lookUpBlockstreamCheck(forTransaction: broadcastTxid, force: true)
                        }

                        if self.state.confirmedHeight == nil,
                           let height = try? await LiquidEsplora.confirmedHeight(txid: broadcastTxid, network: network) {
                            self.state.confirmedHeight = height
                            self.state.utxo = nil
                            self.noteBlock(height, txid: broadcastTxid)
                            await self.refreshBlockstreamCheck()
                            await self.refreshRecentBlocks()
                            if let rawTxs = try? await LiquidEsplora.addressTransactions(for: address, network: network) {
                                await self.unblindMissingVaultOutputs(in: rawTxs, vaultAddress: address, network: network)
                                self.applyAddressHistory(rawTxs, vaultAddress: address, network: network)
                            }
                            if network == .testnet {
                                self.state.stage = .confirmed(path: path)
                                HapticFeedback.notification(.success)
                                return
                            }
                        }

                        if network == .mainnet, let order = self.activePegOut,
                           let status = try? await SideSwapClient.pegStatus(orderId: order.orderId, isPegIn: false),
                           let entry = status.list.first {
                            if await self.applyPegOut(entry, order: order, path: path, announce: true) {
                                return
                            }
                        }
                    }
                } catch {
                    // Stopped by Cancel, or replaced by a new spend: the person
                    // did that, nothing failed, and the vault may already be
                    // signing again. Leave it to whoever stopped this one.
                    guard !Task.isCancelled else { return }
                    self.state.stage = .protected
                    self.errorMessage = error.localizedDescription
                }
            }
            return
        }

        // Offline catalog preview only: a live vault never reaches this.
        // Nothing is signed here: the steps pass on a made-up clock, with the
        // digits of a real signature made elsewhere.
        task = Task { [weak self] in
            guard let self else { return }
            try? await Task.sleep(for: .milliseconds(reduceMotion ? 200 : 450))
            guard !Task.isCancelled else { return }
            signingStep = .grinding
            try? await Task.sleep(for: .milliseconds(path.isStateless ? 1_100 : 700))
            guard !Task.isCancelled else { return }
            signingStep = .found(chainSteps: path.isStateless ? [] : ShrincsUnfold.sampleChainSteps)

            try? await Task.sleep(for: .seconds(ShrincsUnfold.holdAfterFound(path: path, reduceMotion: reduceMotion)))
            guard !Task.isCancelled else { return }
            let txid = ShrincsVaultState.testnetSample.spendTxid ?? ""
            moveTimeline = ShrincsMoveTimeline(
                txid: txid, swap: false,
                broadcastStartedAt: Date().addingTimeInterval(-0.4), sentAt: Date(), lookupStartedAt: Date()
            )
            state.stage = .confirming(path: path)
            state.spendTxid = txid
            sendProgress = ShrincsSendProgress(stepStartedAt: Date(), usualWait: 3.2)

            try? await Task.sleep(for: .seconds(0.9))
            guard !Task.isCancelled else { return }
            moveTimeline?.seenAt = Date()
            moveTimeline?.witnessChecks = [true, true, true, true, true]

            try? await Task.sleep(for: .seconds(2.3))
            guard !Task.isCancelled else { return }
            state.stage = .confirmed(path: path)
            state.confirmedHeight = (state.confirmedHeight ?? 2_738_388) + 1
            moveTimeline?.blockAt = Date()
            moveTimeline?.blockHeight = state.confirmedHeight
            if case .stateful(let leaf) = path {
                state.nextLeaf = min(leaf + 1, ShrincsVaultState.maxStatefulLeaves + 1)
            }
            HapticFeedback.notification(.success)
        }
    }

    /// Stops a spend that is not yet signed. Once it is signed it is sent at
    /// once, so there is nothing left to stop: the screen takes Cancel away
    /// then, and a late tap does nothing.
    func cancelSigning() {
        guard case .signing = state.stage, !signingStep.isFound else { return }
        task?.cancel()
        signingStep = .preparing
        state.stage = .protected
    }

    func resetAfterConfirm() {
        task?.cancel()
        signingStep = .preparing
        moveTimeline = nil
        movingSats = nil
        pegOutStatusText = nil
        sendProgress = ShrincsSendProgress()
        if isLive {
            state.stage = .empty
            Task { await refresh() }
        } else {
            state.stage = .protected
        }
    }

    func refreshRecentBlocks() async {
        guard isLive else { return }
        if let blocks = try? await LiquidEsplora.recentBlocks(network: state.network), !blocks.isEmpty {
            recentBlocks = blocks
        }
    }

    func refreshBlockstreamCheck() async {
        guard let txid = state.spendTxid, !txid.isEmpty else {
            blockstreamCheck = .waitingForSpend(
                cmr: state.cmr,
                prunedBytes: state.lastPrunedProgramBytes ?? state.activePath.prunedProgramBytes,
                costMWU: state.lastCostMWU.map(Int.init) ?? state.activePath.costMWU
            )
            return
        }
        await lookUpBlockstreamCheck(forTransaction: txid, force: true)
    }

    /// Fetch and verify a SHRINCS spend transaction's raw Esplora JSON from Blockstream,
    /// caching the result for both `ShrincsVaultView` and `TransactionDetailView`.
    func lookUpBlockstreamCheck(forTransaction txid: String, force: Bool = false) async {
        guard let spendTxid = blockstreamSpendTxid(forTransaction: txid) else { return }
        if !force, case .checked(let existing) = checksByTxid[spendTxid], existing.confirmed {
            if spendTxid == state.spendTxid { blockstreamCheck = .checked(existing) }
            return
        }
        guard isLive else {
            let sample = BlockstreamCheckState.checked(.liveTestnetSample)
            checksByTxid[spendTxid] = sample
            if spendTxid == state.spendTxid { blockstreamCheck = sample }
            return
        }
        isLookingUpBlockstream = true
        if checksByTxid[spendTxid] == nil {
            checksByTxid[spendTxid] = .looking
        }
        if spendTxid == state.spendTxid, case .waitingForSpend = blockstreamCheck {
            blockstreamCheck = .looking
        }
        defer { isLookingUpBlockstream = false }
        let network = state.network
        do {
            let data = try await LiquidEsplora.transactionJSON(txid: spendTxid, network: network)
            let isLatestSpend = (spendTxid == state.spendTxid)
            let leaf: Int? = isLatestSpend ? {
                switch state.stage {
                case .confirming(.stateful(let q)), .confirmed(.stateful(let q)): return q
                default: return max(1, state.nextLeaf - 1)
                }
            }() : nil
            let parsed = try BlockstreamEsploraCheck.decode(
                data: data,
                expectedCMR: state.cmr,
                network: network,
                costMWU: isLatestSpend ? state.lastCostMWU : nil,
                signingMs: isLatestSpend ? state.lastSigningMs : nil,
                leafIndex: leaf
            )
            let result = BlockstreamCheckState.checked(parsed)
            checksByTxid[spendTxid] = result
            if isLatestSpend { blockstreamCheck = result }
            updateTimeline(spendTxid) { timeline in
                if timeline.seenAt == nil { timeline.seenAt = Date() }
                timeline.witnessChecks = parsed.namedChecks.dropLast().map(\.passed)
            }
        } catch {
            #if DEBUG
            print("[timeline] \(Date()) blockstream lookup failed tx=\(spendTxid.prefix(10)): \(error.localizedDescription)")
            #endif
            // A lookup stopped because the screen asking for it went away is
            // not Blockstream being out of reach: leave what was known.
            if error is CancellationError || (error as? URLError)?.code == .cancelled {
                if case .looking = checksByTxid[spendTxid] { checksByTxid[spendTxid] = nil }
                if spendTxid == state.spendTxid, case .looking = blockstreamCheck {
                    blockstreamCheck = .waitingForSpend(
                        cmr: state.cmr,
                        prunedBytes: state.lastPrunedProgramBytes ?? state.activePath.prunedProgramBytes,
                        costMWU: state.lastCostMWU.map(Int.init) ?? state.activePath.costMWU
                    )
                }
                return
            }
            let failure = BlockstreamCheckState.unreachable(error.localizedDescription)
            checksByTxid[spendTxid] = failure
            if spendTxid == state.spendTxid { blockstreamCheck = failure }
        }
    }

    // MARK: - The move's timeline

    /// The move's timeline for a receipt, if felt watched that move.
    func timeline(forTransaction txid: String) -> ShrincsMoveTimeline? {
        if moveTimeline?.txid == txid { return moveTimeline }
        return timelinesByTxid[txid]
    }

    /// The newest Liquid block felt knows of, for when the next is due.
    var lastBlockTime: Date? { recentBlocks.first?.time }

    private func startTimeline(_ timeline: ShrincsMoveTimeline) {
        moveTimeline = timeline
        save(timeline)
        Self.logTimeline("start", timeline)
    }

    /// Debug builds: each stamp on a move's timeline, for following a real
    /// move from the phone's log.
    private static func logTimeline(_ event: String, _ timeline: ShrincsMoveTimeline) {
        #if DEBUG
        let t0 = timeline.broadcastStartedAt
        func at(_ date: Date?) -> String { date.map { String(format: "+%.1fs", $0.timeIntervalSince(t0)) } ?? "-" }
        print("[timeline] \(Date()) \(event) tx=\(timeline.txid.prefix(10)) swap=\(timeline.swap) sent=\(at(timeline.sentAt)) lookup=\(at(timeline.lookupStartedAt)) seen=\(at(timeline.seenAt)) checks=\(timeline.witnessChecks.map { $0.map { $0 ? "1" : "0" }.joined() } ?? "-") block=\(at(timeline.blockAt))@\(timeline.blockHeight.map(String.init) ?? "-") sideSwap=\(at(timeline.sideSwapBlocksAt))/\(timeline.sideSwapBlocks) payout=\(at(timeline.payoutAt)) finished=\(timeline.isFinished)")
        #endif
    }

    /// Changes the timeline of the spend `txid`, whether on screen or kept.
    private func updateTimeline(_ txid: String, _ change: (inout ShrincsMoveTimeline) -> Void) {
        guard var timeline = moveTimeline?.txid == txid ? moveTimeline : timelinesByTxid[txid] else { return }
        let before = timeline
        change(&timeline)
        guard timeline != before else { return }
        if moveTimeline?.txid == txid { moveTimeline = timeline }
        save(timeline)
        Self.logTimeline("update", timeline)
    }

    /// When a step is seen to happen: now, except while a move is being
    /// picked up partway through, when what is found already happened.
    private func stampNow() -> Date { resumeStamp ?? Date() }

    /// Picks up the timeline of a move found partway through: the one kept
    /// with it, or a new one marked as picked up now, filled in from what
    /// Liquid, Blockstream and SideSwap still say. Returns whether it was new.
    @discardableResult
    private func resumeTimeline(spendTxid: String, swap: Bool, sentAbout: Date, orderId: String? = nil) -> Bool {
        if moveTimeline?.txid == spendTxid || timelinesByTxid[spendTxid] != nil {
            if moveTimeline?.txid != spendTxid { moveTimeline = timelinesByTxid[spendTxid] }
            // A timeline kept by a build that did not store the order yet.
            if let orderId { updateTimeline(spendTxid) { if $0.sideSwapOrderId == nil { $0.sideSwapOrderId = orderId } } }
            return false
        }
        let now = Date()
        var timeline = ShrincsMoveTimeline(
            txid: spendTxid, swap: swap,
            broadcastStartedAt: min(sentAbout, now), sentAt: min(sentAbout, now), lookupStartedAt: now
        )
        timeline.sideSwapOrderId = orderId
        timeline.resumedAt = now
        startTimeline(timeline)
        resumeStamp = now
        Task { await self.lookUpBlockstreamCheck(forTransaction: spendTxid, force: true) }
        return true
    }

    private func noteBlock(_ height: UInt32, txid: String) {
        updateTimeline(txid) { timeline in
            if timeline.blockAt == nil { timeline.blockAt = stampNow() }
            timeline.blockHeight = height
        }
    }

    private func notePayout(_ payoutTxid: String, txid: String) {
        updateTimeline(txid) { timeline in
            let now = stampNow()
            if timeline.blockAt == nil { timeline.blockAt = now }
            if timeline.sideSwapBlocksAt == nil { timeline.sideSwapBlocksAt = now }
            if timeline.payoutAt == nil { timeline.payoutAt = now }
            timeline.payoutTxid = payoutTxid
        }
    }

    private static let timelinesKey = "shrincs.moveTimelines"
    /// Enough for every receipt anyone scrolls back to; the oldest go first.
    private static let keptTimelines = 100

    private func save(_ timeline: ShrincsMoveTimeline) {
        guard isLive else { return }
        timelinesByTxid[timeline.txid] = timeline
        if timelinesByTxid.count > Self.keptTimelines {
            let oldest = timelinesByTxid.values.sorted { $0.broadcastStartedAt < $1.broadcastStartedAt }
            for old in oldest.prefix(timelinesByTxid.count - Self.keptTimelines) {
                timelinesByTxid[old.txid] = nil
            }
        }
        if let data = try? JSONEncoder().encode(Array(timelinesByTxid.values)) {
            UserDefaults.standard.set(data, forKey: Self.timelinesKey)
        }
    }

    private static func loadTimelines() -> [String: ShrincsMoveTimeline] {
        guard let data = UserDefaults.standard.data(forKey: timelinesKey),
              let list = try? JSONDecoder().decode([ShrincsMoveTimeline].self, from: data) else { return [:] }
        return Dictionary(list.map { ($0.txid, $0) }, uniquingKeysWith: { a, _ in a })
    }

    /// Catalogue pages: hold a move's timeline as it is.
    func showTimeline(_ timeline: ShrincsMoveTimeline?) {
        moveTimeline = timeline
    }

    // MARK: - SideSwap status helpers & persistence

    private static func describePegIn(_ entry: SideSwapClient.PegTxStatus) -> String {
        switch entry.txState {
        case "Done":
            return "Locked in the vault"
        case "Processing":
            return "Moving into the vault…"
        case "InsufficientAmount":
            return "Deposit below minimum"
        default:
            if let c = entry.detectedConfs, let t = entry.totalConfs, t > 0 {
                return "Confirming on Bitcoin (\(c)/\(t))…"
            }
            return "On its way into the vault…"
        }
    }

    /// SideSwap counts Liquid's blocks, then pays out: one step each. A step
    /// starts its clock when it is first seen, so the ring's estimate runs
    /// from there.
    private func notePegOut(_ entry: SideSwapClient.PegTxStatus) {
        let blocks = max(entry.totalConfs ?? 2, 1)
        let paying = entry.txState == "Processing" || entry.txState == "Done" || (entry.detectedConfs ?? 0) >= blocks
        let step = paying ? blocks : min(max(entry.detectedConfs ?? 0, 0), blocks - 1)
        var next = sendProgress
        next.swap = true
        next.count = blocks + 1
        if next.step != step || next.stepStartedAt == nil {
            next.step = max(step, next.step)
            next.stepStartedAt = next.step == 0 ? (spendStartedAt ?? Date()) : Date()
            next.usualWait = next.step >= blocks ? ShrincsSendProgress.usualPayoutWait : ShrincsSendProgress.usualBlockWait
        }
        if next != sendProgress { sendProgress = next }
        if paying, let txid = activePegOut?.spendTxid ?? state.spendTxid {
            updateTimeline(txid) { timeline in
                timeline.sideSwapBlocks = blocks
                timeline.sideSwapState = entry.txState
                if timeline.blockAt == nil { timeline.blockAt = stampNow() }
                if timeline.sideSwapBlocksAt == nil { timeline.sideSwapBlocksAt = stampNow() }
            }
        }
    }

    /// What SideSwap says about the open peg-out, applied: the payout has
    /// landed, SideSwap will not pay it, or it is still going. Returns true
    /// once the bitcoin is back, when there is nothing more to follow.
    ///
    /// SideSwap's states (its API documentation, `peg_status`): Detected,
    /// Processing, then Done with the payout's txid; or InsufficientAmount,
    /// final, when the amount does not cover the network fee. There is no
    /// other failed or refunded state. A failed order stays open, so the
    /// move keeps saying where the bitcoin is and how to reach SideSwap.
    private func applyPegOut(
        _ entry: SideSwapClient.PegTxStatus,
        order: SideSwapClient.PegOrder,
        path: ShrincsPath,
        announce: Bool
    ) async -> Bool {
        pegOutStatusText = Self.describePegOut(entry)
        notePegOut(entry)
        let txid = order.spendTxid ?? state.spendTxid
        // The order goes with the move, so its receipt keeps it.
        if let txid { updateTimeline(txid) { if $0.sideSwapOrderId == nil { $0.sideSwapOrderId = order.orderId } } }
        if let payoutTxid = entry.payoutTxid, !payoutTxid.isEmpty {
            state.btcPayoutTxid = payoutTxid
            state.btcPayoutSats = entry.payout
            if let txid { notePayout(payoutTxid, txid: txid) }
            pegOutStatusText = "Sent back to your Bitcoin wallet"
            state.utxo = nil
            clearActivePegOut()
            state.stage = .confirmed(path: path)
            await refreshBlockstreamCheck()
            await wallet?.sync()
            if announce { HapticFeedback.notification(.success) }
            return true
        }
        if entry.txState == Self.sideSwapNotPaidState, let txid {
            updateTimeline(txid) { timeline in
                let now = stampNow()
                if timeline.blockAt == nil { timeline.blockAt = now }
                if timeline.sideSwapBlocksAt == nil { timeline.sideSwapBlocksAt = now }
                if timeline.sideSwapFailedAt == nil { timeline.sideSwapFailedAt = now }
                timeline.sideSwapState = entry.txState
            }
        }
        return false
    }

    /// SideSwap's final state for a peg-out it will not pay.
    static let sideSwapNotPaidState = "InsufficientAmount"

    /// How long to wait before asking about an open peg-out again: every 5
    /// seconds for the first five minutes after the spend, while Liquid's
    /// blocks and a quick payout come; once a minute after that; and every
    /// 15 minutes once SideSwap has said it will not pay, in case its support
    /// sets it right.
    nonisolated static func pegOutPollInterval(sinceSpend: TimeInterval, failed: Bool) -> TimeInterval {
        if failed { return 15 * 60 }
        return sinceSpend < 5 * 60 ? 5 : 60
    }

    /// Follows an open peg-out the spend's own task is not following, until
    /// it ends: after a restart, or once the vault screen is closed. Each
    /// look is an ordinary refresh, so the vault screen, Home's vault row and
    /// History all see what it finds.
    private func keepWatchingOpenPegOut() {
        guard isLive, pegOutWatch == nil, !isFollowingSpend, hasOpenPegOut else { return }
        pegOutWatch = Task { [weak self] in
            while !Task.isCancelled {
                guard let self, let order = self.activePegOut, order.spendTxid != nil, !self.isFollowingSpend else { break }
                let failed = self.moveTimeline?.sideSwapFailed ?? false
                let wait = Self.pegOutPollInterval(sinceSpend: Date().timeIntervalSince(order.createdAt), failed: failed)
                try? await Task.sleep(for: .seconds(wait))
                guard !Task.isCancelled else { return }
                await self.refresh()
            }
            if !Task.isCancelled { self?.pegOutWatch = nil }
        }
    }

    private static func describePegOut(_ entry: SideSwapClient.PegTxStatus) -> String {
        switch entry.txState {
        case "Done":
            return "Back in your wallet"
        case "Processing":
            return "Sending back to your wallet…"
        case "InsufficientAmount":
            return "Amount below minimum"
        default:
            if let c = entry.detectedConfs, let t = entry.totalConfs, t > 0 {
                return "Returning to your wallet (\(c)/\(t))…"
            }
            return "Confirming on Liquid…"
        }
    }

    private func clearActivePegIn() {
        activePegIn = nil
        if !state.cmr.isEmpty {
            UserDefaults.standard.removeObject(forKey: Self.pegInKey(cmr: state.cmr, network: state.network))
        }
    }

    private func clearActivePegOut() {
        activePegOut = nil
        if !state.cmr.isEmpty {
            UserDefaults.standard.removeObject(forKey: Self.pegOutKey(cmr: state.cmr, network: state.network))
        }
    }

    private static func networkTag(_ network: LiquidNetwork) -> String {
        network == .mainnet ? "mainnet" : "testnet"
    }

    private static func pegInKey(cmr: String, network: LiquidNetwork) -> String {
        "shrincs.pegIn.\(networkTag(network)).\(cmr)"
    }

    private static func pegOutKey(cmr: String, network: LiquidNetwork) -> String {
        "shrincs.pegOut.\(networkTag(network)).\(cmr)"
    }

    private static func saveOrder(_ order: SideSwapClient.PegOrder, key: String) {
        if let data = try? JSONEncoder().encode(order) {
            UserDefaults.standard.set(data, forKey: key)
        }
    }

    private static func loadOrder(key: String) -> SideSwapClient.PegOrder? {
        guard let data = UserDefaults.standard.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(SideSwapClient.PegOrder.self, from: data)
    }

    private static func loadKnownPegInAddresses(forCMR cmr: String, network: LiquidNetwork) -> Set<String> {
        let arr = UserDefaults.standard.stringArray(forKey: "shrincs.pegInAddrs.\(networkTag(network)).\(cmr)") ?? []
        return Set(arr)
    }

    private static func saveKnownPegInAddresses(_ set: Set<String>, forCMR cmr: String, network: LiquidNetwork) {
        UserDefaults.standard.set(Array(set), forKey: "shrincs.pegInAddrs.\(networkTag(network)).\(cmr)")
    }

    private static func loadNextLeaf(forCMR cmr: String, network: LiquidNetwork) -> Int {
        let key = "shrincs.nextLeaf.\(networkTag(network)).\(cmr)"
        let stored = UserDefaults.standard.integer(forKey: key)
        if stored > 0 { return stored }
        if network == .testnet {
            return max(1, UserDefaults.standard.integer(forKey: "shrincs.nextLeaf.\(cmr)"))
        }
        return 1
    }

    private static func saveNextLeaf(_ leaf: Int, forCMR cmr: String, network: LiquidNetwork) {
        UserDefaults.standard.set(leaf, forKey: "shrincs.nextLeaf.\(networkTag(network)).\(cmr)")
    }
}

/// Minimal Blockstream Liquid Esplora (mainnet + testnet) + testnet faucet client.
private enum LiquidEsplora {
    struct UTXO: Decodable {
        let txid: String
        let vout: UInt32
        let value: UInt64?
        let asset: String?
    }

    struct TxStatus: Decodable {
        let confirmed: Bool
        let block_height: UInt32?
        let block_time: UInt64?
    }

    struct AddressTx: Decodable {
        struct Prevout: Decodable {
            let scriptpubkey_address: String?
            let value: UInt64?
        }

        struct Vin: Decodable {
            let txid: String?
            let vout: UInt32?
            let prevout: Prevout?
        }

        struct Vout: Decodable {
            let scriptpubkey_address: String?
            let scriptpubkey_type: String?
            let value: UInt64?
        }

        let txid: String
        let fee: UInt64?
        let vin: [Vin]
        let vout: [Vout]
        let status: TxStatus
    }

    enum ClientError: LocalizedError {
        case badResponse(String)

        var errorDescription: String? {
            switch self {
            case .badResponse(let detail): detail
            }
        }
    }

    static func utxos(for address: String, network: LiquidNetwork) async throws -> [UTXO] {
        let url = network.esploraBaseURL.appendingPathComponent("address/\(address)/utxo")
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ClientError.badResponse("Esplora UTXO lookup failed.")
        }
        return try JSONDecoder().decode([UTXO].self, from: data)
    }

    static func addressTransactions(for address: String, network: LiquidNetwork) async throws -> [AddressTx] {
        let url = network.esploraBaseURL.appendingPathComponent("address/\(address)/txs")
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ClientError.badResponse("Esplora transaction history lookup failed.")
        }
        return try JSONDecoder().decode([AddressTx].self, from: data)
    }

    static func recentBlocks(network: LiquidNetwork) async throws -> [ChainBlock] {
        let url = network.esploraBaseURL.appendingPathComponent("blocks")
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ClientError.badResponse("Esplora recent blocks lookup failed.")
        }
        return try ChainBlock.decodeEsploraBlocks(data)
    }

    static func transactionHex(txid: String, network: LiquidNetwork) async throws -> String {
        let url = network.esploraBaseURL.appendingPathComponent("tx/\(txid)/hex")
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let hex = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !hex.isEmpty else {
            throw ClientError.badResponse("Couldn't fetch funding transaction hex.")
        }
        return hex
    }

    static func transactionJSON(txid: String, network: LiquidNetwork) async throws -> Data {
        let url = network.esploraBaseURL.appendingPathComponent("tx/\(txid)")
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ClientError.badResponse("Esplora returned HTTP \((resp as? HTTPURLResponse)?.statusCode ?? 0).")
        }
        return data
    }

    static func broadcast(rawHex: String, network: LiquidNetwork) async throws -> String {
        let url = network.esploraBaseURL.appendingPathComponent("tx")
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.httpBody = Data(rawHex.utf8)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let body = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            let trimmed = body.prefix(140).replacingOccurrences(of: "\n", with: " ")
            let label = network == .mainnet ? "Liquid" : "Liquid Testnet"
            throw ClientError.badResponse(trimmed.isEmpty ? "The \(label) node refused this transaction." : "Broadcast refused: \(trimmed)")
        }
        return body
    }

    static func confirmedHeight(txid: String, network: LiquidNetwork) async throws -> UInt32? {
        let url = network.esploraBaseURL.appendingPathComponent("tx/\(txid)/status")
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            return nil
        }
        let status = try JSONDecoder().decode(TxStatus.self, from: data)
        return status.confirmed ? status.block_height : nil
    }

    static func requestFaucet(address: String) async throws -> String {
        var components = URLComponents(string: "https://liquidtestnet.com/faucet")!
        components.queryItems = [
            URLQueryItem(name: "address", value: address),
            URLQueryItem(name: "action", value: "lbtc"),
        ]
        let (data, resp) = try await URLSession.shared.data(from: components.url!)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ClientError.badResponse("Liquid Testnet faucet did not respond.")
        }
        return String(data: data, encoding: .utf8) ?? ""
    }
}

/// How far a sent spend has got: Liquid's blocks and, on mainnet, SideSwap's
/// payout, one step each. The ring over the picture's words shows the step
/// under way, filling on an estimate of the usual wait until it is done.
struct ShrincsSendProgress: Equatable, Sendable {
    /// A Liquid block comes about once a minute.
    static let usualBlockWait: TimeInterval = 60
    /// SideSwap sends the bitcoin a few minutes after the last block it waits for.
    static let usualPayoutWait: TimeInterval = 300

    /// Steps in all.
    var count = 1
    /// The step under way, from 0.
    var step = 0
    /// When the step under way began; nil reads as when the ring appeared.
    var stepStartedAt: Date?
    var usualWait: TimeInterval = usualBlockWait
    /// Mainnet: the spend goes on through SideSwap to the Bitcoin wallet, and
    /// every step after the first block is the swap's.
    var swap = false

    /// Liquid blocks still to come before SideSwap pays out.
    var blocksLeft: Int { max(count - 1 - step, 0) }
    /// On the swap's last step: SideSwap is sending the bitcoin.
    var isPayingOut: Bool { swap && step >= count - 1 }
}
