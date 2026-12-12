import XCTest
@testable import felt

/// The seed phrase check that runs without BDK, so entry never blocks on it.
final class SeedPhraseTests: XCTestCase {
    func testKnownValidPhrases() {
        XCTAssertTrue(SeedPhrase.isValid(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        ))
        XCTAssertTrue(SeedPhrase.isValid(
            "legal winner thank year wave sausage worth useful legal winner thank yellow"
        ))
        XCTAssertTrue(SeedPhrase.isValid(
            "letter advice cage absurd amount doctor acoustic avoid letter advice cage above"
        ))
        XCTAssertTrue(SeedPhrase.isValid("zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong"))
    }

    func testChecksumFailureIsInvalid() {
        XCTAssertFalse(SeedPhrase.isValid(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon"
        ))
        XCTAssertFalse(SeedPhrase.isValid("zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo"))
    }

    func testOnlyTwelveListedWordsAreAccepted() {
        XCTAssertFalse(SeedPhrase.isValid(""))
        XCTAssertFalse(SeedPhrase.isValid("abandon abandon about"))
        XCTAssertFalse(SeedPhrase.isValid(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon bitcoinz"
        ))
        // A valid 24-word phrase is not this wallet's kind of seed.
        XCTAssertFalse(SeedPhrase.isValid(
            Array(repeating: "abandon", count: 23).joined(separator: " ") + " art"
        ))
    }

    func testNormalizingForgivesCaseAndSpacing() {
        let messy = "  Abandon abandon\tabandon abandon abandon abandon abandon abandon\nabandon abandon abandon ABOUT "
        XCTAssertEqual(
            SeedPhrase.normalize(messy),
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        )
        XCTAssertTrue(SeedPhrase.isValid(messy))
    }

    @MainActor
    func testCopyToClipboardWritesPhraseToPasteboard() {
        let phrase = "legal winner thank year wave sausage worth useful legal winner thank yellow"
        SeedPhrase.copyToClipboard(phrase)
        XCTAssertEqual(UIPasteboard.general.string, phrase)
    }
}
