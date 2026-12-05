import BitcoinDevKit
import Foundation

/// Somewhere bitcoin can be sent: a plain address, or a `bitcoin:` request
/// (BIP21) that may carry an amount.
struct BitcoinRequest: Equatable, Sendable {
    /// The on-chain address, in its canonical spelling.
    let address: String
    /// The amount the request asks for, when it names one.
    let amountSats: UInt64?
}

enum BitcoinRequestError: Error, Equatable {
    /// Not an address or a `bitcoin:` request at all (a Lightning invoice, an
    /// ecash token, a web link).
    case notBitcoinAddress
    /// A real address, for another Bitcoin network.
    case wrongNetwork
    /// A `bitcoin:` request this wallet must not pay as it stands: an unknown
    /// required parameter, or an amount it cannot read.
    case unsupported

    /// The one line shown under the field or on the scanner.
    var message: String {
        switch self {
        case .notBitcoinAddress: "Not a Bitcoin address"
        case .wrongNetwork: "This address is for a different Bitcoin network"
        case .unsupported: "This payment request isn't supported"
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
        for pair in query.split(separator: "&") {
            let keyValue = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            let key = String(keyValue[0]).lowercased()
            let value = keyValue.count > 1
                ? (String(keyValue[1]).removingPercentEncoding ?? String(keyValue[1]))
                : ""
            switch key {
            case "amount":
                guard amount == nil else { continue }
                guard let sats = satoshis(fromBitcoin: value) else { return .failure(.unsupported) }
                amount = sats
            case "label", "message", "lightning":
                continue
            default:
                // A sender marks a parameter it insists on with `req-`. One we
                // don't understand means we would pay something else.
                if key.hasPrefix("req-") { return .failure(.unsupported) }
            }
        }

        // A request with only a Lightning invoice has nothing on-chain to pay.
        guard !addressPart.isEmpty else { return .failure(.notBitcoinAddress) }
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
            return .failure(.wrongNetwork)
        case .invalid:
            return .failure(.notBitcoinAddress)
        }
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
            return .valid(canonical: address.description)
        } catch AddressParseError.NetworkValidation {
            return .wrongNetwork
        } catch {
            return .invalid
        }
    }

    /// `bitcoin:<address>` with an optional amount, for the Receive QR.
    static func uri(address: String, amountSats: UInt64?) -> String {
        guard let amountSats, amountSats > 0 else { return address }
        return "bitcoin:\(address)?amount=\(bitcoinString(amountSats))"
    }

    /// Satoshis as whole bitcoin, with no trailing zeros ("0.0005").
    static func bitcoinString(_ sats: UInt64) -> String {
        let whole = sats / 100_000_000
        let fraction = sats % 100_000_000
        guard fraction > 0 else { return "\(whole)" }
        var digits = String(format: "%08llu", fraction)
        while digits.hasSuffix("0") { digits.removeLast() }
        return "\(whole).\(digits)"
    }
}

private extension Character {
    var isASCIIDigit: Bool { isASCII && isNumber }
}
