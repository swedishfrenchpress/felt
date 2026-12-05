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
        XCTAssertEqual(parse("bitcoin:?lightning=lnbc100u1pexampleinvoice"), .failure(.notBitcoinAddress))
    }

    func testUnknownRequiredParameterIsRejected() {
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?req-somethingyoudontunderstand=50&amount=0.001"),
            .failure(.unsupported)
        )
        XCTAssertEqual(
            parse("bitcoin:\(mainnetAddress)?somethingyoudontunderstand=50&amount=0.001"),
            .success(BitcoinRequest(address: mainnetAddress, amountSats: 100_000)),
            "A parameter that is not required is skipped"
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

    func testAddressForAnotherNetworkIsRejected() {
        XCTAssertEqual(parse(signetAddress, network: .bitcoin), .failure(.wrongNetwork))
        XCTAssertEqual(parse(mainnetAddress, network: .signet), .failure(.wrongNetwork))
        XCTAssertEqual(parse("bitcoin:\(mainnetAddress)?amount=0.1", network: .regtest), .failure(.wrongNetwork))
        XCTAssertEqual(
            parse(signetAddress, network: .signet),
            .success(BitcoinRequest(address: signetAddress, amountSats: nil))
        )
    }

    func testAnythingElseIsNotABitcoinAddress() {
        let junk = [
            "",
            "hello",
            "lnbc2500u1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq",
            "lightning:lnbc2500u1pvjluez",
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

    func testMessagesAreTheSpecifiedWords() {
        XCTAssertEqual(BitcoinRequestError.notBitcoinAddress.message, "Not a Bitcoin address")
        XCTAssertEqual(
            BitcoinRequestError.wrongNetwork.message,
            "This address is for a different Bitcoin network"
        )
    }

    func testAmountConversion() {
        XCTAssertEqual(BitcoinRequestParser.satoshis(fromBitcoin: "21000000"), 2_100_000_000_000_000)
        XCTAssertEqual(BitcoinRequestParser.satoshis(fromBitcoin: ".5"), 50_000_000)
        XCTAssertEqual(BitcoinRequestParser.satoshis(fromBitcoin: "5."), 500_000_000)
        XCTAssertNil(BitcoinRequestParser.satoshis(fromBitcoin: "."))
        XCTAssertNil(BitcoinRequestParser.satoshis(fromBitcoin: "21000000.00000001"))
    }

    func testReceiveRequestRoundTrips() {
        XCTAssertEqual(BitcoinRequestParser.uri(address: mainnetAddress, amountSats: nil), mainnetAddress)
        let uri = BitcoinRequestParser.uri(address: mainnetAddress, amountSats: 123_456)
        XCTAssertEqual(uri, "bitcoin:\(mainnetAddress)?amount=0.00123456")
        XCTAssertEqual(parse(uri), .success(BitcoinRequest(address: mainnetAddress, amountSats: 123_456)))
        XCTAssertEqual(BitcoinRequestParser.bitcoinString(100_000_000), "1")
        XCTAssertEqual(BitcoinRequestParser.bitcoinString(150_000_000), "1.5")
        XCTAssertEqual(BitcoinRequestParser.bitcoinString(1), "0.00000001")
    }
}
