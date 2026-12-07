import CryptoKit
import CShrincsCore
import Foundation

public enum LiquidNetwork: UInt8, Sendable, Equatable {
    case testnet = 0
    case mainnet = 1

    public var esploraBaseURL: URL {
        switch self {
        case .testnet: URL(string: "https://blockstream.info/liquidtestnet/api")!
        case .mainnet: URL(string: "https://blockstream.info/liquid/api")!
        }
    }

    public func explorerTransactionURL(txid: String) -> URL? {
        switch self {
        case .testnet: URL(string: "https://blockstream.info/liquidtestnet/tx/\(txid)")
        case .mainnet: URL(string: "https://blockstream.info/liquid/tx/\(txid)")
        }
    }
}

public struct ShrincsVaultInfo: Sendable, Equatable {
    public let pkSeed: String
    public let pkRoot: String
    public let sfRoot: String
    public let slRoot: String
    public let cmr: String
    public let address: String
    /// Confidential P2WPKH staging address (`lq1qq...` / `tlq1qq...`) accepted by
    /// SideSwap, Aqua, and all standard Liquid wallets; automatically swept into `address`.
    public let stagingAddress: String
    /// Unconfidential form (`ex1q...` / `tex1q...`) sharing the same scriptPubKey for Esplora lookup.
    public let stagingUnconfidentialAddress: String
}

public struct ShrincsSweepResult: Sendable, Equatable {
    public let txid: String
    public let rawHex: String
    public let amountIn: UInt64
    public let amountOut: UInt64
    public let fee: UInt64
    public let vsize: Int
}

public struct ShrincsUnblindResult: Sendable, Equatable {
    public let value: UInt64
    public let isLBTC: Bool
    public let confidential: Bool
}

public struct ShrincsSpendResult: Sendable, Equatable {
    public let txid: String
    public let rawHex: String
    public let vsize: Int
    public let weight: Int
    public let prunedProgramBytes: Int
    public let witnessBytes: Int
    public let costMwu: UInt64
    public let signingMs: UInt64
    public let chainSteps: [UInt8]
}

public enum ShrincsError: LocalizedError, Equatable {
    case invalidSeedLength(Int)
    case coreError(String)
    case decodeFailed

    public var errorDescription: String? {
        switch self {
        case .invalidSeedLength(let n):
            "SHRINCS seed must be 48 bytes (got \(n))."
        case .coreError(let message):
            message
        case .decodeFailed:
            "Failed to decode response from ShrincsCore."
        }
    }
}

public enum ShrincsEngine {
    /// Deterministically derive a 48-byte SHRINCS seed (`sk_seed || sk_prf || pk_seed`)
    /// from any wallet entropy (such as a BIP39 mnemonic's UTF-8 bytes or seed).
    public static func deriveSeed(from input: Data, accountIndex: UInt32 = 0) -> Data {
        let salt = Data("felt ShrincsKit v1".utf8)
        var info = Data("shrincs-liquid-vault".utf8)
        var idx = accountIndex.bigEndian
        info.append(Data(bytes: &idx, count: 4))
        let key = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: input),
            salt: salt,
            info: info,
            outputByteCount: 48
        )
        return key.withUnsafeBytes { Data($0) }
    }

    /// Derive the SHRINCS public key, Simplicity CMR, and Liquid P2TR (`0xbe`) address.
    public static func vaultInfo(
        seed: Data,
        network: LiquidNetwork = .testnet
    ) throws -> ShrincsVaultInfo {
        guard seed.count == 48 else { throw ShrincsError.invalidSeedLength(seed.count) }
        let jsonString: String = seed.withUnsafeBytes { raw in
            let ptr = raw.bindMemory(to: UInt8.self).baseAddress!
            let cStr = shrincs_vault_info(ptr, network.rawValue)
            defer { shrincs_free_string(cStr) }
            return cStr.map { String(cString: $0) } ?? ""
        }
        guard let data = jsonString.data(using: .utf8),
              let wire = try? JSONDecoder().decode(WireInfo.self, from: data) else {
            throw ShrincsError.decodeFailed
        }
        guard wire.ok else {
            throw ShrincsError.coreError(wire.error ?? "Unknown ShrincsCore error")
        }
        return ShrincsVaultInfo(
            pkSeed: wire.pk_seed ?? "",
            pkRoot: wire.pk_root ?? "",
            sfRoot: wire.sf_root ?? "",
            slRoot: wire.sl_root ?? "",
            cmr: wire.cmr ?? "",
            address: wire.address ?? "",
            stagingAddress: wire.staging_address ?? "",
            stagingUnconfidentialAddress: wire.staging_unconfidential_address ?? ""
        )
    }

    /// Unblind (if confidential) and sweep an L-BTC UTXO from the vault's deterministic
    /// confidential staging address (`lq1qq...` / `tlq1qq...`) straight into the explicit
    /// SHRINCS Simplicity vault (`ex1p...` / `tex1p...`).
    public static func sweepStaging(
        seed: Data,
        fundingTxHex: String,
        vout: UInt32,
        feeSats: UInt64,
        network: LiquidNetwork = .testnet
    ) throws -> ShrincsSweepResult {
        guard seed.count == 48 else { throw ShrincsError.invalidSeedLength(seed.count) }
        let jsonString: String = seed.withUnsafeBytes { raw in
            let ptr = raw.bindMemory(to: UInt8.self).baseAddress!
            return fundingTxHex.withCString { fundingC in
                let cStr = shrincs_sweep_staging(
                    ptr,
                    fundingC,
                    vout,
                    feeSats,
                    network.rawValue
                )
                defer { shrincs_free_string(cStr) }
                return cStr.map { String(cString: $0) } ?? ""
            }
        }
        guard let data = jsonString.data(using: .utf8),
              let wire = try? JSONDecoder().decode(WireSweep.self, from: data) else {
            throw ShrincsError.decodeFailed
        }
        guard wire.ok else {
            throw ShrincsError.coreError(wire.error ?? "Unknown ShrincsCore sweep error")
        }
        return ShrincsSweepResult(
            txid: wire.txid ?? "",
            rawHex: wire.raw_hex ?? "",
            amountIn: wire.amount_in ?? 0,
            amountOut: wire.amount_out ?? 0,
            fee: wire.fee ?? 0,
            vsize: wire.vsize ?? 0
        )
    }

    /// Unblind (or read explicit value of) an output belonging to this vault's deterministic
    /// blinding key (either confidential staging `lq1qq...` or confidential `v1_p2tr` vault).
    public static func unblindOutput(
        seed: Data,
        txHex: String,
        vout: UInt32,
        network: LiquidNetwork = .testnet
    ) throws -> ShrincsUnblindResult {
        guard seed.count == 48 else { throw ShrincsError.invalidSeedLength(seed.count) }
        let jsonString: String = seed.withUnsafeBytes { raw in
            let ptr = raw.bindMemory(to: UInt8.self).baseAddress!
            return txHex.withCString { txC in
                let cStr = shrincs_unblind_output(ptr, txC, vout, network.rawValue)
                defer { shrincs_free_string(cStr) }
                return cStr.map { String(cString: $0) } ?? ""
            }
        }
        guard let data = jsonString.data(using: .utf8),
              let wire = try? JSONDecoder().decode(WireUnblind.self, from: data) else {
            throw ShrincsError.decodeFailed
        }
        guard wire.ok else {
            throw ShrincsError.coreError(wire.error ?? "Unknown ShrincsCore unblind error")
        }
        return ShrincsUnblindResult(
            value: wire.value ?? 0,
            isLBTC: wire.is_lbtc ?? false,
            confidential: wire.confidential ?? false
        )
    }

    /// Build, sign (stateful leaf `q` in `1...190`), prune, and locally BitMachine-verify
    /// a real Liquid Elements transaction spending `fundingTxHex:vout` to `destinationAddress`.
    public static func spend(
        seed: Data,
        leafIndex: UInt32,
        fundingTxHex: String,
        vout: UInt32,
        destinationAddress: String,
        feeSats: UInt64,
        network: LiquidNetwork = .testnet
    ) throws -> ShrincsSpendResult {
        guard seed.count == 48 else { throw ShrincsError.invalidSeedLength(seed.count) }
        let jsonString: String = seed.withUnsafeBytes { raw in
            let ptr = raw.bindMemory(to: UInt8.self).baseAddress!
            return fundingTxHex.withCString { fundingC in
                destinationAddress.withCString { destC in
                    let cStr = shrincs_vault_spend(
                        ptr,
                        leafIndex,
                        fundingC,
                        vout,
                        destC,
                        feeSats,
                        network.rawValue
                    )
                    defer { shrincs_free_string(cStr) }
                    return cStr.map { String(cString: $0) } ?? ""
                }
            }
        }
        guard let data = jsonString.data(using: .utf8),
              let wire = try? JSONDecoder().decode(WireSpend.self, from: data) else {
            throw ShrincsError.decodeFailed
        }
        guard wire.ok else {
            throw ShrincsError.coreError(wire.error ?? "Unknown ShrincsCore error")
        }
        return ShrincsSpendResult(
            txid: wire.txid ?? "",
            rawHex: wire.raw_hex ?? "",
            vsize: wire.vsize ?? 0,
            weight: wire.weight ?? 0,
            prunedProgramBytes: wire.pruned_program_bytes ?? 0,
            witnessBytes: wire.witness_bytes ?? 0,
            costMwu: wire.cost_mwu ?? 0,
            signingMs: wire.signing_ms ?? 0,
            chainSteps: wire.chain_steps ?? []
        )
    }

    private struct WireInfo: Decodable {
        let ok: Bool
        let error: String?
        let pk_seed: String?
        let pk_root: String?
        let sf_root: String?
        let sl_root: String?
        let cmr: String?
        let address: String?
        let staging_address: String?
        let staging_unconfidential_address: String?
    }

    private struct WireSweep: Decodable {
        let ok: Bool
        let error: String?
        let txid: String?
        let raw_hex: String?
        let amount_in: UInt64?
        let amount_out: UInt64?
        let fee: UInt64?
        let vsize: Int?
    }

    private struct WireUnblind: Decodable {
        let ok: Bool
        let error: String?
        let value: UInt64?
        let is_lbtc: Bool?
        let confidential: Bool?
    }

    private struct WireSpend: Decodable {
        let ok: Bool
        let error: String?
        let txid: String?
        let raw_hex: String?
        let vsize: Int?
        let weight: Int?
        let pruned_program_bytes: Int?
        let witness_bytes: Int?
        let cost_mwu: UInt64?
        let signing_ms: UInt64?
        let chain_steps: [UInt8]?
    }
}
