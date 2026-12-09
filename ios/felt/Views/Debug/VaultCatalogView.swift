import ShrincsKit
import SwiftUI
import VaultKit

#if DEBUG
/// The vault's screens with made-up states, for looking at them without a
/// vault: `SHOW_COMPONENT_CATALOG=vault-protected` and its siblings.
enum VaultCatalogPage: String {
    case row = "vault-row"
    case intro = "vault-intro"
    /// The sheet Move bitcoin in opens when the wallet holds too little.
    case short = "vault-short"
    case movingIn = "vault-moving-in"
    case movingInLate = "vault-moving-in-late"
    case protected = "vault-protected"
    case guarding = "vault-guarding"
    case opening = "vault-opening"
    case sending = "vault-sending"
    case movingOut = "vault-moving-out"
    case movedOut = "vault-moved-out"
    case settled = "vault-settled"
    case espresso = "vault-espresso"
    case demo = "vault-demo"
    /// Vault moves in the activity, and their receipts.
    case moves = "vault-moves"
    case moveIn = "vault-move-in"
    case moveOut = "vault-move-out"
    case moveOutPending = "vault-move-out-pending"
    case shrincs = "vault-shrincs"
    case shrincsStateless = "vault-shrincs-stateless"
    case shrincsSigning = "vault-shrincs-signing"
    case shrincsBlockstream = "vault-shrincs-blockstream"
    /// The move back out, step by step: running, finished and folded, and the
    /// worst (a check that did not pass, Blockstream not reached).
    case shrincsTimeline = "vault-shrincs-timeline"
}

/// Made-up vault states on a made-up chain, shared by the catalogue and the demo.
enum VaultSamples {
    /// The newest block in the samples.
    static let tip: UInt32 = 978_929

    static func status(
        _ stage: VaultStatus.Stage, tip: UInt32 = tip, late: Bool = false, now: Date = Date(),
        data: CatalogData = .demo
    ) -> VaultStatus {
        let waiting = stage == .movingIn || stage == .movingOut
        // Worst: everything there is, moved at the top of a fee spike.
        // One: the least a vault takes. Empty: no fee known, no wait known.
        // Many: waiting for days, or locked a thousand blocks ago.
        let amount: UInt64 = switch data {
        case .worst: CatalogSamples.allTheBitcoin
        case .one: 10_000
        default: 15_000
        }
        let fee: UInt64 = switch data {
        case .worst: 530_000
        case .empty: 0
        default: 2_122
        }
        let waited: TimeInterval = data == .many ? CatalogSamples.stuck : (late ? 26 * 60 : 4 * 60)
        let level: VaultLevel = data == .worst ? .level80 : .level72
        var status = VaultStatus(
            stage: stage,
            payment: waiting
                ? VaultStatus.Payment(
                    id: "6fff3c1d0a2b4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5a59f",
                    sentAt: now.addingTimeInterval(-waited),
                    fee: data == .empty ? 0 : (stage == .movingIn ? (data == .worst ? CatalogSamples.spikeFee : 153) : fee),
                    usualWait: data == .empty ? nil : 10 * 60
                )
                : nil,
            amount: amount,
            fee: fee,
            address: "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f",
            level: level,
            expectedTries: level.expectedTries, forgeryBits: level.forgeryBits
        )
        let held: UInt32 = data == .many ? 1_000 : 1
        switch stage {
        case .movingIn: break
        case .protected, .opening, .sending: status.inHeight = tip - held
        case .movingOut: status.inHeight = tip - held - 1
        case .movedOut: status.inHeight = tip - held - 2; status.outHeight = tip
        }
        return status
    }
}

extension VaultSamples {
    /// The payment that moved 10,000 sat into a vault, two blocks before the tip.
    static func moveIn(now: Date = Date()) -> WalletTransaction {
        WalletTransaction(
            id: "4098fe45c1d27a8b93e06f5d24c18b7a90e3f62d5b14c08a7e93d61f2b5e70c77".prefix(64).description,
            amount: 10_000, type: .outgoing, date: now.addingTimeInterval(-9 * 60), status: .completed,
            fee: 221, address: "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f",
            confirmedHeight: tip - 2, confirmedAt: now.addingTimeInterval(-7 * 60)
        )
    }

    /// The vault's spend that moved it back, at the tip or still waiting.
    static func moveOut(pending: Bool = false, now: Date = Date()) -> WalletTransaction {
        WalletTransaction(
            id: "ea752cd7b9104f6e83a2c5d71e09b84f6a3d2c15e7b90f48a16c3e25d7b20f04c".prefix(64).description,
            amount: 7_878, type: .incoming, date: now.addingTimeInterval(-3 * 60),
            status: pending ? .pending : .completed,
            address: "bc1qwn7ksg0x4ue2jq8d5h6rlc3t9vymp0a2fhrjp49",
            confirmedHeight: pending ? nil : tip, confirmedAt: pending ? nil : now.addingTimeInterval(-60)
        )
    }

    static var trip: VaultTrip {
        VaultTrip(fundingID: moveIn().id, spendID: moveOut().id, held: 10_000, level: .level72)
    }

    /// Recent activity with a vault trip at its top, newest first.
    static func activity(pending: Bool = false) -> WalletSnapshot {
        WalletSnapshot(balance: 100_657, transactions: [
            moveOut(pending: pending), moveIn(), CatalogSamples.received, CatalogSamples.sent,
        ])
    }

    /// What Espresso's list says at each stage: waiting while the spend is
    /// on its way, checked once it is back.
    static func espresso(_ stage: VaultStatus.Stage) -> EspressoChecks.State? {
        switch stage {
        case .movingOut: .waitingForBlock
        case .movedOut: espressoCheck.map { .checked($0) }
        default: nil
        }
    }

    /// Modelled on a real level-72 entry in Espresso's list, with made-up transactions.
    static let espressoCheck: EspressoCheck? = {
        let json = """
        {"version":1,"chain":"main","updated":1796590735,"start_height":978243,
         "tip":{"height":979065,"hash":"00000000000000000001d38d31a10e7f27be4b6c49efa19b455b971c82ab6620"},
         "entries":[
          {"id":"c81d:funding:0","txid":"c81d3a5f02b9e47c6d10a83f5e27b94c1d06f8a2e53b7c90d41e6a28f7b3c05e","kind":"funding","n":0,
           "mode":"segwit","layout":"p2wsh-pins","level":72,"height":978925,"position":442,"time":1796570412,
           "block_hash":"000000000000000000017f3be0a95c2d84e61b7f09ac3d52e8b4f10c6a97d2b5",
           "miner":{"tag":"Mined by AntPool","pool":"AntPool"},"fee":312,"vsize":189,"fee_rate":1.65,"value":50000,
           "spent_by":{"txid":"4b1f09c2e7a35d6810f2c4b9a7e06d13c58b2f7a9e41d0c63b85f27e19ad04c7","input":0,"height":978931},
           "derived":true,"details":{},"checks":{"script_hash":true},"ok":true},
          {"id":"4b1f:spend:0","txid":"4b1f09c2e7a35d6810f2c4b9a7e06d13c58b2f7a9e41d0c63b85f27e19ad04c7","kind":"spend","n":0,
           "mode":"segwit","layout":"p2wsh-pins","level":72,"D":[57,59,59,59,59,59,59,59,59],"forgery_bits":72.09,
           "script_bytes":1985,"script_ops":201,"script_sha256":"7d02c4e9a1b85f36e0d94c7b12a8f5e39c60b1d47e2a83f95c0d6b18e47a2f3c",
           "height":978931,"block_hash":"00000000000000000000a41f7c2e9b5d38016fe4c92b7a05d1e3f86b2c49d0e7","position":1277,
           "time":1796574120,"miner":{"tag":"/f2pool/m","pool":"F2Pool"},"fee":2120,"vsize":1060,"fee_rate":2.0,
           "value":50000,"out_value":47880,"funding":{"txid":"c81d3a5f02b9e47c6d10a83f5e27b94c1d06f8a2e53b7c90d41e6a28f7b3c05e","vout":0,"height":978925},
           "checks":{"script_hash":true,"relay":true,"model":true,"consensus":true,"rebuilt":true,"arrangements":true,"t_lengths":true},
           "ok":true,"details":{"witness_items":51,"witness_bytes":3854,"model":"accepted","arrangements":120,"cutoff":120,
           "forgery_bits_spend":72.09,"t_lengths":[57,59,59,59,59,59,59,59,59]}}
         ],"mempool":[]}
        """
        guard let index = try? EspressoIndex.decode(Data(json.utf8)),
              case .listed(let check) = index.outcome(
                  spend: "4b1f09c2e7a35d6810f2c4b9a7e06d13c58b2f7a9e41d0c63b85f27e19ad04c7",
                  funding: "c81d3a5f02b9e47c6d10a83f5e27b94c1d06f8a2e53b7c90d41e6a28f7b3c05e",
                  spendHeight: 978_931
              ) else { return nil }
        return check
    }()
}

struct VaultCatalogView: View {
    let page: VaultCatalogPage
    var data: CatalogData = .demo
    @EnvironmentObject private var walletManager: WalletManager

    /// The wallet with a vault trip in its activity, for the move pages.
    private func showTrip(pending: Bool = false) {
        VaultManager.shared.showTripsForPreview([VaultSamples.trip])
        walletManager.showActivityForPreview(VaultSamples.activity(pending: pending))
        walletManager.showRecentBlocksForPreview(CatalogSamples.blocks(tip: VaultSamples.tip))
    }

    private func moveReceipt(_ transaction: WalletTransaction, pending: Bool = false) -> some View {
        Color.clear
            .sheet(isPresented: .constant(true)) {
                TransactionDetailView(transaction: transaction)
                    .environmentObject(walletManager)
            }
            .task { showTrip(pending: pending) }
    }

    /// The newest block: far in the future in the worst case.
    private var tip: UInt32 { data == .worst ? CatalogSamples.farTip : VaultSamples.tip }

    private func status(_ stage: VaultStatus.Stage, late: Bool = false) -> VaultStatus {
        VaultSamples.status(stage, tip: tip, late: late, data: data)
    }

    private func vault(_ stage: VaultStatus.Stage, late: Bool = false) -> some View {
        VaultView(
            status: status(stage, late: late), blocks: CatalogSamples.blocks(tip: tip),
            explorerURL: URL(string: "https://mempool.space"),
            publicListURL: VaultExplainer.publicListURL,
            espresso: VaultSamples.espresso(stage),
            onMoveOut: {}, onCancel: {}, onDone: {}
        )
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
                        VaultRow(status: status(.protected)) {}
                        SectionHeader(title: "Recent activity")
                            .padding(.horizontal, 4)
                            .padding(.top, 16)
                            .padding(.bottom, 14)
                        ForEach(CatalogSamples.snapshot(for: data.sample).transactions.prefix(3)) { transaction in
                            TransactionRowView(transaction: transaction) {}
                        }
                    }
                    .padding(.horizontal, 16)
                }
            case .intro:
                VaultIntroView(selectedLevel: data == .worst ? .level80 : .level72) {}
            case .short:
                // Empty: nothing held and no fee known. Worst: a fee spike.
                VaultShortfallSheet(
                    shortfall: VaultShortfall(
                        least: data == .worst ? 1_590_000 : 10_000,
                        held: data == .empty ? 0 : (data == .worst ? 1_234_567 : 4_200),
                        moveInFee: data == .empty ? nil : (data == .worst ? 81_000 : 306)
                    ),
                    onReceive: {}
                )
            case .movingIn:
                vault(.movingIn)
            case .movingInLate:
                vault(.movingIn, late: true)
            case .protected:
                vault(.protected)
            case .guarding:
                // Five blocks after the vault's own: its block has left the strip.
                VaultView(
                    status: status(.protected), blocks: CatalogSamples.blocks(tip: tip + 4),
                    explorerURL: URL(string: "https://mempool.space"), publicListURL: VaultExplainer.publicListURL,
                    onMoveOut: {}, onCancel: {}, onDone: {}
                )
            case .opening:
                // Worst: an unlucky search, three times the usual tries.
                vault(.opening(tries: data == .worst ? 43_453_560 : 3_204_518))
            case .sending:
                vault(.sending)
            case .movingOut:
                vault(.movingOut)
            case .movedOut:
                vault(.movedOut)
            case .settled:
                // Four blocks after the one that brought it back: the vault's
                // grid with its check.
                VaultView(
                    status: status(.movedOut), blocks: CatalogSamples.blocks(tip: tip + 4),
                    explorerURL: URL(string: "https://mempool.space"), publicListURL: VaultExplainer.publicListURL,
                    onMoveOut: {}, onCancel: {}, onDone: {}
                )
            case .espresso:
                // Espresso's section in each state, open.
                ScrollView {
                    VStack(spacing: 20) {
                        if let check = VaultSamples.espressoCheck {
                            EspressoCheckSection(state: .checked(check), startsOpen: true)
                        }
                        EspressoCheckSection(state: .waitingForBlock, startsOpen: true)
                        EspressoCheckSection(
                            state: .notListed(lookedAt: Date().addingTimeInterval(-60), scannedPast: false, unreachable: false),
                            startsOpen: true
                        )
                    }
                    .padding(20)
                }
                .navigationTitle("Espresso's check")
                .navigationBarTitleDisplayMode(.inline)
            case .demo:
                VaultPreviewView()
            case .moves:
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        SectionHeader(title: "Vault")
                            .padding(.horizontal, 4)
                            .padding(.top, 16)
                            .padding(.bottom, 14)
                        VaultRow(status: nil) {}
                        SectionHeader(title: "Recent activity")
                            .padding(.horizontal, 4)
                            .padding(.top, 16)
                            .padding(.bottom, 14)
                        ForEach(walletManager.transactions) { transaction in
                            TransactionRowView(transaction: transaction) {}
                        }
                    }
                    .padding(.horizontal, 16)
                }
                .task { showTrip() }
            case .moveIn:
                moveReceipt(VaultSamples.moveIn())
            case .moveOut:
                moveReceipt(VaultSamples.moveOut())
            case .moveOutPending:
                moveReceipt(VaultSamples.moveOut(pending: true), pending: true)
            case .shrincs:
                ShrincsCatalogHost(initial: Self.shrincsState(for: data, forceStateless: false))
                    .id("shrincs-\(data)")
            case .shrincsStateless:
                ShrincsCatalogHost(initial: Self.shrincsState(for: data, forceStateless: true))
                    .id("shrincs-stateless-\(data)")
            case .shrincsSigning:
                // A spend being signed where the vault stands, held at one
                // step: the chains out and waiting (empty), the signer running
                // (demo, and the fallback for worst), and signed (one, many).
                ShrincsCatalogHost(
                    initial: Self.shrincsSigningState(for: data),
                    signingStep: Self.shrincsSigningStep(for: data)
                )
                .id("shrincs-signing-\(data)")
            case .shrincsBlockstream:
                ScrollView {
                    // A receipt's check, built from Blockstream's record:
                    // checked, still being read, and not reached.
                    VStack(spacing: 20) {
                        let check = Self.blockstreamCheckSample(for: data)
                        let network: LiquidNetwork = data == .worst ? .mainnet : .testnet
                        ForEach(Array(Self.receiptChecks(check, data: data).enumerated()), id: \.offset) { _, state in
                            ShrincsMoveTimelineCard(
                                timeline: .record(txid: check.txid, state: state, network: network),
                                check: { if case .checked(let c) = state { c } else { nil } }(),
                                blockstreamUnreachable: { if case .unreachable = state { true } else { false } }(),
                                isLive: false,
                                onLookAgain: {}
                            )
                        }
                    }
                    .padding(20)
                }
                .navigationTitle("Blockstream's check")
                .navigationBarTitleDisplayMode(.inline)
            case .shrincsTimeline:
                ScrollView {
                    VStack(spacing: 20) {
                        ForEach(Array(Self.timelineSamples(for: data).enumerated()), id: \.offset) { _, sample in
                            ShrincsMoveTimelineCard(
                                timeline: sample.timeline,
                                check: sample.timeline.seenAt == nil ? nil : Self.blockstreamCheckSample(for: data),
                                blockstreamUnreachable: sample.unreachable,
                                lastBlock: Date().addingTimeInterval(-25),
                                isLive: sample.live
                            )
                        }
                    }
                    .padding(20)
                }
                .navigationTitle("Moving out")
                .navigationBarTitleDisplayMode(.inline)
            }
        }
    }
}

private struct ShrincsCatalogHost: View {
    @StateObject private var controller: ShrincsVaultController

    init(initial: ShrincsVaultState, signingStep: ShrincsSigningStep = .preparing) {
        _controller = StateObject(wrappedValue: ShrincsVaultController(
            initial: initial, isLive: false, signingStep: signingStep
        ))
    }

    var body: some View {
        ShrincsVaultView(controller: controller)
    }
}

private extension VaultCatalogView {
    /// Worst-case & edge fixtures for `break-ui` testing through `felt`'s existing `CatalogData` switch.
    static func shrincsState(for data: CatalogData, forceStateless: Bool) -> ShrincsVaultState {
        var s = ShrincsVaultState.testnetSample
        switch data {
        case .demo:
            break
        case .worst:
            s.amountSats = CatalogSamples.allTheBitcoin
            s.feeSats = 530_000
            s.nextLeaf = 191 // exhausted stateful spine -> forces stateless fallback
            s.confirmedHeight = CatalogSamples.farTip
        case .empty:
            s.stage = .empty
            s.amountSats = 0
            s.spendTxid = nil
        case .one:
            s.amountSats = 10_000
            s.nextLeaf = 1
        case .many:
            // Leaf 189 signed and confirmed: as in a live spend, it was marked
            // spent as it signed, so the vault's next leaf is 190.
            s.nextLeaf = 190
            s.stage = .confirmed(path: .stateful(leaf: 189))
        }
        if forceStateless { s.stateLost = true }
        return s
    }

    /// A vault part-way through signing a spend: the last leaf but one for
    /// many, the fallback for worst.
    static func shrincsSigningState(for data: CatalogData) -> ShrincsVaultState {
        var s = ShrincsVaultState.testnetSample
        s.spendTxid = nil
        switch data {
        case .worst:
            s.amountSats = CatalogSamples.allTheBitcoin
            s.feeSats = 530_000
            s.nextLeaf = 191
            s.stage = .signing(path: .statelessFallback)
        // Signed: as in a live spend, the leaf is already marked spent, so the
        // vault's next leaf is one past the leaf this spend is signing with.
        case .many:
            s.nextLeaf = 190
            s.lastSigningMs = 12_450
            s.stage = .signing(path: .stateful(leaf: 189))
        case .one:
            s.nextLeaf = 2
            s.lastSigningMs = 38
            s.stage = .signing(path: .stateful(leaf: 1))
        case .demo, .empty:
            s.stage = .signing(path: .stateful(leaf: s.nextLeaf))
        }
        return s
    }

    static func shrincsSigningStep(for data: CatalogData) -> ShrincsSigningStep {
        switch data {
        case .empty: .preparing
        case .one, .many: .found(chainSteps: ShrincsUnfold.sampleChainSteps)
        case .demo, .worst: .grinding
        }
    }

    /// Timelines for the catalogue: one running and one finished for the data
    /// asked for, and for worst, Blockstream not reached and a failed check.
    static func timelineSamples(for data: CatalogData) -> [(timeline: ShrincsMoveTimeline, live: Bool, unreachable: Bool)] {
        let swap = data != .one
        var running = ShrincsMoveTimeline.sample(swap: swap, finished: false)
        var finished = ShrincsMoveTimeline.sample(swap: swap)
        switch data {
        case .empty:
            running.seenAt = nil
            running.witnessChecks = nil
            return [(running, true, false)]
        case .worst:
            var unreached = running
            unreached.seenAt = nil
            unreached.witnessChecks = nil
            finished.witnessChecks = [true, false, true, true, true]
            finished.sideSwapBlocks = 5
            return [
                (unreached, true, true), (running, true, false), (finished, false, false),
                (.lateSample(), true, false), (.lateSample(failed: true), false, false),
            ]
        case .many:
            finished.sideSwapBlocks = 3
            return [(running, true, false), (finished, false, false)]
        default:
            return [(running, true, false), (finished, false, false)]
        }
    }

    /// Blockstream's check on a receipt, in each state it can be in.
    static func receiptChecks(_ check: BlockstreamEsploraCheck, data: CatalogData) -> [BlockstreamCheckState] {
        let unreachable = data == .worst
            ? "The request timed out while connecting to blockstream.info/liquid/api/tx/61c82cfcdcd2e506b15545da76f3cb8b635bc9283415fb8f8b6e1310fe633097"
            : "Offline"
        return data == .empty ? [.looking] : [.checked(check), .looking, .unreachable(unreachable)]
    }

    static func blockstreamCheckSample(for data: CatalogData) -> BlockstreamEsploraCheck {
        switch data {
        case .worst:
            return BlockstreamEsploraCheck(
                network: .mainnet,
                txid: "61c82cfcdcd2e506b15545da76f3cb8b635bc9283415fb8f8b6e1310fe633097",
                version: 2,
                locktime: 4_178_579,
                size: 58_420,
                weight: 59_812,
                discountVsize: 14_953,
                fee: 530_000,
                confirmed: false,
                blockHeight: nil,
                blockHash: nil,
                blockTime: nil,
                witnessLengths: [23_514, 7_420, 32, 33],
                leafVersionHex: "0xbe",
                witnessCMRHex: "9591888f03465b21d96f6406cd4ac2127214ae6a1fb52c88fec40766e5840f47",
                expectedCMR: "9591888f03465b21d96f6406cd4ac2127214ae6a1fb52c88fec40766e5840f47",
                rawJSON: BlockstreamEsploraCheck.liveTestnetSample.rawJSON,
                costMWU: 51_451_322,
                signingMs: 12_450,
                leafIndex: 190
            )
        default:
            return .liveTestnetSample
        }
    }
}

/// The vault's screens to tap through on a phone before the real vault
/// exists: made-up amounts on a made-up clock and a made-up chain, where a
/// block comes three seconds after each payment. No bitcoin moves.
struct VaultPreviewView: View {
    @State private var status: VaultStatus?
    @State private var search: VaultSearchBoard?
    @State private var selectedLevel: VaultLevel = .level72
    @State private var pausedTries: UInt64 = 0
    @State private var priorElapsed: TimeInterval = 0
    @State private var tip = VaultSamples.tip
    @State private var clock: Task<Void, Never>?
    @State private var visit = 0
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Group {
            if let status {
                VaultView(
                    status: status, search: search, blocks: CatalogSamples.blocks(tip: tip),
                    onMoveOut: open, onCancel: cancel, onDone: leave
                )
                // Back to Home from a move in, here with no Home to go to:
                // as if the vault were left and opened again.
                .id(visit)
            } else {
                VaultIntroView(
                    selectedLevel: selectedLevel,
                    onSelectLevel: { selectedLevel = $0 },
                    onMoveIn: moveIn
                )
            }
        }
        .onDisappear { clock?.cancel() }
    }

    private func sample(_ stage: VaultStatus.Stage) -> VaultStatus {
        var sample = VaultSamples.status(stage, tip: tip)
        sample.level = selectedLevel
        sample.expectedTries = selectedLevel.expectedTries
        sample.forgeryBits = selectedLevel.forgeryBits
        sample.pausedTries = stage == .protected && pausedTries > 0 ? pausedTries : nil
        // In the demo the payment has only just gone out.
        if var payment = sample.payment {
            payment.sentAt = Date().addingTimeInterval(-60)
            sample.payment = payment
        }
        // Its blocks are the ones the demo mined.
        sample.inHeight = inHeight
        if stage == .movedOut { sample.outHeight = tip }
        return sample
    }

    @State private var inHeight: UInt32?

    /// A block arrives after three seconds.
    private func moveIn() {
        inHeight = nil
        pausedTries = 0
        priorElapsed = 0
        status = sample(.movingIn)
        run {
            try await Task.sleep(for: .seconds(3))
            tip += 1
            inHeight = tip
            status = sample(.protected)
        }
    }

    /// The search runs for eight seconds on six made-up cores, two of them
    /// twice as fast, then the payment takes three more.
    private func open() {
        run {
            let level = selectedLevel
            let resumed = pausedTries
            let prior = priorElapsed
            var board = VaultSearchBoard.starting(level: level, resumedFrom: resumed, priorElapsed: prior, threads: 6)
            let start = Date()
            search = board
            status = sample(.opening(tries: resumed))
            let scale: UInt64 = level == .level80 ? 40 : 1
            for _ in 0..<32 {
                try await Task.sleep(for: .milliseconds(250))
                for lane in board.lanes.indices {
                    board.lanes[lane] += (lane < 2 ? 2 : 1) + (Bool.random() ? 1 : 0)
                }
                board.tries = UInt64(board.lanes.reduce(0, +)) * VaultSearchBoard.pieceSize * scale
                board.elapsed = Date().timeIntervalSince(start)
                board.triesPerSecond = board.elapsed > 0 ? Double(board.tries) / board.elapsed : 0
                search = board
                status = sample(.opening(tries: board.totalTries))
            }
            board.foundBy = Int.random(in: 0..<6)
            board.tries += VaultSearchBoard.pieceSize / 2
            pausedTries = 0
            priorElapsed = 0
            search = board
            status = sample(.sending)
            try await Task.sleep(for: .seconds(2))
            status = sample(.movingOut)
            try await Task.sleep(for: .seconds(4))
            tip += 1
            status = sample(.movedOut)
        }
    }

    private func cancel() {
        if selectedLevel == .level80, let current = search {
            pausedTries = current.totalTries
            priorElapsed = current.totalElapsed
        }
        clock?.cancel()
        search = nil
        status = sample(.protected)
    }

    private func leave() {
        if status?.stage == .movedOut { finish() } else { visit += 1 }
    }

    private func finish() {
        clock?.cancel()
        status = nil
        dismiss()
    }

    private func run(_ work: @escaping @MainActor () async throws -> Void) {
        clock?.cancel()
        clock = Task { @MainActor in try? await work() }
    }
}
#endif
