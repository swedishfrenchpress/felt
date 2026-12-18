import BitcoinDevKit
import Foundation

/// Somewhere bitcoin can be sent: a plain address, or a `bitcoin:` request
/// (BIP21) that may carry an amount.
struct BitcoinRequest: Equatable, Sendable {
    /// The on chain address, in its canonical spelling.
    let address: String
    /// The amount the request asks for, when it names one.
    let amountSats: UInt64?
}

enum BitcoinRequestError: Error, Equatable {
    /// Not an address or a `bitcoin:` request at all (an ecash token, a web
    /// link, a mistyped address).
    case notBitcoinAddress
    /// A Lightning invoice or LNURL: a real way to be paid, but not one an
    /// on chain wallet can pay.
    case lightning
    /// A real address, for another Bitcoin network: the one it is for, where
    /// its spelling tells, and the one the wallet is on.
    case wrongNetwork(address: AddressNetwork?, wallet: BitcoinNetwork)
    /// A `bitcoin:` request this wallet must not pay as it stands: an unknown
    /// required parameter, or an amount it cannot read.
    case unsupported

    /// What an address's spelling says it is for. Testnet and Signet spell
    /// their addresses alike, so they are one answer. SHRINCSnet's own
    /// addresses (Pay-to-Merkle-Root) are told apart from those.
    enum AddressNetwork: Equatable, Sendable {
        case mainnet, test, shrincsnet, regtest

        var name: String {
            switch self {
            case .mainnet: "Bitcoin mainnet"
            case .test: "a test network"
            case .shrincsnet: "SHRINCSnet"
            case .regtest: "Regtest"
            }
        }
    }

    /// The words shown under the field or under the Send tab's block. Where
    /// felt knows more than that it cannot pay, it says what it was given.
    var message: String {
        switch self {
        case .notBitcoinAddress:
            "Not a Bitcoin address"
        case .lightning:
            "This is for Lightning. felt sends to Bitcoin addresses only."
        case .wrongNetwork(let address?, let wallet):
            "This address is for \(address.name). This wallet is on \(wallet.spokenName)."
        case .wrongNetwork(nil, _):
            "This address is for a different Bitcoin network"
        case .unsupported:
            "This Bitcoin request isn't supported"
        }
    }

    var isWrongNetwork: Bool {
        if case .wrongNetwork = self { return true }
        return false
    }

    /// Something whole that felt will never be able to pay, as against a typo
    /// or an address half typed. It is said as soon as it is seen.
    var isFinishedEntry: Bool { isWrongNetwork || self == .lightning }
}

private extension BitcoinNetwork {
    /// The network as a refusal names it.
    var spokenName: String {
        switch self {
        case .bitcoin: "Bitcoin mainnet"
        case .signet: "Signet"
        case .regtest: "Regtest"
        case .shrincsnet: "SHRINCSnet"
        }
    }
}

enum BitcoinRequestParser {
    /// What an address string is on a given network.
    enum AddressCheck: Equatable {
        case valid(canonical: String)
        case wrongNetwork
        case invalid
    }

    /// Parses a scanned, pasted or typed string. The scheme is matched without
    /// regard to case, `label`, `message` and `lightning` are ignored, and an
    /// unknown `req-` parameter rejects the whole request.
    static func parse(
        _ raw: String,
        network: BitcoinNetwork,
        checkAddress: (String, BitcoinNetwork) -> AddressCheck = checkAddress
    ) -> Result<BitcoinRequest, BitcoinRequestError> {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return .failure(.notBitcoinAddress) }
        if isLightning(trimmed) { return .failure(.lightning) }

        let scheme = "bitcoin:"
        guard trimmed.lowercased().hasPrefix(scheme) else {
            return address(trimmed, amount: nil, network: network, checkAddress: checkAddress)
        }

        var body = String(trimmed.dropFirst(scheme.count))
        if body.hasPrefix("//") { body.removeFirst(2) }
        let parts = body.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false)
        let addressPart = String(parts.first ?? "")
        let query = parts.count > 1 ? String(parts[1]) : ""

        var amount: UInt64?
        var namesLightning = false
        for pair in query.split(separator: "&") {
            let keyValue = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            guard let decodedKey = String(keyValue[0]).removingPercentEncoding else {
                return .failure(.unsupported)
            }
            let key = decodedKey.lowercased()
            let rawValue = keyValue.count > 1 ? String(keyValue[1]) : ""
            switch key {
            case "amount":
                guard amount == nil else { return .failure(.unsupported) }
                guard let decodedValue = rawValue.removingPercentEncoding,
                      let sats = satoshis(fromBitcoin: decodedValue) else {
                    return .failure(.unsupported)
                }
                amount = sats
            case "lightning":
                namesLightning = true
            case "label", "message":
                continue
            default:
                // A sender marks a parameter it insists on with `req-`. One we
                // don't understand means we would pay something else.
                if key.hasPrefix("req-") { return .failure(.unsupported) }
            }
        }

        // A request with only a Lightning invoice has nothing on chain to pay.
        guard !addressPart.isEmpty else { return .failure(namesLightning ? .lightning : .notBitcoinAddress) }
        return address(
            addressPart.removingPercentEncoding ?? addressPart,
            amount: amount.flatMap { $0 > 0 ? $0 : nil },
            network: network,
            checkAddress: checkAddress
        )
    }

    private static func address(
        _ candidate: String,
        amount: UInt64?,
        network: BitcoinNetwork,
        checkAddress: (String, BitcoinNetwork) -> AddressCheck
    ) -> Result<BitcoinRequest, BitcoinRequestError> {
        switch checkAddress(candidate, network) {
        case .valid(let canonical):
            return .success(BitcoinRequest(address: canonical, amountSats: amount))
        case .wrongNetwork:
            return .failure(.wrongNetwork(address: addressNetwork(of: candidate), wallet: network))
        case .invalid:
            return .failure(.notBitcoinAddress)
        }
    }

    /// A Lightning invoice or LNURL, with or without its `lightning:` scheme.
    /// A Lightning address is left out on purpose: it is spelled exactly as
    /// an email address is.
    static func isLightning(_ text: String) -> Bool {
        var body = text.lowercased()
        if body.hasPrefix("lightning:") {
            body.removeFirst("lightning:".count)
            return !body.isEmpty
        }
        guard body.count >= 20, body.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber) }) else { return false }
        return ["lnbc", "lntb", "lnurl"].contains { body.hasPrefix($0) }
    }

    /// The network an address is spelled for, from how it starts. Only asked
    /// about an address BDK has already found real.
    static func addressNetwork(of candidate: String) -> BitcoinRequestError.AddressNetwork? {
        let text = candidate.trimmingCharacters(in: .whitespacesAndNewlines)
        let lowered = text.lowercased()
        if lowered.hasPrefix("bcrt1") { return .regtest }
        if lowered.hasPrefix("bc1") { return .mainnet }
        if isPayToMerkleRootOnTest(text) { return .shrincsnet }
        if lowered.hasPrefix("tb1") { return .test }
        // The older spellings tell by their first character, and case counts.
        switch text.first {
        case "1", "3": return .mainnet
        case "m", "n", "2": return .test
        default: return nil
        }
    }

    /// A test network's Pay-to-Merkle-Root address: segwit version 2, which
    /// its spelling shows as `tb1z`. SHRINCSnet's wallet has one.
    static func isPayToMerkleRootOnTest(_ candidate: String) -> Bool {
        candidate.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("tb1z")
    }

    /// Whole bitcoin with up to eight decimals, as satoshis. nil for anything
    /// else: a ninth decimal would be a fraction of a satoshi.
    static func satoshis(fromBitcoin text: String) -> UInt64? {
        let parts = text.split(separator: ".", maxSplits: 1, omittingEmptySubsequences: false)
        guard let whole = parts.first, parts.count <= 2 else { return nil }
        let fraction = parts.count == 2 ? parts[1] : ""
        guard !(whole.isEmpty && fraction.isEmpty),
              whole.allSatisfy(\.isASCIIDigit), fraction.allSatisfy(\.isASCIIDigit),
              fraction.count <= 8 else { return nil }
        let padded = fraction + String(repeating: "0", count: 8 - fraction.count)
        guard let wholeValue = UInt64(whole.isEmpty ? "0" : String(whole)),
              let fractionValue = UInt64(padded.isEmpty ? "0" : String(padded)) else { return nil }
        let (scaled, overflow) = wholeValue.multipliedReportingOverflow(by: 100_000_000)
        guard !overflow else { return nil }
        let (total, sumOverflow) = scaled.addingReportingOverflow(fractionValue)
        // More than every bitcoin there will ever be is not an amount.
        guard !sumOverflow, total <= 2_100_000_000_000_000 else { return nil }
        return total
    }

    /// Checks an address against the network with BDK. An address that only
    /// fails because it belongs to another network is told apart from junk.
    static func checkAddress(_ candidate: String, network: BitcoinNetwork) -> AddressCheck {
        do {
            let address = try Address(address: candidate, network: network.bdkNetwork)
            // Signet and SHRINCSnet spell their addresses alike, so BDK
            // takes either on both. But only SHRINCSnet knows
            // Pay-to-Merkle-Root: on Signet nothing guards such an output,
            // and coins sent to it could be taken by anyone.
            if network == .signet, isPayToMerkleRootOnTest(candidate) { return .wrongNetwork }
            return .valid(canonical: address.description)
        } catch AddressParseError.NetworkValidation {
            return .wrongNetwork
        } catch {
            return .invalid
        }
    }
}

private extension Character {
    var isASCIIDigit: Bool { isASCII && isNumber }
}
