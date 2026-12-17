import XCTest
@testable import felt

/// Reading what a scanner, the clipboard or the address field hands over: a
/// plain address, or a `bitcoin:` request (BIP21).
final class BitcoinRequestParserTests: XCTestCase {
    private let mainnetAddress = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private let signetAddress = "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl"

    private func parse(_ text: String, network: BitcoinNetwork = .bitcoin) -> Result<BitcoinRequest, BitcoinRequestError> {
        BitcoinRequestParser.parse(text, network: network)
    }

    func testPlainAddress() {
        XCTAssertEqual(parse(mainnetAddress), .success(BitcoinRequest(address: mainnetAddress, amountSats: nil)))
        XCTAssertEqual(parse("  \(mainnetAddress)\n"), .success(BitcoinRequest(address: mainnetAddress, amountSats: nil)))
    }

    func testLegacyAndScriptAddresses() {
        XCTAssertEqual(
            parse("1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2"),
            .success(BitcoinRequest(address: "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2", amountSats: nil))
        )
        XCTAssertEqual(
            parse("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"),
            .success(BitcoinRequest(address: "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", amountSats: nil))
        )
    }

    func testRequestWithAmount() {
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?amount=0.0005"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: 50_000))
        )
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?amount=1"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: 100_000_000))
        )
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?amount=0.00000001"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: 1))
        )
    }

    func testRequestWithoutAmount() {
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: nil))
        )
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?amount=0"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: nil)),
            "A zero amount asks for nothing in particular"
        )
    }

    func testSchemeIsCaseInsensitive() {
        // QR codes often carry the whole request in capitals.
        XCTAssertEqual(
            parse("BITCOIN:\(mainnetAddress.uppercased())?amount=0.001"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: 100_000))
        )
        XCTAssertEqual(
            parse("Bitcoin:\(mainnetAddress)"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: nil))
        )
    }

    func testLabelAndMessageAreIgnored() {
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?label=Luke-Jr&amount=0.002&message=Donation%20for%20project"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: 200_000))
        )
    }

    func testLightningParameterIsIgnoredAndTheOnchainAddressIsUsed() {
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?amount=0.0001&lightning=lnbc100u1pexampleinvoice"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: 10_000))
        )
    }

    func testRequestWithOnlyALightningInvoiceHasNothingToPay() {
        XCTAssertEqual(parse("bitcoin:?lightning=lnbc100u1pexampleinvoice"), .failure(.lightning))
        XCTAssertEqual(parse("bitcoin:?label=nothing"), .failure(.notBitcoinAddress))
    }

    func testUnknownRequiredParameterIsRejected() {
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?req-somethingyoudontunderstand=50&amount=0.001"),
            .failure(.unsupported)
        )
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?%72eq-something=50&amount=0.001"),
            .failure(.unsupported),
            "Percent-encoded req- parameters must still be recognized and rejected"
        )
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?somethingyoudontunderstand=50&amount=0.001"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: 100_000)),
            "A parameter that is not required is skipped"
        )
    }

    func testDuplicateAmountParametersAreRejected() {
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?amount=0.001&amount=1.0"),
            .failure(.unsupported)
        )
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?amount=0.001&am%6funt=0.002"),
            .failure(.unsupported)
        )
    }

    func testUnreadableAmountIsRejected() {
        for amount in ["abc", "0.000000001", "1,5", "-1", "1e3", "", "22000000"] {
            XCTAssertEqual(
                parse("bitcoin:\(mainnetAddress)?amount=\(amount)"),
                .failure(.unsupported),
                "amount=\(amount)"
            )
        }
    }

    /// Signet and SHRINCSnet spell their addresses alike, but only
    /// SHRINCSnet knows Pay-to-Merkle-Root. On Signet such an address is
    /// refused: nothing there guards coins sent to it.
    func testSignetRefusesASHRINCSnetAddress() {
        let payToMerkleRoot = "tb1zwqxwmd4mdh8mzercf5zgz9krrmvm6xapdlp3lufxnk9txfez2wsqqkv4ss"
        XCTAssertEqual(
            parse(payToMerkleRoot, network: .signet), .failure(.wrongNetwork(address: .shrincsnet, wallet: .signet))
        )
        XCTAssertEqual(
            BitcoinRequestError.wrongNetwork(address: .shrincsnet, wallet: .signet).message,
            "This address is for SHRINCSnet. This wallet is on Signet."
        )
        XCTAssertEqual(
            parse(payToMerkleRoot, network: .bitcoin), .failure(.wrongNetwork(address: .shrincsnet, wallet: .bitcoin))
        )
        guard case .success = parse(payToMerkleRoot, network: .shrincsnet) else {
            return XCTFail("SHRINCSnet pays its own addresses")
        }
        // An ordinary test address is still Signet's.
        guard case .success = parse(signetAddress, network: .signet) else { return XCTFail("Signet pays tb1q") }
    }

    func testAddressForAnotherNetworkIsRejected() {
        XCTAssertEqual(
            parse(signetAddress, network: .bitcoin), .failure(.wrongNetwork(address: .test, wallet: .bitcoin))
        )
        XCTAssertEqual(
            parse(mainnetAddress, network: .signet), .failure(.wrongNetwork(address: .mainnet, wallet: .signet))
        )
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?amount=0.1", network: .regtest),
            .failure(.wrongNetwork(address: .mainnet, wallet: .regtest))
        )
        XCTAssertEqual(
            parse(signetAddress, network: .signet),
            .success(BitcoinRequest(address: signetAddress, amountSats: nil))
        )
    }

    func testAnythingElseIsNotABitcoinAddress() {
        let junk = [
            "",
            "hello",
            "cashuAeyJ0b2tlbiI6W3sicHJvb2ZzIjpbXX1dfQ",
            "https://mempool.space",
            "satoshi@example.com",
            // One character off: the checksum no longer holds.
            "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyv",
        ]
        for text in junk {
            XCTAssertEqual(parse(text), .failure(.notBitcoinAddress), text)
        }
    }

    /// A Lightning invoice is a real way to be paid, so it is named, not
    /// called junk. A Lightning address is spelled as an email address is,
    /// so it is left as not an address.
    func testALightningInvoiceIsNamed() {
        let lightning = [
            "lnbc2500u1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq",
            "LNBC2500U1PVJLUEZPP5QQQSYQCYQ5RQWZQFQQQSYQCYQ5RQWZQFQQQSYQCYQ5RQWZQFQYPQ",
            "lntb20m1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq",
            "lightning:lnbc2500u1pvjluez",
            "lnurl1dp68gurn8ghj7um9wfmxjcm99e3k7mf0v9cxj0m385ekvcenxc6r2c35xvukxefcv5mkvv34x5ekzd3ev56nyd3hxqurzepexejxxepnxscrvwfnv9nxzcn9xq6xyefhvgcxxcmyxymnserxfq5fns",
        ]
        for text in lightning {
            XCTAssertEqual(parse(text), .failure(.lightning), text)
        }
        XCTAssertEqual(parse("lnbc"), .failure(.notBitcoinAddress), "four letters are not an invoice")
        XCTAssertTrue(BitcoinRequestError.lightning.isFinishedEntry)
        XCTAssertFalse(BitcoinRequestError.notBitcoinAddress.isFinishedEntry)
    }

    func testMessagesAreTheSpecifiedWords() {
        XCTAssertEqual(BitcoinRequestError.notBitcoinAddress.message, "Not a Bitcoin address")
        XCTAssertEqual(
            BitcoinRequestError.lightning.message,
            "This is for Lightning. felt sends to Bitcoin addresses only."
        )
        XCTAssertEqual(
            BitcoinRequestError.wrongNetwork(address: .mainnet, wallet: .signet).message,
            "This address is for Bitcoin mainnet. This wallet is on Signet."
        )
        XCTAssertEqual(
            BitcoinRequestError.wrongNetwork(address: .test, wallet: .bitcoin).message,
            "This address is for a test network. This wallet is on Bitcoin mainnet."
        )
        XCTAssertEqual(
            BitcoinRequestError.wrongNetwork(address: nil, wallet: .bitcoin).message,
            "This address is for a different Bitcoin network"
        )
    }

    func testAnAddressTellsItsNetworkByHowItStarts() {
        XCTAssertEqual(BitcoinRequestParser.addressNetwork(of: mainnetAddress), .mainnet)
        XCTAssertEqual(BitcoinRequestParser.addressNetwork(of: signetAddress), .test)
        XCTAssertEqual(BitcoinRequestParser.addressNetwork(of: "bcrt1qsw0egy36whuqnwun6nxmfsjy6k7yxsdhwndxvjn"), .regtest)
        XCTAssertEqual(BitcoinRequestParser.addressNetwork(of: "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"), .mainnet)
        XCTAssertEqual(BitcoinRequestParser.addressNetwork(of: "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"), .mainnet)
        XCTAssertEqual(BitcoinRequestParser.addressNetwork(of: "mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn"), .test)
    }

    /// A refusal that says more stays up longer, within limits.
    func testALongerRefusalStaysLonger() {
        XCTAssertEqual(SendFlow.refusalHold(for: BitcoinRequestError.notBitcoinAddress.message), .seconds(2))
        let long = SendFlow.refusalHold(for: BitcoinRequestError.wrongNetwork(address: .mainnet, wallet: .signet).message)
        XCTAssertGreaterThan(long, .seconds(3))
        XCTAssertLessThanOrEqual(SendFlow.refusalHold(for: String(repeating: "a", count: 400)), .seconds(5))
    }

    func testAmountConversion() {
        XCTAssertEqual(BitcoinRequestParser.satoshis(fromBitcoin: "21000000"), 2_100_000_000_000_000)
        XCTAssertEqual(BitcoinRequestParser.satoshis(fromBitcoin: ".5"), 50_000_000)
        XCTAssertEqual(BitcoinRequestParser.satoshis(fromBitcoin: "5."), 500_000_000)
        XCTAssertNil(BitcoinRequestParser.satoshis(fromBitcoin: "."))
        XCTAssertNil(BitcoinRequestParser.satoshis(fromBitcoin: "21000000.00000001"))
    }
}
