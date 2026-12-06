import Foundation

/// A quantum vault: a P2WSH output locked by 79 hash commitments, spent once
/// by opening nine of them.
///
/// The value holds the vault's secrets in memory. It never prints them:
/// `description` and `dump` show the address only. Keep the 32 bytes of
/// entropy somewhere safe (the Keychain) and make the vault again when needed;
/// the same entropy, level and network always give the same vault.
///
/// A vault is for one payment in and one spend out. Never fund it twice, and
/// never build a second, different spend: each spend shows nine openings, and
/// the security bound is for one.
public struct Vault: Sendable {
    public let level: VaultLevel
    public let network: VaultNetwork

    let layout: LockLayout
    /// The secret scalars in pool order: `scalars[k]` belongs to the entry at place k.
    let scalars: [U256]
    /// Each entry's opening: the signature (r, s) with SIGHASH_ALL, 60 bytes.
    let openings: [[UInt8]]
    /// Each entry's commitment: HASH160 of its opening.
    let commitments: [[UInt8]]
    let ordinarySecretKey: [UInt8]
    let ordinaryPublicKey: [UInt8]
    let script: [UInt8]

    /// Makes the vault of these 32 bytes of entropy.
    ///
    /// Use fresh entropy for every vault, straight from the system's random
    /// number generator. Two vaults must never share entropy.
    public init(entropy: Data, level: VaultLevel, network: VaultNetwork) throws {
        guard entropy.count == 32 else { throw VaultError.entropyMustBe32Bytes }
        let layout = level.layout
        let secrets = Derivation.derive(entropy: Array(entropy), layout: layout, level: level, network: network)
        try self.init(scalars: secrets.scalars, ordinaryKey: secrets.ordinaryKey, layout: layout, level: level, network: network)
    }

    /// From secrets made elsewhere: lock files, and tests that compare with Espresso's tool.
    init(scalars: [U256], ordinaryKey: [UInt8], layout: LockLayout, level: VaultLevel, network: VaultNetwork) throws {
        guard Derivation.keepsSetupRule(scalars: scalars, layout: layout) else { throw VaultError.secretsBreakTheSetupRule }
        guard ordinaryKey.count == 32, let publicKey = Curve.publicKey(secretKey: ordinaryKey) else {
            throw VaultError.secretsBreakTheSetupRule
        }
        self.level = level
        self.network = network
        self.layout = layout
        self.scalars = scalars
        self.openings = scalars.map { SignatureEncoding.encode(r: FixedPoint.r, s: $0) }
        self.commitments = openings.map { Hash.hash160($0) }
        self.ordinarySecretKey = ordinaryKey
        self.ordinaryPublicKey = publicKey
        self.script = LockScript.build(layout: layout, commitments: commitments, ordinaryKey: publicKey)
    }

    /// The witness script: 1,985 bytes. Public once the vault is spent.
    public var witnessScript: Data { Data(script) }

    /// The scriptPubKey of the vault's output: OP_0 and the SHA-256 of the witness script.
    public var scriptPubKey: Data { Data(LockScript.scriptPubKey(witnessScript: script)) }

    /// The address to fund, once. It looks like any other `bc1q` address, only longer.
    public var address: String {
        Address.segwit(prefix: network.addressPrefix, version: 0, program: Hash.sha256(script))
    }
}

extension Vault: CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
    public var description: String { "Vault(level \(level.rawValue), \(network.rawValue), \(address))" }
    public var debugDescription: String { description }
    /// Nothing to walk into: `dump` and the debugger's summary show no secret.
    public var customMirror: Mirror { Mirror(self, children: ["address": address]) }
}
