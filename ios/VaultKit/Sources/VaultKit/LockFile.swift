import Foundation

/// The way out: a vault written in the lock-file format of Espresso's PQSB
/// tools, so that their `python3 -m qsb2 p2wsh spend FILE ...` can spend a
/// VaultKit vault if this package's own search ever cannot.
///
/// The format is JSON with eight fields, learned from files their tool wrote:
///
///     lock      "p2wsh-pins"
///     network   "main", "signet" or "regtest"
///     limits    the length of T at each position, for example [56, 59, 59, ...]
///     pins      how many of the first positions are pinned
///     scalars   the secret scalars, 64 hex digits each, the pool's top first
///     key       the ordinary secret key, 64 hex digits
///     script    the witness script as hex
///     spent_by  null, or the id of the spend their tool built
extension Vault {
    /// This vault as a lock file.
    ///
    /// The file holds every secret of the vault in plain text. Whoever has
    /// it can spend the vault. Show or write it only when the owner asks for
    /// it, and never log it.
    public func exportLockFile() -> Data {
        var text = "{\n"
        text += "  \"lock\": \"p2wsh-pins\",\n"
        text += "  \"network\": \"\(network.lockFileName)\",\n"
        text += "  \"limits\": [\(layout.lengths.map(String.init).joined(separator: ", "))],\n"
        text += "  \"pins\": \(layout.pins),\n"
        text += "  \"scalars\": [\n"
        text += scalars.map { "    \"\($0.hex)\"" }.joined(separator: ",\n")
        text += "\n  ],\n"
        text += "  \"key\": \"\(ordinarySecretKey.hex)\",\n"
        text += "  \"script\": \"\(script.hex)\",\n"
        text += "  \"spent_by\": null\n"
        text += "}\n"
        return Data(text.utf8)
    }

    /// Reads a lock file of one of the three levels VaultKit builds. Used by
    /// the tests that compare with Espresso's tool; the app makes vaults from entropy.
    init(lockFile: Data) throws {
        guard let object = try? JSONSerialization.jsonObject(with: lockFile) as? [String: Any] else {
            throw VaultError.lockFileNotUnderstood("it is not a JSON object")
        }
        guard object["lock"] as? String == "p2wsh-pins" else { throw VaultError.lockFileNotUnderstood("it is not a lock with pins") }
        guard let networkName = object["network"] as? String, let network = VaultNetwork(lockFileName: networkName) else {
            throw VaultError.lockFileNotUnderstood("its network is not one VaultKit knows")
        }
        guard let limits = object["limits"] as? [Int], let pins = object["pins"] as? Int,
              let scalarTexts = object["scalars"] as? [String], let keyText = object["key"] as? String,
              let scriptText = object["script"] as? String else {
            throw VaultError.lockFileNotUnderstood("a field is missing")
        }
        let scalars = scalarTexts.compactMap { U256(hex: $0) }
        guard scalars.count == scalarTexts.count, let key = [UInt8](hex: keyText), key.count == 32,
              let script = [UInt8](hex: scriptText) else {
            throw VaultError.lockFileNotUnderstood("a field is not hex of the right length")
        }
        guard limits.allSatisfy({ (ShortSignature.smallestLength...ShortSignature.largestLength).contains($0) }),
              pins >= 0, pins <= limits.count, scalars.count >= limits.count + pins, (scalars.count - limits.count - pins) % 2 == 0 else {
            throw VaultError.lockFileNotUnderstood("its layout is not a lock's")
        }
        let layout = LockLayout(commitments: scalars.count, positions: limits.count, pins: pins, lengths: limits)
        guard let level = VaultLevel(layout: layout) else {
            throw VaultError.lockFileNotUnderstood("its level is not 64, 72 or 80")
        }
        try self.init(scalars: scalars, ordinaryKey: key, layout: layout, level: level, network: network)
        guard self.script == script else {
            throw VaultError.lockFileNotUnderstood("its script is not the one its secrets give")
        }
    }
}
