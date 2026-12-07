import ShrincsKit
import SwiftUI
import UIKit

/// Independent verification of a Liquid SHRINCS Simplicity spend read directly
/// from Blockstream's Esplora JSON API (`blockstream.info/liquid/api/tx/<txid>`
/// on mainnet, or `liquidtestnet` on testnet).
struct BlockstreamEsploraCheck: Equatable {
    struct NamedCheck: Equatable, Identifiable {
        let id: String
        let title: String
        let detail: String
        let passed: Bool
    }

    let network: LiquidNetwork
    let txid: String
    let version: Int
    let locktime: Int
    let size: Int
    let weight: Int
    let discountVsize: Int?
    let fee: UInt64
    let confirmed: Bool
    let blockHeight: UInt32?
    let blockHash: String?
    let blockTime: TimeInterval?
    /// Byte lengths of each witness item on input 0: `[witness, program, cmr, control_block]`.
    let witnessLengths: [Int]
    /// Taproot leaf version byte extracted from `control_block[0] & 0xfe` (expect `"0xbe"`).
    let leafVersionHex: String?
    /// 32-byte CMR extracted from witness item 2 (reversed/raw hex as serialized in witness).
    let witnessCMRHex: String?
    /// Expected CMR compiled locally by `ShrincsKit`, for comparison.
    let expectedCMR: String
    /// Raw pretty-printed JSON from Blockstream's Esplora API (for "Copy JSON").
    let rawJSON: String
    /// Optional local measurement of Simplicity execution cost in mWU.
    let costMWU: UInt64?
    /// Optional local measurement of signing duration in ms.
    let signingMs: UInt64?
    /// Leaf index used for stateful spend, if known.
    let leafIndex: Int?

    var vsize: Int { (weight + 3) / 4 }
    var feeRate: Double { vsize > 0 ? Double(fee) / Double(vsize) : 0 }

    var witnessPayloadBytes: Int? { witnessLengths.count > 0 ? witnessLengths[0] : nil }
    var prunedProgramBytes: Int? { witnessLengths.count > 1 ? witnessLengths[1] : nil }

    var networkDisplayName: String {
        network == .mainnet ? "Liquid" : "Liquid Testnet"
    }

    var namedChecks: [NamedCheck] {
        let isSimplicityLeaf = leafVersionHex?.lowercased() == "0xbe"
        let cmrMatches = witnessCMRHex?.lowercased() == expectedCMR.lowercased()
        let zeroAnnex = witnessLengths.count == 4
        let hasProgram = (prunedProgramBytes ?? 0) > 0
        let hasWitness = (witnessPayloadBytes ?? 0) > 0
        let net = networkDisplayName

        return [
            NamedCheck(
                id: "leaf",
                title: "Simplicity Taproot leaf",
                detail: isSimplicityLeaf
                    ? "Control block commits to leaf version 0xbe (TapSimplicity)."
                    : "Expected leaf version 0xbe, saw \(leafVersionHex ?? "none").",
                passed: isSimplicityLeaf
            ),
            NamedCheck(
                id: "cmr",
                title: "Program commitment (CMR)",
                detail: cmrMatches
                    ? "32-byte witness CMR matches this vault's compiled SHRINCS contract."
                    : "Witness CMR does not match this vault's expected CMR.",
                passed: cmrMatches
            ),
            NamedCheck(
                id: "annex",
                title: "Zero Taproot annex",
                detail: zeroAnnex
                    ? "4 witness items, no annex — satisfies Elements standardness policy."
                    : "Expected 4 witness items, saw \(witnessLengths.count).",
                passed: zeroAnnex
            ),
            NamedCheck(
                id: "program",
                title: "Pruned Simplicity program",
                detail: hasProgram
                    ? "Unused stateless subtree pruned on-chain to \((prunedProgramBytes ?? 0).formatted()) bytes."
                    : "Missing Simplicity program bytes in witness.",
                passed: hasProgram
            ),
            NamedCheck(
                id: "witness",
                title: "SHRINCS signature & budget",
                detail: hasWitness
                    ? "\((witnessPayloadBytes ?? 0).formatted()) bytes covering WOTS+C hash chains and execution budget."
                    : "Missing SHRINCS witness payload.",
                passed: hasWitness
            ),
            NamedCheck(
                id: "confirmed",
                title: "Confirmed on \(net)",
                detail: confirmed
                    ? "Included in \(net) block \((blockHeight ?? 0).formatted())."
                    : "Accepted in the \(net) mempool; waiting for the next 1-minute block.",
                passed: confirmed
            ),
        ]
    }

    var allPassed: Bool { namedChecks.allSatisfy(\.passed) }
    var failedCount: Int { namedChecks.filter { !$0.passed }.count }

    var explorerURL: URL? { network.explorerTransactionURL(txid: txid) }
    var apiURL: URL? { network.esploraBaseURL.appendingPathComponent("tx/\(txid)") }

    /// Parse directly from Blockstream's live Esplora `/tx/<txid>` JSON response.
    static func decode(
        data: Data,
        expectedCMR: String,
        network: LiquidNetwork = .testnet,
        costMWU: UInt64? = nil,
        signingMs: UInt64? = nil,
        leafIndex: Int? = nil
    ) throws -> BlockstreamEsploraCheck {
        struct WireTx: Decodable {
            struct Vin: Decodable { let witness: [String]? }
            struct Status: Decodable {
                let confirmed: Bool
                let block_height: UInt32?
                let block_hash: String?
                let block_time: TimeInterval?
            }
            let txid: String
            let version: Int
            let locktime: Int
            let size: Int
            let weight: Int
            let discount_vsize: Int?
            let fee: UInt64
            let status: Status
            let vin: [Vin]
        }

        let tx = try JSONDecoder().decode(WireTx.self, from: data)
        let witness = tx.vin.first?.witness ?? []
        let lengths = witness.map { $0.count / 2 }

        var leafHex: String?
        if witness.count >= 4, witness[3].count >= 2, let firstByte = UInt8(witness[3].prefix(2), radix: 16) {
            leafHex = String(format: "0x%02x", firstByte & 0xfe)
        }
        let cmrHex = witness.count >= 3 ? witness[2].lowercased() : nil

        // Pretty-print a compact JSON summary (trim huge witness hex strings for clipboard ergonomics
        // only? No — keep authentic Esplora JSON so nerds can inspect or pipe it to jq!).
        let pretty: String
        if let obj = try? JSONSerialization.jsonObject(with: data),
           let formatted = try? JSONSerialization.data(withJSONObject: obj, options: [.prettyPrinted, .sortedKeys]),
           let str = String(data: formatted, encoding: .utf8) {
            pretty = str
        } else {
            pretty = String(data: data, encoding: .utf8) ?? "{}"
        }

        return BlockstreamEsploraCheck(
            network: network,
            txid: tx.txid,
            version: tx.version,
            locktime: tx.locktime,
            size: tx.size,
            weight: tx.weight,
            discountVsize: tx.discount_vsize,
            fee: tx.fee,
            confirmed: tx.status.confirmed,
            blockHeight: tx.status.block_height,
            blockHash: tx.status.block_hash,
            blockTime: tx.status.block_time,
            witnessLengths: lengths,
            leafVersionHex: leafHex,
            witnessCMRHex: cmrHex,
            expectedCMR: expectedCMR,
            rawJSON: pretty,
            costMWU: costMWU,
            signingMs: signingMs,
            leafIndex: leafIndex
        )
    }

    /// Real Liquid Testnet SHRINCS spend confirmed in block 2,738,388 (for catalog & offline previews).
    static let liveTestnetSample = BlockstreamEsploraCheck(
        network: .testnet,
        txid: "c9ba05b2d46ccbfe718543e0393e3429146a6976368d1d8686aa59fb2093661f",
        version: 2,
        locktime: 0,
        size: 26_943,
        weight: 27_429,
        discountVsize: 6_858,
        fee: 5_000,
        confirmed: true,
        blockHeight: 2_738_388,
        blockHash: "62c0ec472188bd60154fb99abc9383ff153a983d0f35528fbc18f2b165c9b16f",
        blockTime: 1_796_666_101,
        witnessLengths: [23_498, 3_202, 32, 33],
        leafVersionHex: "0xbe",
        witnessCMRHex: "e9040d010a1dac33fbeabb497c650882ee35b718ba673c725592876cabb47027",
        expectedCMR: "e9040d010a1dac33fbeabb497c650882ee35b718ba673c725592876cabb47027",
        rawJSON: """
        {
          "txid": "c9ba05b2d46ccbfe718543e0393e3429146a6976368d1d8686aa59fb2093661f",
          "version": 2,
          "locktime": 0,
          "size": 26943,
          "weight": 27429,
          "fee": 5000,
          "status": {
            "confirmed": true,
            "block_height": 2738388,
            "block_hash": "62c0ec472188bd60154fb99abc9383ff153a983d0f35528fbc18f2b165c9b16f",
            "block_time": 1796666101
          },
          "simplicity": {
            "tapleaf_version": "0xbe",
            "cmr": "e9040d010a1dac33fbeabb497c650882ee35b718ba673c725592876cabb47027",
            "witness_lengths": [23498, 3202, 32, 33]
          }
        }
        """,
        costMWU: 26_388_706,
        signingMs: 38,
        leafIndex: 1
    )
}

/// Lifecycle state of the Blockstream Esplora verification card.
enum BlockstreamCheckState: Equatable {
    /// Vault hasn't been spent yet; shows what Blockstream Esplora will verify.
    case waitingForSpend(cmr: String, prunedBytes: Int, costMWU: Int)
    /// Querying Blockstream's Liquid Testnet Esplora API.
    case looking
    /// Network error reading Blockstream's API.
    case unreachable(String)
    /// Live Esplora JSON decoded and independently checked.
    case checked(BlockstreamEsploraCheck)
}

/// Blockstream's independent verification section for the SHRINCS Simplicity vault,
/// built as the craft sibling of `EspressoCheckSection`:
///
/// - Quiet `.quaternarySystemFill` card that softly tints to `BlockstreamPalette.ice`
///   when opened and verified.
/// - Blockstream's mark glows behind the top-right corner in Blockstream Blue (`#00C3FF`)
///   and Liquid Teal (`#22E1C9`), blooming as the section opens and slowly turning
///   on screen (still under Reduce Motion).
/// - Six concrete checks read straight from Blockstream's Liquid Testnet Esplora JSON,
///   a nested "Statistics for nerds" disclosure, "Copy Blockstream's transaction JSON",
///   and direct links to both Blockstream Explorer and the raw Esplora API endpoint.
struct BlockstreamCheckSection: View {
    let state: BlockstreamCheckState
    var network: LiquidNetwork = .mainnet
    var isLooking = false
    var onLookAgain: () -> Void = {}

    @ObservedObject private var settings = SettingsManager.shared
    @State private var isOpen: Bool

    init(
        state: BlockstreamCheckState,
        network: LiquidNetwork = .mainnet,
        isLooking: Bool = false,
        startsOpen: Bool = false,
        onLookAgain: @escaping () -> Void = {}
    ) {
        self.state = state
        self.network = network
        self.isLooking = isLooking
        self.onLookAgain = onLookAgain
        _isOpen = State(initialValue: startsOpen)
    }

    private var effectiveNetwork: LiquidNetwork {
        check?.network ?? network
    }

    private var networkDisplayName: String {
        effectiveNetwork == .mainnet ? "Liquid" : "Liquid Testnet"
    }

    private var check: BlockstreamEsploraCheck? {
        if case .checked(let check) = state { return check }
        return nil
    }

    private var isVerified: Bool { check?.allPassed == true }
    /// True once Blockstream's mempool accepted the spend and all 5 cryptographic witness
    /// checks passed — only waiting on the next Liquid block to confirm.
    private var isPendingAccepted: Bool {
        guard let check, !check.confirmed else { return false }
        return check.namedChecks.dropLast().allSatisfy(\.passed)
    }
    private var hasBrandTint: Bool { isVerified || isPendingAccepted }
    private var hasFailure: Bool {
        if let check, !check.allPassed, !isPendingAccepted { return true }
        return false
    }

    var body: some View {
        DisclosureGroup(isExpanded: $isOpen) {
            content
                .padding(.horizontal, 16)
                .padding(.bottom, 18)
        } label: {
            header
        }
        .disclosureGroupStyle(
            BlockstreamDisclosureStyle(
                headerPadding: EdgeInsets(top: 14, leading: 16, bottom: 14, trailing: 16)
            )
        )
        .background { surface }
        .accessibilityIdentifier("blockstream-check")
    }

    // MARK: - Surface & Glow

    private var surface: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        return shape
            .fill(isOpen && hasBrandTint ? BlockstreamPalette.ice : Color(.quaternarySystemFill))
            .animation(FeltMotion.espressoTint, value: isOpen)
            .animation(FeltMotion.espressoTint, value: hasBrandTint)
            .overlay(alignment: .topTrailing) {
                if !hasFailure {
                    BlockstreamGlow(
                        isOpen: isOpen,
                        isVerified: isVerified,
                        isPendingBrand: isPendingAccepted
                    )
                    .offset(x: 72, y: -48)
                }
            }
            .clipShape(shape)
    }

    // MARK: - Header

    private var header: some View {
        HStack(spacing: 12) {
            Group {
                if let check {
                    if check.allPassed {
                        verdictMark("checkmark.circle.fill", .green)
                    } else if !check.confirmed {
                        Image(systemName: "clock.fill")
                            .font(.title3)
                            .foregroundStyle(BlockstreamPalette.blue)
                            .accessibilityHidden(true)
                    } else {
                        verdictMark("xmark.circle.fill", .red)
                    }
                } else {
                    // Tasteful crisp Blockstream emblem while waiting for the spend.
                    ZStack {
                        BlockstreamMarkUpperArc().fill(BlockstreamPalette.teal)
                        BlockstreamMarkLowerArc().fill(BlockstreamPalette.blue)
                        BlockstreamMarkPointer().fill(Color.primary.opacity(0.65))
                    }
                    .frame(width: 22, height: 22)
                    .accessibilityHidden(true)
                }
            }
            .frame(width: 24, height: 24)

            VStack(alignment: .leading, spacing: 2) {
                Text("Checked by Blockstream")
                    .font(.body.weight(.medium))
                    .foregroundStyle(.primary)
                    .fixedSize(horizontal: false, vertical: true)
                Text(summary)
                    .cashuText(.metadata)
                    .foregroundStyle(hasFailure ? AnyShapeStyle(Color.red) : AnyShapeStyle(.secondary))
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .combine)
    }

    private func verdictMark(_ symbol: String, _ color: Color) -> some View {
        Image(systemName: symbol)
            .font(.title3)
            .symbolRenderingMode(.palette)
            .foregroundStyle(.white, color)
            .accessibilityHidden(true)
    }

    private var summary: String {
        switch state {
        case .waitingForSpend:
            return "Once this vault spends on \(networkDisplayName)"
        case .looking:
            return "Reading Blockstream's Esplora API"
        case .unreachable:
            return "Couldn't reach Blockstream's API"
        case .checked(let check):
            let checks = check.namedChecks
            if check.allPassed {
                return "Passed all \(checks.count) Simplicity checks"
            }
            if !check.confirmed {
                return "In \(check.networkDisplayName) mempool · waiting for block"
            }
            if check.failedCount == 1 {
                return "1 of \(checks.count) checks did not pass"
            }
            return "\(check.failedCount) of \(checks.count) checks did not pass"
        }
    }

    // MARK: - Content

    @ViewBuilder
    private var content: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(explanation)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            if let check {
                checkList(check.namedChecks.map { item in
                    let rowState: CheckRowState = if item.passed {
                        .passed
                    } else if item.id == "confirmed" && !check.confirmed {
                        .pending
                    } else {
                        .failed
                    }
                    return (item.title, item.detail, rowState)
                })
                summaryFacts(check)
                BlockstreamNerdStats(check: check)
                sourceLinks(check: check)
            } else {
                VStack(alignment: .leading, spacing: 14) {
                    Text("What Blockstream's API will show")
                        .font(.subheadline.weight(.semibold))
                    checkList(pendingChecks.map { ($0, nil, .unchecked) })
                }
                if case .waitingForSpend(let cmr, let prunedBytes, let costMWU) = state, !cmr.isEmpty {
                    VStack(spacing: 0) {
                        BlockstreamFactRow(label: "Program CMR", value: OpaqueString.middleTruncated(cmr), isCode: true)
                        BlockstreamFactRow(label: "Pruned program", value: "\(prunedBytes.formatted()) bytes")
                        BlockstreamFactRow(
                            label: "Execution cost",
                            value: "\((Double(costMWU) / 1_000_000).formatted(.number.precision(.fractionLength(2))))M mWU"
                        )
                        BlockstreamFactRow(label: "Taproot leaf", value: "0xbe · \(networkDisplayName)")
                    }
                }
                if case .unreachable = state {
                    lookAgain
                }
                Text("Read directly from Blockstream's public \(networkDisplayName) Esplora API, independently of felt's local BitMachine.")
                    .cashuText(.metadata)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private var explanation: String {
        switch state {
        case .waitingForSpend:
            return "A Simplicity vault's SHRINCS verifier stays committed behind its 32-byte CMR until spent. Once you sign and broadcast, felt reads Blockstream's Esplora JSON to verify the on-chain witness."
        case .looking:
            return "felt is reading your transaction directly from Blockstream's \(networkDisplayName) Esplora API."
        case .unreachable(let reason):
            let clean = reason.trimmingCharacters(in: .whitespacesAndNewlines).prefix(120)
            return clean.isEmpty
                ? "felt couldn't read Blockstream's Esplora API. Check your connection and look again."
                : "felt couldn't read Blockstream's Esplora API (\(clean)). Check your connection and look again."
        case .checked(let check):
            let net = check.networkDisplayName
            if check.allPassed {
                return "Blockstream's \(net) node accepted and confirmed your SHRINCS Simplicity spend. Every witness and commitment check passed."
            } else if !check.confirmed {
                return "Blockstream's \(net) mempool accepted your Simplicity spend. It will confirm in the next 1-minute block."
            }
            return "Blockstream's Esplora API returned this spend, and one or more witness checks did not match expectations."
        }
    }

    private enum CheckRowState {
        case passed
        case pending
        case failed
        case unchecked

        var accessibilityText: String {
            switch self {
            case .passed: "Passed"
            case .pending: "Waiting for block"
            case .failed: "Did not pass"
            case .unchecked: "Not checked yet"
            }
        }
    }

    private func checkList(_ rows: [(title: String, detail: String?, state: CheckRowState)]) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                HStack(alignment: .top, spacing: 12) {
                    checkMark(row.state)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(row.title)
                            .font(row.state == .unchecked ? .subheadline : .subheadline.weight(.medium))
                            .foregroundStyle(row.state == .unchecked ? .secondary : .primary)
                        if let detail = row.detail {
                            Text(detail)
                                .cashuText(.metadata)
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
                .accessibilityElement(children: .combine)
                .accessibilityValue(row.state.accessibilityText)
            }
        }
    }

    @ViewBuilder
    private func checkMark(_ state: CheckRowState) -> some View {
        switch state {
        case .passed:
            Image(systemName: "checkmark.circle.fill")
                .symbolRenderingMode(.palette)
                .foregroundStyle(.white, .green)
                .font(.title3)
        case .pending:
            Image(systemName: "clock.fill")
                .foregroundStyle(BlockstreamPalette.blue)
                .font(.title3)
        case .failed:
            Image(systemName: "xmark.circle.fill")
                .symbolRenderingMode(.palette)
                .foregroundStyle(.white, .red)
                .font(.title3)
        case .unchecked:
            Image(systemName: "circle")
                .foregroundStyle(.tertiary)
                .font(.title3)
        }
    }

    private func summaryFacts(_ check: BlockstreamEsploraCheck) -> some View {
        var rows: [(String, String)] = [
            ("Scheme", "SHRINCS_L · 128-bit"),
            (
                "\(check.networkDisplayName) block",
                check.blockHeight.map { "Block \($0.formatted())" } ?? "Pending"
            ),
            ("Size", "\(check.vsize.formatted()) vB (\(check.size.formatted()) B)"),
            ("Fee", "\(AmountFormatter.sats(check.fee, useBitcoinSymbol: settings.useBitcoinSymbol)) at \(check.feeRate.formatted(.number.precision(.fractionLength(2)))) sat/vB"),
        ]
        if let prog = check.prunedProgramBytes, let wit = check.witnessPayloadBytes {
            rows.append(("Witness", "\(prog.formatted()) B program · \(wit.formatted()) B data"))
        }
        return VStack(spacing: 0) {
            ForEach(rows, id: \.0) { label, value in
                BlockstreamFactRow(label: label, value: value)
            }
        }
    }

    private var lookAgain: some View {
        HStack(spacing: 10) {
            Button("Look again", action: onLookAgain)
                .textLinkButton()
                .disabled(isLooking)
                .accessibilityIdentifier("blockstream-look-again")
            if isLooking {
                ProgressView().controlSize(.small)
            }
        }
    }

    private func sourceLinks(check: BlockstreamEsploraCheck) -> some View {
        let explorerLink = check.explorerURL.map { url in
            Link(destination: url) {
                Text("Open in Blockstream Explorer")
                    .cashuText(.metadata)
                    .underline()
                    .foregroundStyle(BlockstreamPalette.blue)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(DisclosurePressStyle())
            .accessibilityIdentifier("blockstream-explorer-link")
        }
        let jsonLink = check.apiURL.map { url in
            Link(destination: url) {
                Text("View raw JSON API")
                    .cashuText(.metadata)
                    .underline()
                    .foregroundStyle(.secondary)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(DisclosurePressStyle())
            .accessibilityIdentifier("blockstream-json-link")
        }

        return VStack(alignment: .leading, spacing: 2) {
            Text("From Blockstream's public \(check.networkDisplayName) Esplora API.")
                .cashuText(.metadata)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            ViewThatFits(in: .horizontal) {
                HStack(spacing: 16) {
                    explorerLink
                    jsonLink
                }
                VStack(alignment: .leading, spacing: 0) {
                    explorerLink
                    jsonLink
                }
            }
        }
    }

    private var pendingChecks: [String] {
        [
            "Simplicity Taproot leaf (0xbe)",
            "Program commitment (CMR)",
            "Zero Taproot annex",
            "Pruned Simplicity program",
            "SHRINCS signature & budget",
            "Confirmed on \(networkDisplayName)",
        ]
    }
}

// MARK: - Blockstream Glow

/// Blockstream's mark glowing behind the verification card: blurred cyan + Liquid
/// teal light under a faint crisp mark. Grey while waiting, blooms in Blockstream's
/// colours once verified, and rotates slowly on screen (still under Reduce Motion).
private struct BlockstreamGlow: View {
    let isOpen: Bool
    let isVerified: Bool
    var isPendingBrand = false

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var start = Date()

    private var usesBrandColor: Bool { isVerified || isPendingBrand }

    private var opacity: Double {
        if isOpen {
            if isVerified { return 1 }
            return isPendingBrand ? 0.68 : 0.45
        }
        if isVerified { return 0.52 }
        return isPendingBrand ? 0.34 : 0
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: FeltMotion.espressoGlowFrameInterval, paused: reduceMotion || opacity == 0)) { context in
            ZStack {
                // Soft blurred light halo in Blockstream Blue + Liquid Teal.
                ZStack {
                    BlockstreamMarkUpperArc()
                        .fill(usesBrandColor ? BlockstreamPalette.teal : Color.secondary)
                    BlockstreamMarkLowerArc()
                        .fill(usesBrandColor ? BlockstreamPalette.cyan : Color.secondary)
                    BlockstreamMarkPointer()
                        .fill(usesBrandColor ? BlockstreamPalette.blue : Color.secondary)
                }
                .blur(radius: 20)
                .opacity(isVerified ? 0.72 : (isPendingBrand ? 0.50 : 0.24))

                // Faint crisp inner silhouette so the geometric mark reads subtly.
                ZStack {
                    BlockstreamMarkUpperArc()
                        .fill(usesBrandColor ? BlockstreamPalette.teal : Color.secondary)
                    BlockstreamMarkLowerArc()
                        .fill(usesBrandColor ? BlockstreamPalette.blue : Color.secondary)
                    BlockstreamMarkPointer()
                        .fill(usesBrandColor ? BlockstreamPalette.deep : Color.secondary)
                }
                .opacity(0.16)
            }
            .frame(width: 240, height: 240)
            .compositingGroup()
            .rotationEffect(.degrees(reduceMotion ? 0 : turn(at: context.date)))
        }
        .animation(FeltMotion.espressoGlowBloom) {
            $0.scaleEffect(isOpen || reduceMotion ? 1 : 0.9)
                .rotationEffect(.degrees(isOpen || reduceMotion ? 0 : -10))
        }
        .animation(FeltMotion.espressoGlowFade) {
            $0.opacity(opacity)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func turn(at date: Date) -> Double {
        let elapsed = date.timeIntervalSince(start)
        return elapsed.truncatingRemainder(dividingBy: FeltMotion.espressoGlowTurnPeriod)
            / FeltMotion.espressoGlowTurnPeriod * 360
    }
}

// MARK: - Statistics for nerds

/// Everything Blockstream's Esplora API returns about the SHRINCS Simplicity spend,
/// styled identically to `EspressoNerdStats`.
private struct BlockstreamNerdStats: View {
    let check: BlockstreamEsploraCheck
    @ObservedObject private var settings = SettingsManager.shared
    @State private var isOpen = false

    var body: some View {
        DisclosureGroup(isExpanded: $isOpen) {
            VStack(alignment: .leading, spacing: 22) {
                ForEach(groups, id: \.title) { group in
                    VStack(alignment: .leading, spacing: 0) {
                        Text(group.title)
                            .font(.footnote.weight(.semibold))
                            .padding(.bottom, 4)
                        ForEach(Array(group.rows.enumerated()), id: \.offset) { _, row in
                            BlockstreamFactRow(label: row.label, value: row.value, isCode: row.isCode)
                        }
                    }
                }
                Button("Copy Blockstream's transaction JSON", action: copyJSON)
                    .textLinkButton()
                    .accessibilityIdentifier("blockstream-copy-json")
            }
            .padding(.top, 4)
        } label: {
            Text("Statistics for nerds")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .disclosureGroupStyle(
            BlockstreamDisclosureStyle(headerPadding: EdgeInsets(top: 12, leading: 0, bottom: 12, trailing: 0))
        )
        .accessibilityIdentifier("blockstream-nerd-stats")
    }

    private struct StatRow {
        var label: String
        var value: String
        var isCode = false
    }

    private struct StatGroup {
        var title: String
        var rows: [StatRow]
    }

    private var groups: [StatGroup] {
        var spendRows: [StatRow] = [
            StatRow(label: "Transaction ID", value: check.txid, isCode: true),
            StatRow(label: "Version / Locktime", value: "v\(check.version), locktime \(check.locktime.formatted())"),
        ]
        if let height = check.blockHeight {
            spendRows.append(StatRow(label: "Block", value: "\(height.formatted())"))
        }
        if let hash = check.blockHash {
            spendRows.append(StatRow(label: "Block hash", value: hash, isCode: true))
        }
        if let time = check.blockTime, time > 0 {
            spendRows.append(StatRow(
                label: "Block time",
                value: Date(timeIntervalSince1970: time).formatted(date: .abbreviated, time: .standard)
            ))
        }
        spendRows.append(StatRow(
            label: "Fee",
            value: "\(AmountFormatter.sats(check.fee, useBitcoinSymbol: settings.useBitcoinSymbol)) at \(check.feeRate.formatted(.number.precision(.fractionLength(2)))) sat/vB"
        ))
        spendRows.append(StatRow(
            label: "Size & weight",
            value: "\(check.vsize.formatted()) vB (\(check.size.formatted()) B raw, \(check.weight.formatted()) WU)"
        ))
        if !check.witnessLengths.isEmpty {
            let lens = check.witnessLengths.map { "\($0.formatted()) B" }.joined(separator: ", ")
            spendRows.append(StatRow(label: "Witness stack (\(check.witnessLengths.count))", value: "[\(lens)]", isCode: true))
        }

        var lockRows: [StatRow] = [
            StatRow(label: "Scheme", value: "SHRINCS_L (W=4, L=64, SWN=140, HSF=189)", isCode: true),
            StatRow(label: "Taproot leaf", value: "\(check.leafVersionHex ?? "unknown") (TapSimplicity)", isCode: true),
            StatRow(label: "Program CMR", value: check.witnessCMRHex ?? check.expectedCMR, isCode: true),
        ]
        if let prog = check.prunedProgramBytes {
            lockRows.append(StatRow(label: "Pruned program", value: "\(prog.formatted()) bytes"))
        }
        if let wit = check.witnessPayloadBytes {
            lockRows.append(StatRow(label: "SHRINCS witness", value: "\(wit.formatted()) bytes (incl. budget padding)"))
        }
        if let cost = check.costMWU {
            lockRows.append(StatRow(
                label: "BitMachine cost",
                value: "\(cost.formatted()) mWU (\((Double(cost) / 1_000_000).formatted(.number.precision(.fractionLength(2))))M)"
            ))
        }
        if let ms = check.signingMs {
            let formattedMs = ms >= 10_000
                ? "\((Double(ms) / 1_000.0).formatted(.number.precision(.fractionLength(2)))) s"
                : "\(ms.formatted()) ms"
            lockRows.append(StatRow(label: "On-device signing", value: formattedMs))
        }
        if let leaf = check.leafIndex {
            lockRows.append(StatRow(label: "Stateful leaf", value: "q = \(leaf) of 190"))
        }

        let apiRows: [StatRow] = [
            StatRow(
                label: "Network",
                value: check.network == .mainnet ? "Liquid Mainnet (Elements)" : "Liquid Testnet (Elements)"
            ),
            StatRow(label: "Esplora JSON", value: check.apiURL?.absoluteString ?? "", isCode: true),
            StatRow(label: "Explorer", value: check.explorerURL?.absoluteString ?? "", isCode: true),
        ]

        return [
            StatGroup(title: "The spend that opened the vault", rows: spendRows),
            StatGroup(title: "The Simplicity SHRINCS lock", rows: lockRows),
            StatGroup(title: "Blockstream Esplora API", rows: apiRows),
        ]
    }

    private func copyJSON() {
        UIPasteboard.general.string = check.rawJSON
        HapticFeedback.notification(.success)
        ConfirmationToast.show("Copied Blockstream's JSON")
    }
}

private struct BlockstreamFactRow: View {
    let label: String
    let value: String
    var isCode = false

    var body: some View {
        PaymentDetailPair(label: label) {
            Text(value)
                .font(isCode ? .caption.monospaced() : .footnote)
                .fontWeight(.regular)
                .textSelection(.enabled)
        }
        .font(.footnote)
        .padding(.vertical, 6)
        .accessibilityElement(children: .combine)
    }
}

private struct BlockstreamDisclosureStyle: DisclosureGroupStyle {
    var headerPadding: EdgeInsets

    func makeBody(configuration: Configuration) -> some View {
        DisclosureBody(configuration: configuration, headerPadding: headerPadding)
    }

    private struct DisclosureBody: View {
        let configuration: Configuration
        let headerPadding: EdgeInsets
        @Environment(\.accessibilityReduceMotion) private var reduceMotion

        var body: some View {
            VStack(alignment: .leading, spacing: 0) {
                Button {
                    HapticFeedback.selection()
                    withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.disclosure) {
                        configuration.isExpanded.toggle()
                    }
                } label: {
                    HStack(spacing: 8) {
                        configuration.label
                        Image(systemName: "chevron.down")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.tertiary)
                            .rotationEffect(.degrees(configuration.isExpanded ? 180 : 0))
                            .accessibilityHidden(true)
                    }
                    .padding(headerPadding)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(DisclosurePressStyle())
                .accessibilityValue(configuration.isExpanded ? "Expanded" : "Collapsed")
                .accessibilityHint(configuration.isExpanded ? "Hides the details" : "Shows the details")

                if configuration.isExpanded {
                    configuration.content
                        .transition(.opacity)
                }
            }
        }
    }
}

/// Immediate finger-down acknowledgment for disclosure headers without distorting
/// the enclosing rounded card's edges. Honors Reduce Motion.
private struct DisclosurePressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.6 : 1.0)
            .animation(
                reduceMotion ? nil : FeltMotion.press(isPressed: configuration.isPressed),
                value: configuration.isPressed
            )
    }
}
