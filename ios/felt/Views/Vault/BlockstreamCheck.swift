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
                    ? "Unused stateless branch pruned to \((prunedProgramBytes ?? 0).formatted()) bytes on-chain."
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

// MARK: - Blockstream Glow

/// Blockstream's mark glowing behind the top right of its check
/// (`ShrincsMoveTimelineCard`): blurred cyan and Liquid teal light under a
/// faint crisp mark. Grey until Blockstream has the spend, its colours after,
/// brightest open and verified, turning slowly on screen (still under Reduce
/// Motion).
struct BlockstreamGlow: View {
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
struct BlockstreamNerdStats: View {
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
