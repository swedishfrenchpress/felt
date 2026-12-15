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

    func testSignetRatesAreHeldToTheCeiling() {
        // blockstream.info's Signet estimates on 2026-12-08.
        let rates = FeeRates.select(from: [1: 1999.408, 6: 1999.408, 25: 1999.408, 144: 0.1], network: .signet)
        XCTAssertEqual(rates, FeeRates(fast: 5, normal: 5, slow: 1))
    }

    func testTheSignetCeilingLeavesOtherNetworksAlone() {
        let rates = FeeRates.select(from: [1: 1999.408, 6: 1999.408, 144: 0.1], network: .bitcoin)
        XCTAssertEqual(rates, FeeRates(fast: 1999.408, normal: 1999.408, slow: 1))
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

    /// SHRINCSnet makes a block every two and a half minutes, so its speeds
    /// say so, and a payment's usual wait is counted in its blocks.
    func testSpeedsFollowTheNetworksBlockTime() {
        let interval = BitcoinNetwork.shrincsnet.blockInterval
        XCTAssertEqual(interval, 150)
        XCTAssertEqual(
            FeeSpeed.allCases.map { $0.detail(blockInterval: interval) },
            ["About 3 minutes", "About 15 minutes", "About 6 hours"]
        )
        XCTAssertEqual(
            FeeSpeed.allCases.map { $0.detail(blockInterval: BitcoinNetwork.bitcoin.blockInterval) },
            FeeSpeed.allCases.map(\.detail)
        )
        let rates = FeeRates(fast: 3, normal: 2, slow: 1)
        XCTAssertEqual(FeeRates.usualWait(feeRate: 3, rates: rates, blockInterval: interval), 150)
        XCTAssertEqual(FeeRates.usualWait(feeRate: 2, rates: rates, blockInterval: interval), 900)
        XCTAssertEqual(FeeRates.usualWait(feeRate: 1, rates: rates, blockInterval: interval), 21_600)
        XCTAssertEqual(FeeRates.usualWait(feeRate: 3, rates: rates), 600)
        XCTAssertEqual(FeeRates.usualWait(feeRate: 1, rates: rates), 86_400)
        let histogram = MempoolHistogram(bands: [(floor: 5, vsize: 1_500_000)])
        XCTAssertEqual(histogram.usualWait(feeRate: 1, blockInterval: interval), 300)
    }

    func testDecodesEsploraFeeEstimates() throws {
        let json = #"{"1":1.707,"6":0.413,"144":0.2,"0":5,"bad":2,"10":-1}"#
        let estimates = try FeeRates.decodeEsploraEstimates(Data(json.utf8))
        XCTAssertEqual(estimates, [1: 1.707, 6: 0.413, 144: 0.2])
    }

    func testDecodesMempoolPreciseFees() throws {
        let json = #"{"fastestFee":12.5,"halfHourFee":8.1,"hourFee":4.25,"economyFee":1.5,"minimumFee":0.5}"#
        let estimates = try FeeRates.decodeMempoolPrecise(Data(json.utf8))
        XCTAssertEqual(estimates, [1: 12.5, 3: 8.1, 6: 4.25, 144: 1.5, 1008: 0.5])
        XCTAssertEqual(
            FeeRates.select(from: estimates, network: .bitcoin),
            FeeRates(fast: 12.5, normal: 4.25, slow: 1.5)
        )
    }

    // MARK: - The queue ahead, from the mempool

    func testDecodesEsplorasHistogramHighestFirst() throws {
        let json = #"{"count":3,"vsize":900,"total_fee":1,"fee_histogram":[[1.0,500],[12.5,100],[3.0,300]]}"#
        let histogram = try MempoolHistogram.decodeEsplora(Data(json.utf8))
        XCTAssertEqual(histogram.bands.map(\.floor), [12.5, 3, 1])
        XCTAssertEqual(histogram.bands.map(\.vsize), [100, 300, 500])
    }

    func testAQuietMempoolMeansTheNextBlock() {
        // 600k vB in all: everything fits in one block, ours included.
        let histogram = MempoolHistogram(bands: [(20, 100_000), (5, 200_000), (1, 300_000)])
        XCTAssertEqual(histogram.blocksUntilMined(feeRate: 1), 1)
        XCTAssertEqual(histogram.usualWait(feeRate: 1), 10 * 60)
    }

    func testABusyMempoolPutsALowFeeSeveralBlocksBack() {
        // 2.5M vB paying 5 sat/vB or more is ahead of a payment at 2.
        let histogram = MempoolHistogram(bands: [(20, 500_000), (5, 2_000_000), (1, 3_000_000)])
        XCTAssertEqual(histogram.vsizeAhead(of: 2), 2_500_000 + 3_000_000 * (5 - 2) / (5 - 1), accuracy: 1)
        XCTAssertEqual(histogram.blocksUntilMined(feeRate: 2), 5)
        XCTAssertEqual(histogram.blocksUntilMined(feeRate: 25), 1)
    }

    func testPaymentsAtTheSameFloorAsOursAreNotCountedAhead() {
        // Ours at exactly a band's floor: that band pays at least as much, so
        // all of it counts; the band below does not.
        let histogram = MempoolHistogram(bands: [(10, 400_000), (2, 1_500_000), (1, 9_000_000)])
        XCTAssertEqual(histogram.vsizeAhead(of: 2), 400_000 + 1_500_000, accuracy: 1)
        XCTAssertEqual(histogram.blocksUntilMined(feeRate: 2), 2)
    }

    func testTheTopBandHasNoCeilingSoNothingInItCountsAhead() {
        let histogram = MempoolHistogram(bands: [(50, 3_000_000)])
        XCTAssertEqual(histogram.blocksUntilMined(feeRate: 60), 1)
        XCTAssertEqual(histogram.blocksUntilMined(feeRate: 50), 1)
    }

    func testMainnetCeilingAndExtremeNumbersNeverTrap() {
        let rates = FeeRates.select(from: [1: 1_000_000, 6: 50_000, 144: 10_000], network: .bitcoin)
        XCTAssertEqual(
            rates,
            FeeRates(fast: FeeRates.maxSatPerVb, normal: FeeRates.maxSatPerVb, slow: FeeRates.maxSatPerVb)
        )
        XCTAssertEqual(FeeRates.satPerKwu(.infinity), 250)
        XCTAssertEqual(FeeRates.satPerKwu(.nan), 250)
        XCTAssertEqual(FeeRates.satPerKwu(1e300), UInt64(FeeRates.maxSatPerVb * 250))

        let hugeHistogram = MempoolHistogram(bands: [(100, 1e300), (1, 1e300)])
        XCTAssertEqual(hugeHistogram.blocksUntilMined(feeRate: 1), MempoolHistogram.maxBlocksUntilMined)
    }

    func testHighFeeWarningFlagsDisproportionateOrLargeFees() {
        let normal = PreparedSend(id: UUID(), address: "bc1qtest", amount: 50_000, fee: 500, txid: "a")
        XCTAssertFalse(normal.hasUnusuallyHighFee)

        let smallPaymentNormalFee = PreparedSend(id: UUID(), address: "bc1qtest", amount: 2_000, fee: 400, txid: "b")
        XCTAssertFalse(smallPaymentNormalFee.hasUnusuallyHighFee)

        let highPercent = PreparedSend(id: UUID(), address: "bc1qtest", amount: 40_000, fee: 6_000, txid: "c")
        XCTAssertTrue(highPercent.hasUnusuallyHighFee)

        let highAbsolute = PreparedSend(id: UUID(), address: "bc1qtest", amount: 10_000_000, fee: 120_000, txid: "d")
        XCTAssertTrue(highAbsolute.hasUnusuallyHighFee)
    }

    @MainActor
    func testVaultFeeCalculationClampsAndRejectsNonFinite() {
        XCTAssertNil(VaultManager.feeSats(rate: .infinity, floor: 2, virtualSize: 150))
        XCTAssertNil(VaultManager.feeSats(rate: .nan, floor: 2, virtualSize: 150))
        XCTAssertNil(VaultManager.feeSats(rate: 10, floor: 2, virtualSize: 0))
        XCTAssertEqual(
            VaultManager.feeSats(rate: 1_000_000, floor: 2, virtualSize: 100),
            UInt64(FeeRates.maxSatPerVb * 100)
        )
    }
}
