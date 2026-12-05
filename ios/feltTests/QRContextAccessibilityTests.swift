import XCTest
@testable import felt

final class QRContextAccessibilityTests: XCTestCase {
    func testActionNamesMatchContextMenuEntries() {
        XCTAssertEqual(QRContextAccessibility.copyActionName, "Copy")
        XCTAssertEqual(QRContextAccessibility.shareActionName, "Share")
    }

    func testBaseQRViewPromisesNoActionsByDefault() {
        let qr = QRCodeView(content: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        XCTAssertNil(qr.onCopy, "Non-actionable QR views must not promise a Copy action")
        XCTAssertNil(qr.onShare, "Non-actionable QR views must not promise a Share action")
    }

    func testActionableQRViewExposesCopyAndShareClosures() {
        var copied = false
        var shared = false
        let qr = QRCodeView(
            content: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu",
            onCopy: { copied = true },
            onShare: { shared = true }
        )
        qr.onCopy?()
        qr.onShare?()
        XCTAssertTrue(copied)
        XCTAssertTrue(shared)
    }

    @MainActor
    func testPaymentCodeCardLoadingDefaultsOffAndCanIndicateRegeneration() {
        let idle = PaymentCodeCard(content: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", size: 240, onCopy: {}, onShare: {})
        XCTAssertFalse(idle.isLoading)
        let regenerating = PaymentCodeCard(
            content: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu",
            size: 240,
            isLoading: true,
            onCopy: {},
            onShare: {}
        )
        XCTAssertTrue(regenerating.isLoading)
    }

    func testQRImageRendersAtNativeModuleDimensions() throws {
        XCTAssertNil(QRCodeView.generateQRImage(from: ""))

        let image = try XCTUnwrap(QRCodeView.generateQRImage(from: "bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.0005"))
        let cgImage = try XCTUnwrap(image.cgImage)
        XCTAssertEqual(cgImage.width, cgImage.height)
        XCTAssertGreaterThanOrEqual(cgImage.width, 21)
        XCTAssertLessThan(cgImage.width, 100, "Expected 1 px per QR module without CPU upscaling")
    }
}
