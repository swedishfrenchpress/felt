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
            address: wire.address ?? ""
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
