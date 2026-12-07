import CoreImage
import SwiftUI
import XCTest
@testable import felt

/// Pins felt's QR cells (DESIGN.md §5, "QR cells") and checks the drawn code
/// still scans, so a change to the style cannot quietly break it.
final class QRStyleTests: XCTestCase {
    private let segwit = "bc1q3kfdw99pdtrst85qhkcgxnhxzczlvg9quyfflw"
    private let segwitRequest = "bitcoin:bc1q3kfdw99pdtrst85qhkcgxnhxzczlvg9quyfflw?amount=0.00087400"
    private let taprootRequest = "bitcoin:bc1p5d7rjq7g6rdk2yhzks9smlaqtedr4dekq08ge8ztwac72sfr9rusxg3297?amount=0.00087400"

    func testValuesStayAtTheCheckedStyle() {
        XCTAssertEqual(QRStyle.correctionLevel, "Q")
        XCTAssertEqual(QRStyle.cellSize, 0.85)
        XCTAssertEqual(QRStyle.cornerRatio, 0.28)
        XCTAssertEqual(QRStyle.markSide, 9)
        XCTAssertEqual(QRStyle.markSymbolSizes, 33...41)
    }

    func testAddressesCarryTheF() throws {
        let address = try code(segwit)
        XCTAssertEqual(address.symbolSize, 33)
        XCTAssertTrue(address.hasMark)
        let request = try code(segwitRequest)
        XCTAssertEqual(request.symbolSize, 41)
        XCTAssertTrue(request.hasMark)
    }

    func testCodesWithACentreAlignmentPatternLeaveTheFOut() throws {
        let large = try code(taprootRequest)
        XCTAssertGreaterThanOrEqual(large.symbolSize, 45)
        XCTAssertFalse(large.hasMark)
        XCTAssertFalse(large.isUnderMark(row: large.count / 2, column: large.count / 2))
    }

    func testTheFClearsLittleOfTheCodeAndNoFinderOrTimingPattern() throws {
        for payload in [segwit, segwitRequest] {
            let qr = try code(payload)
            var cleared = 0
            for row in 0..<qr.count {
                for column in 0..<qr.count where qr.isUnderMark(row: row, column: column) {
                    cleared += 1
                    XCTAssertFalse(qr.isFinder(row: row, column: column))
                    // The timing patterns run along symbol row and column 6.
                    XCTAssertNotEqual(row - QRCode.border, 6)
                    XCTAssertNotEqual(column - QRCode.border, 6)
                }
            }
            let share = Double(cleared) / Double(qr.symbolSize * qr.symbolSize)
            XCTAssertLessThan(share, 0.08, "Q recovers about 15%; the f must stay well inside it")
        }
    }

    @MainActor
    func testDrawnCodesScan() throws {
        for payload in [segwit, segwitRequest, taprootRequest] {
            let view = QRCodeView(content: payload)
                .frame(width: 280, height: 280)
                .padding(16)
                .background(Color.white)
            let renderer = ImageRenderer(content: view)
            renderer.scale = 2
            let image = try XCTUnwrap(renderer.cgImage)
            // Core Image's detector runs on the CPU; Vision cannot load its
            // model in the Simulator.
            let detector = try XCTUnwrap(CIDetector(
                ofType: CIDetectorTypeQRCode, context: nil,
                options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]
            ))
            let found = detector.features(in: CIImage(cgImage: image)).compactMap { ($0 as? CIQRCodeFeature)?.messageString }
            XCTAssertEqual(found, [payload])
        }
    }

    private func code(_ payload: String) throws -> QRCode {
        let image = try XCTUnwrap(QRCodeView.generateQRImage(from: payload)?.cgImage)
        return try XCTUnwrap(QRCode(image))
    }
}
