import XCTest
@testable import felt

/// Choosing a fee rate for each speed from the server's estimates.
final class FeeRatesTests: XCTestCase {
    func testPicksTheEstimatesForOneSixAnd144Blocks() {
        let rates = FeeRates.select(from: [1: 24.5, 2: 20, 6: 9.25, 25: 4, 144: 2.1, 504: 1.5], network: .bitcoin)
        XCTAssertEqual(rates, FeeRates(fast: 24.5, normal: 9.25, slow: 2.1))
    }

    func testRatesAreHeldToTheOneSatPerVbFloor() {
        // Signet's estimates sit well under 1 sat/vB.
        let rates = FeeRates.select(from: [1: 1, 6: 0.1, 144: 0.1], network: .signet)
        XCTAssertEqual(rates, FeeRates(fast: 1, normal: 1, slow: 1))
        XCTAssertEqual(rates?.satPerKwu(.slow), 250)
    }

    func testMissingTargetTakesTheClosestFasterEstimate() {
        // No estimate for 6 blocks: 5 blocks confirms at least as soon.
        let rates = FeeRates.select(from: [1: 30, 3: 18, 5: 12, 10: 7, 144: 3], network: .bitcoin)
        XCTAssertEqual(rates?.normal, 12)
        // No estimate for 144 blocks either: 25 is the closest faster one.
        let noSlow = FeeRates.select(from: [1: 30, 6: 10, 25: 5, 504: 2], network: .bitcoin)
        XCTAssertEqual(noSlow?.slow, 5)
    }

    func testMissingTargetWithNothingFasterTakesTheClosestSlowerEstimate() {
        let rates = FeeRates.select(from: [2: 22, 6: 10, 144: 3], network: .bitcoin)
        XCTAssertEqual(rates?.fast, 22)
    }

    func testAFasterSpeedNeverPaysLessThanASlowerOne() {
        // Estimates can come back out of order when the mempool is quiet.
        let rates = FeeRates.select(from: [1: 2, 6: 5, 144: 3], network: .bitcoin)
        XCTAssertEqual(rates, FeeRates(fast: 5, normal: 5, slow: 3))
    }

    func testNoEstimatesMeansNoRatesOffRegtest() {
        XCTAssertNil(FeeRates.select(from: [:], network: .bitcoin))
        XCTAssertNil(FeeRates.select(from: [:], network: .signet))
        // An estimate that is not a rate is no estimate.
        XCTAssertNil(FeeRates.select(from: [1: 0, 6: -3, 144: .nan], network: .bitcoin))
    }

    func testRegtestFallsBackToFixedRatesWhenTheServerHasNone() {
        XCTAssertEqual(
            FeeRates.select(from: [:], network: .regtest),
            FeeRates(fast: 5, normal: 2, slow: 1)
        )
    }

    func testRegtestUsesRealEstimatesWhenTheServerHasThem() {
        XCTAssertEqual(
            FeeRates.select(from: [1: 12, 6: 6, 144: 3], network: .regtest),
            FeeRates(fast: 12, normal: 6, slow: 3)
        )
    }

    func testConversionToSatPerKwuRoundsUp() {
        XCTAssertEqual(FeeRates.satPerKwu(1), 250)
        XCTAssertEqual(FeeRates.satPerKwu(2.5), 625)
        XCTAssertEqual(FeeRates.satPerKwu(1.001), 251)
        XCTAssertEqual(FeeRates.satPerKwu(0.2), 250, "Never under the floor")
    }

    func testSpeedsMatchTheProductTable() {
        XCTAssertEqual(FeeSpeed.allCases.map(\.title), ["Fast", "Normal", "Slow"])
        XCTAssertEqual(
            FeeSpeed.allCases.map(\.detail),
            ["About 10 minutes", "About 1 hour", "About 1 day"]
        )
        XCTAssertEqual(FeeSpeed.allCases.map(\.targetBlocks), [1, 6, 144])
    }
}
