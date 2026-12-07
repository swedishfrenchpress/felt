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
        case .stateful(let leaf): "Stateful · leaf \(leaf)"
        case .statelessFallback: "Stateless fallback"
        }
    }
}

/// Live or simulated state of a Liquid SHRINCS Simplicity vault.
struct ShrincsVaultState: Equatable {
    enum Stage: Equatable {
        /// Deriving key & compiling the Simplicity contract.
        case loading
        /// Nothing locked yet; ready to fund the Liquid Testnet Simplicity address.
        case empty
        /// Requesting tL-BTC from the Liquid Testnet faucet and waiting for Esplora.
        case funding
        /// L-BTC locked in the Simplicity P2TR (`0xbe`) contract.
        case protected
        /// Building the SHRINCS signature (WOTS+C chains + Merkle path) and verifying on BitMachine.
        case signing(path: ShrincsPath)
        /// Broadcast to Liquid; waiting for the next 1-minute block.
        case confirming(path: ShrincsPath)
        /// Confirmed in a Liquid block.
        case confirmed(path: ShrincsPath)
    }

    struct FundingUTXO: Equatable {
        let txid: String
        let vout: UInt32
        let value: UInt64
    }

    /// Maximum compact stateful leaves on the SHRINCS_L unbalanced XMSS spine.
    static let maxStatefulLeaves = 190

    var stage: Stage
    var amountSats: UInt64
    var feeSats: UInt64
    /// Next unused stateful leaf index (`1...190`; `191` means all stateful leaves are spent).
    var nextLeaf: Int
    /// Whether local leaf state was lost (simulated seed restore -> stateless fallback).
    var stateLost: Bool
    /// Simplicity Commitment Merkle Root (CMR) of the vault contract.
    var cmr: String
    /// Liquid Testnet P2TR (`0xbe`) vault address.
    var address: String
    /// Live funding UTXO currently locked in the vault, when known.
    var utxo: FundingUTXO?
    /// Real Liquid Testnet spend transaction ID once broadcast.
    var spendTxid: String?
    /// Liquid block height when confirmed.
    var confirmedHeight: UInt32?
    /// Measured values from the most recent real `ShrincsEngine.spend` call.
    var lastPrunedProgramBytes: Int?
    var lastWitnessBytes: Int?
    var lastCostMWU: UInt64?
    var lastSigningMs: UInt64?
    var lastVsize: Int?

    var statefulExhausted: Bool { nextLeaf > Self.maxStatefulLeaves }

    var activePath: ShrincsPath {
        (stateLost || statefulExhausted) ? .statelessFallback : .stateful(leaf: nextLeaf)
    }

    var receivedSats: UInt64 {
        amountSats > feeSats ? amountSats - feeSats : 0
    }

    /// Pre-populated with the real Liquid Testnet SHRINCS spend verified in the spike (for catalog previews).
    static let testnetSample = ShrincsVaultState(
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
        stage: .loading,
        amountSats: 0,
        feeSats: 5_000,
        nextLeaf: 1,
        stateLost: false,
        cmr: "",
        address: "",
        utxo: nil,
        spendTxid: nil,
        confirmedHeight: nil
    )

    static func explorerURL(txid: String) -> URL? {
        LiquidNetwork.testnet.explorerTransactionURL(txid: txid)
    }
}

/// Live Liquid Testnet SHRINCS vault controller backed by `ShrincsKit`
/// (pure-Rust SHRINCS_L signer + `simplicityhl` compiler + local `BitMachine`
/// verification + Liquid Testnet Esplora).
@MainActor
final class ShrincsVaultController: ObservableObject {
    /// Liquid Testnet faucet return address used as the default destination for live spends.
    static let faucetReturnAddress =
        "tlq1qq2tmze58e74rl0tw9cx23j47zxk0ddas95gdy0j2wzkcuejxwj8yypv93ju8yay2s3r4y6fwpuw0l322965qvse6u6zdd5mf5"

    @Published var state: ShrincsVaultState
    @Published var errorMessage: String?
    /// Independent verification read from Blockstream's Liquid Testnet Esplora JSON API.
    @Published var blockstreamCheck: BlockstreamCheckState
    @Published var isLookingUpBlockstream = false
    /// Visual progress (`0...1`) of the WOTS+C hash-chain assembly overlay.
    @Published var assemblyProgress: Double = 0
    /// Whether the signing animation has completed and bloomed the root.
    @Published var assemblyDone = false
    /// Controls the pushed signing overlay (mirrors `VaultView.showsSearch`).
    @Published var showsSigning = false
    /// Actual 64 WOTS+C digit lengths from the latest real signature (or nil for preview).
    @Published var chainSteps: [Int]?

    let isLive: Bool
    private var seed: Data?
    private var task: Task<Void, Never>?

    init(initial: ShrincsVaultState = .loadingInitial, isLive: Bool = true) {
        self.state = initial
        self.isLive = isLive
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

    /// Derive the real SHRINCS Simplicity vault from the wallet's mnemonic and sync with Liquid Testnet Esplora.
    func attach(mnemonic: String?) async {
        guard isLive else { return }
        let entropy = Data((mnemonic ?? "felt-liquid-testnet-shrincs-demo").utf8)
        let derived = ShrincsEngine.deriveSeed(from: entropy)
        if seed == derived, !state.address.isEmpty {
            await refresh()
            return
        }
        seed = derived
        errorMessage = nil
        state.stage = .loading

        do {
            let info = try await Task.detached(priority: .userInitiated) {
                try ShrincsEngine.vaultInfo(seed: derived, network: .testnet)
            }.value
            state.cmr = info.cmr
            state.address = info.address
            state.nextLeaf = Self.loadNextLeaf(forCMR: info.cmr)
            if case .waitingForSpend = blockstreamCheck {
                blockstreamCheck = .waitingForSpend(
                    cmr: info.cmr,
                    prunedBytes: state.activePath.prunedProgramBytes,
                    costMWU: state.activePath.costMWU
                )
            }
            await refresh()
        } catch {
            errorMessage = error.localizedDescription
            state.stage = .empty
        }
    }

    /// Poll Liquid Testnet Esplora for live UTXOs at this SHRINCS Simplicity vault address.
    func refresh() async {
        guard isLive, !state.address.isEmpty else { return }
        errorMessage = nil
        do {
            let utxos = try await LiquidEsplora.utxos(for: state.address)
            if let spendable = utxos.first(where: { $0.value > state.feeSats }) {
                state.utxo = ShrincsVaultState.FundingUTXO(
                    txid: spendable.txid,
                    vout: spendable.vout,
                    value: spendable.value
                )
                state.amountSats = spendable.value
                if case .confirming = state.stage {
                    // Wait for broadcast spend to consume the UTXO.
                } else {
                    state.stage = .protected
                }
            } else {
                state.utxo = nil
                if case .confirming(let path) = state.stage, let txid = state.spendTxid {
                    if let height = try? await LiquidEsplora.confirmedHeight(txid: txid) {
                        state.confirmedHeight = height
                        state.stage = .confirmed(path: path)
                    }
                } else if case .confirmed = state.stage {
                    // Keep the confirmed receipt on screen until the user taps Done / Try next.
                } else {
                    state.amountSats = 0
                    state.stage = .empty
                }
            }
        } catch {
            errorMessage = "Couldn't reach Liquid Testnet Esplora: \(error.localizedDescription)"
            if case .loading = state.stage { state.stage = .empty }
        }
    }

    /// Request 100,000 sat tL-BTC from the public Liquid Testnet faucet to this vault address.
    func fundFromFaucet() {
        guard isLive, !state.address.isEmpty else {
            state.amountSats = 100_000
            state.stage = .protected
            return
        }
        task?.cancel()
        errorMessage = nil
        state.stage = .funding
        let address = state.address

        task = Task { [weak self] in
            guard let self else { return }
            do {
                _ = try await LiquidEsplora.requestFaucet(address: address)
                // Poll Esplora up to ~20s for the faucet transaction to propagate.
                for _ in 0..<8 {
                    try? await Task.sleep(for: .seconds(2.5))
                    guard !Task.isCancelled else { return }
                    let utxos = (try? await LiquidEsplora.utxos(for: address)) ?? []
                    if let spendable = utxos.first(where: { $0.value > self.state.feeSats }) {
                        self.state.utxo = ShrincsVaultState.FundingUTXO(
                            txid: spendable.txid,
                            vout: spendable.vout,
                            value: spendable.value
                        )
                        self.state.amountSats = spendable.value
                        self.state.stage = .protected
                        HapticFeedback.notification(.success)
                        return
                    }
                }
                self.errorMessage = "Faucet sent coins, still waiting for Liquid Testnet Esplora. Pull to refresh in a moment."
                self.state.stage = .empty
            } catch {
                self.errorMessage = error.localizedDescription
                self.state.stage = .empty
            }
        }
    }

    func toggleSeedRestore() {
        guard case .protected = state.stage else { return }
        state.stateLost.toggle()
        HapticFeedback.selection()
    }

    /// Sign on-device with `ShrincsKit` (BitMachine-verified) and broadcast live to Liquid Testnet.
    func signAndMoveBack(reduceMotion: Bool) {
        guard case .protected = state.stage else { return }
        let path = state.activePath
        errorMessage = nil
        task?.cancel()
        assemblyProgress = reduceMotion ? 1 : 0
        assemblyDone = reduceMotion
        chainSteps = nil
        state.stage = .signing(path: path)
        showsSigning = true

        // Live stateful spend on Liquid Testnet when we have a real seed and UTXO.
        if isLive, !path.isStateless, let seed, let utxo = state.utxo {
            let leaf = UInt32(state.nextLeaf)
            let fee = state.feeSats
            let cmr = state.cmr
            task = Task { [weak self] in
                guard let self else { return }
                do {
                    if !reduceMotion { self.assemblyProgress = 0.2 }
                    let fundingHex = try await LiquidEsplora.transactionHex(txid: utxo.txid)
                    if !reduceMotion { self.assemblyProgress = 0.45 }

                    let result = try await Task.detached(priority: .userInitiated) {
                        try ShrincsEngine.spend(
                            seed: seed,
                            leafIndex: leaf,
                            fundingTxHex: fundingHex,
                            vout: utxo.vout,
                            destinationAddress: Self.faucetReturnAddress,
                            feeSats: fee,
                            network: .testnet
                        )
                    }.value
                    guard !Task.isCancelled else { return }

                    self.chainSteps = result.chainSteps.map { Int($0) }
                    self.state.lastPrunedProgramBytes = result.prunedProgramBytes
                    self.state.lastWitnessBytes = result.witnessBytes
                    self.state.lastCostMWU = result.costMwu
                    self.state.lastSigningMs = result.signingMs
                    self.state.lastVsize = result.vsize

                    if !reduceMotion {
                        for step in 5...10 {
                            self.assemblyProgress = Double(step) / 10.0
                            try? await Task.sleep(for: .milliseconds(70))
                            guard !Task.isCancelled else { return }
                        }
                    }

                    // Broadcast real signed Elements transaction to Liquid Testnet!
                    let broadcastTxid = try await LiquidEsplora.broadcast(rawHex: result.rawHex)
                    guard !Task.isCancelled else { return }

                    let next = min(Int(leaf) + 1, ShrincsVaultState.maxStatefulLeaves + 1)
                    Self.saveNextLeaf(next, forCMR: cmr)
                    self.state.nextLeaf = next
                    self.state.spendTxid = broadcastTxid
                    self.state.confirmedHeight = nil
                    self.assemblyDone = true
                    HapticFeedback.notification(.success)

                    try? await Task.sleep(for: .milliseconds(reduceMotion ? 500 : 1_100))
                    guard !Task.isCancelled else { return }
                    self.showsSigning = false
                    self.state.stage = .confirming(path: path)
                    await self.refreshBlockstreamCheck()

                    // Poll Liquid Testnet Esplora until the 1-minute block confirms it.
                    for _ in 0..<24 {
                        try? await Task.sleep(for: .seconds(5))
                        guard !Task.isCancelled else { return }
                        if let height = try? await LiquidEsplora.confirmedHeight(txid: broadcastTxid) {
                            self.state.confirmedHeight = height
                            self.state.utxo = nil
                            self.state.stage = .confirmed(path: path)
                            await self.refreshBlockstreamCheck()
                            HapticFeedback.notification(.success)
                            return
                        }
                    }
                } catch {
                    self.showsSigning = false
                    self.state.stage = .protected
                    self.errorMessage = error.localizedDescription
                }
            }
            return
        }

        // Offline catalog preview or stateless fallback UI demonstration.
        task = Task { [weak self] in
            guard let self else { return }
            if !reduceMotion {
                let totalMs = path.isStateless ? 1_350 : 950
                let steps = 24
                let stepMs = totalMs / steps
                for step in 1...steps {
                    try? await Task.sleep(for: .milliseconds(stepMs))
                    guard !Task.isCancelled else { return }
                    assemblyProgress = Double(step) / Double(steps)
                }
            }
            guard !Task.isCancelled else { return }
            assemblyDone = true
            HapticFeedback.notification(.success)

            try? await Task.sleep(for: .milliseconds(reduceMotion ? 500 : 1_100))
            guard !Task.isCancelled else { return }
            showsSigning = false
            state.stage = .confirming(path: path)
            state.spendTxid = ShrincsVaultState.testnetSample.spendTxid

            try? await Task.sleep(for: .seconds(2.2))
            guard !Task.isCancelled else { return }
            state.stage = .confirmed(path: path)
            state.confirmedHeight = (state.confirmedHeight ?? 2_738_388) + 1
            if case .stateful(let leaf) = path {
                state.nextLeaf = min(leaf + 1, ShrincsVaultState.maxStatefulLeaves + 1)
            }
            HapticFeedback.notification(.success)
        }
    }

    func cancelSigning() {
        task?.cancel()
        showsSigning = false
        assemblyProgress = 0
        assemblyDone = false
        state.stage = .protected
    }

    func resetAfterConfirm() {
        task?.cancel()
        showsSigning = false
        assemblyProgress = 0
        assemblyDone = false
        if isLive {
            state.stage = .empty
            Task { await refresh() }
        } else {
            state.stage = .protected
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
        guard isLive else {
            blockstreamCheck = .checked(.liveTestnetSample)
            return
        }
        isLookingUpBlockstream = true
        if case .waitingForSpend = blockstreamCheck { blockstreamCheck = .looking }
        defer { isLookingUpBlockstream = false }
        do {
            let data = try await LiquidEsplora.transactionJSON(txid: txid)
            let leaf: Int? = {
                switch state.stage {
                case .confirming(.stateful(let q)), .confirmed(.stateful(let q)): return q
                default: return max(1, state.nextLeaf - 1)
                }
            }()
            let parsed = try BlockstreamEsploraCheck.decode(
                data: data,
                expectedCMR: state.cmr,
                costMWU: state.lastCostMWU,
                signingMs: state.lastSigningMs,
                leafIndex: leaf
            )
            blockstreamCheck = .checked(parsed)
        } catch {
            blockstreamCheck = .unreachable(error.localizedDescription)
        }
    }

    private static func loadNextLeaf(forCMR cmr: String) -> Int {
        max(1, UserDefaults.standard.integer(forKey: "shrincs.nextLeaf.\(cmr)"))
    }

    private static func saveNextLeaf(_ leaf: Int, forCMR cmr: String) {
        UserDefaults.standard.set(leaf, forKey: "shrincs.nextLeaf.\(cmr)")
    }
}

/// Minimal Liquid Testnet Esplora + faucet client for the experimental SHRINCS vault.
private enum LiquidEsplora {
    struct UTXO: Decodable {
        let txid: String
        let vout: UInt32
        let value: UInt64
    }

    struct TxStatus: Decodable {
        let confirmed: Bool
        let block_height: UInt32?
    }

    enum ClientError: LocalizedError {
        case badResponse(String)

        var errorDescription: String? {
            switch self {
            case .badResponse(let detail): detail
            }
        }
    }

    private static let base = LiquidNetwork.testnet.esploraBaseURL

    static func utxos(for address: String) async throws -> [UTXO] {
        let url = base.appendingPathComponent("address/\(address)/utxo")
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ClientError.badResponse("Esplora UTXO lookup failed.")
        }
        return try JSONDecoder().decode([UTXO].self, from: data)
    }

    static func transactionHex(txid: String) async throws -> String {
        let url = base.appendingPathComponent("tx/\(txid)/hex")
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let hex = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !hex.isEmpty else {
            throw ClientError.badResponse("Couldn't fetch funding transaction hex.")
        }
        return hex
    }

    static func transactionJSON(txid: String) async throws -> Data {
        let url = base.appendingPathComponent("tx/\(txid)")
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ClientError.badResponse("Esplora returned HTTP \((resp as? HTTPURLResponse)?.statusCode ?? 0).")
        }
        return data
    }

    static func broadcast(rawHex: String) async throws -> String {
        let url = base.appendingPathComponent("tx")
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.httpBody = Data(rawHex.utf8)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let body = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            let trimmed = body.prefix(140).replacingOccurrences(of: "\n", with: " ")
            throw ClientError.badResponse(trimmed.isEmpty ? "The Liquid Testnet node refused this transaction." : "Broadcast refused: \(trimmed)")
        }
        return body
    }

    static func confirmedHeight(txid: String) async throws -> UInt32? {
        let url = base.appendingPathComponent("tx/\(txid)/status")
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
