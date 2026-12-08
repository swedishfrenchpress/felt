import Foundation
import VaultKit

/// Minimal macOS CLI bridge into felt's native `VaultKit` engine.
///
/// Always reads the 32-byte vault entropy as 64 hex characters on stdin so the
/// secret never appears in process arguments or shell history.
@main
struct FeltVaultCLI {
    static func main() async {
        do {
            try await run()
        } catch {
            fputs("error: \(error)\n", stderr)
            exit(1)
        }
    }

    private static func run() async throws {
        let args = Array(CommandLine.arguments.dropFirst())
        guard let command = args.first else {
            throw CLIError("usage: felt-vault-cli <address|spend|export-lock> [options]")
        }
        let flags = parseFlags(Array(args.dropFirst()))

        let entropy = try readEntropyFromStdin()
        let level = try parseLevel(flags["--level"] ?? "72")
        let network = try parseNetwork(flags["--network"] ?? "regtest")
        let vault = try Vault(entropy: entropy, level: level, network: network)

        switch command {
        case "address":
            let destination = flags["--to"]
            let vsize: Int
            if let destination {
                vsize = try vault.spendVirtualSize(to: .address(destination))
            } else {
                // Representative native SegWit output for sizing.
                vsize = try vault.spendVirtualSize(to: .scriptPubKey(Data([0x00, 0x14] + [UInt8](repeating: 0, count: 20))))
            }
            let payload: [String: Any] = [
                "address": vault.address,
                "scriptPubKey": hex(vault.scriptPubKey),
                "level": level.rawValue,
                "network": network.rawValue,
                "spendVirtualSize": vsize,
                "hardwareSHA256": Vault.usesHardwareSHA256,
            ]
            try printJSON(payload)

        case "spend":
            guard let txid = flags["--txid"],
                  let voutRaw = flags["--vout"], let vout = UInt32(voutRaw),
                  let amountRaw = flags["--amount"], let amount = UInt64(amountRaw),
                  let destination = flags["--to"],
                  let feeRaw = flags["--fee"], let fee = UInt64(feeRaw) else {
                throw CLIError("spend requires --txid --vout --amount --to --fee")
            }
            let funding = try VaultFunding(txid: txid, vout: vout, amount: amount)
            let spend = try await vault.spend(
                funding: funding,
                to: .address(destination),
                fee: fee
            ) { progress in
                let rate = progress.triesPerSecond / 1_000_000.0
                fputs(
                    String(
                        format: "\rsearching: %llu tries (%.1fM/s, %.1fs)   ",
                        progress.tries,
                        rate,
                        progress.elapsed
                    ),
                    stderr
                )
            }
            fputs("\n", stderr)
            let payload: [String: Any] = [
                "txid": spend.txid,
                "rawTransactionHex": spend.rawTransactionHex,
                "virtualSize": spend.virtualSize,
                "weight": spend.weight,
                "fee": spend.fee,
                "amountPaid": spend.amountPaid,
                "tries": spend.tries,
                "arrangements": spend.arrangements,
                "locktime": spend.locktime,
                "sequence": spend.sequence,
            ]
            try printJSON(payload)

        case "export-lock":
            let data = vault.exportLockFile()
            FileHandle.standardOutput.write(data)
            FileHandle.standardOutput.write(Data("\n".utf8))

        default:
            throw CLIError("unknown command: \(command)")
        }
    }

    private static func readEntropyFromStdin() throws -> Data {
        let raw = FileHandle.standardInput.readDataToEndOfFile()
        guard let text = String(data: raw, encoding: .utf8)?
            .trimmingCharacters(in: .whitespacesAndNewlines),
              let data = decodeHex(text),
              data.count == 32 else {
            throw CLIError("expected 64 hex chars (32 bytes) of vault entropy on stdin")
        }
        return data
    }

    private static func parseFlags(_ args: [String]) -> [String: String] {
        var result: [String: String] = [:]
        var i = 0
        while i < args.count {
            let key = args[i]
            if key.hasPrefix("--"), i + 1 < args.count, !args[i + 1].hasPrefix("--") {
                result[key] = args[i + 1]
                i += 2
            } else {
                result[key] = "true"
                i += 1
            }
        }
        return result
    }

    private static func parseLevel(_ raw: String) throws -> VaultLevel {
        switch raw {
        case "64": return .level64
        case "72": return .level72
        case "80": return .level80
        default: throw CLIError("unsupported --level \(raw); expected 64, 72, or 80")
        }
    }

    private static func parseNetwork(_ raw: String) throws -> VaultNetwork {
        guard let network = VaultNetwork(rawValue: raw) else {
            throw CLIError("unsupported --network \(raw); expected bitcoin, signet, or regtest")
        }
        return network
    }

    private static func decodeHex(_ hex: String) -> Data? {
        guard hex.count % 2 == 0 else { return nil }
        var bytes = [UInt8]()
        bytes.reserveCapacity(hex.count / 2)
        var idx = hex.startIndex
        while idx < hex.endIndex {
            let next = hex.index(idx, offsetBy: 2)
            guard let b = UInt8(hex[idx..<next], radix: 16) else { return nil }
            bytes.append(b)
            idx = next
        }
        return Data(bytes)
    }

    private static func hex(_ data: Data) -> String {
        data.map { String(format: "%02x", $0) }.joined()
    }

    private static func printJSON(_ object: [String: Any]) throws {
        let data = try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys, .prettyPrinted])
        FileHandle.standardOutput.write(data)
        FileHandle.standardOutput.write(Data("\n".utf8))
    }

    private struct CLIError: Error, CustomStringConvertible {
        let description: String
        init(_ description: String) { self.description = description }
    }
}
