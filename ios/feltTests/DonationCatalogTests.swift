import CoreImage
import SwiftUI
import XCTest
@testable import felt

final class DonationCatalogTests: XCTestCase {

    func testAllCoinsAndBitcoinWaysResolveToExpectedAddressesAndPayloads() {
        XCTAssertEqual(DonationCoin.allCases, [.bitcoin, .monero, .ethereum, .solana])
        XCTAssertEqual(BitcoinDonationWay.allCases, [.onChain, .lightning, .silentPayment])

        let chain = DonationCatalog.option(for: .bitcoin, bitcoinWay: .onChain)
        XCTAssertEqual(chain.name, "Bitcoin on-chain")
        XCTAssertEqual(chain.address, "bc1q7zvstewkcwq253kfg2ku90rzzftfzr2pdrscmv")
        XCTAssertEqual(chain.qrPayload, "BITCOIN:BC1Q7ZVSTEWKCWQ253KFG2KU90RZZFTFZR2PDRSCMV")
        XCTAssertFalse(chain.isPlainAddress)
        XCTAssertEqual(chain.copyButtonTitle, "Copy address")

        let ln = DonationCatalog.option(for: .bitcoin, bitcoinWay: .lightning)
        XCTAssertEqual(ln.name, "Lightning")
        XCTAssertEqual(ln.address, "erik@primal.net")
        XCTAssertEqual(
            ln.qrPayload,
            "LIGHTNING:LNURL1DP68GURN8GHJ7URJD9KKZMPWDEJHGTEWWAJKCMPDDDHX7AMW9AKXUATJD3CZ7ETJD94S7LEKTW"
        )
        XCTAssertTrue(ln.isPlainAddress)
        XCTAssertEqual(ln.copyButtonTitle, "Copy Lightning address")

        let sp = DonationCatalog.option(for: .bitcoin, bitcoinWay: .silentPayment)
        XCTAssertEqual(sp.name, "Silent payment")
        XCTAssertEqual(
            sp.address,
            "sp1qqgede3axzgp2euylwvyv0mg0nwn892lya8g5s5pzhsxpeffez4hqvqugct8504pymcdman5cx3jv8v0lw2y59tqd0mzgf0sqf630plcvrc59ndap"
        )
        XCTAssertEqual(sp.qrPayload, sp.address)
        XCTAssertFalse(sp.isPlainAddress)

        let xmr = DonationCatalog.option(for: .monero, bitcoinWay: .onChain)
        XCTAssertEqual(xmr.name, "Monero")
        XCTAssertEqual(
            xmr.address,
            "8BE2NgxmUJBCwJ93tWCuRSRgRvLPLtRPE7GxszdeY8gSMM5c6ydUysE4bTbb5gNYcgAZKgqhdW6qH7XUPqQCZJL95uaMB39"
        )
        XCTAssertEqual(xmr.qrPayload, "monero:\(xmr.address)")

        let eth = DonationCatalog.option(for: .ethereum, bitcoinWay: .onChain)
        XCTAssertEqual(eth.name, "Ethereum")
        XCTAssertEqual(eth.address, "0xC2351579069dc05891184881293ba2FE004d61EC")
        XCTAssertEqual(eth.qrPayload, "ethereum:\(eth.address)")

        let sol = DonationCatalog.option(for: .solana, bitcoinWay: .onChain)
        XCTAssertEqual(sol.name, "Solana")
        XCTAssertEqual(sol.address, "GXboDukz2N1asuLP63aYRm2Za3eUgAjV1Ucge7fVVNek")
        XCTAssertEqual(sol.qrPayload, "solana:\(sol.address)")
    }

    func testCopyAndStripeLinkMatchDonatePage() {
        XCTAssertEqual(DonationCatalog.headline, "Keep felt free.")
        XCTAssertEqual(
            DonationCatalog.lede,
            "felt is open source, with no sponsors and no ads. If it’s been useful to you, a donation helps keep it that way."
        )
        XCTAssertEqual(DonationCatalog.fiatURL.absoluteString, "https://buy.stripe.com/aFa9AU4MK767aTm3Ey0Jq00")
        XCTAssertEqual(DonationCatalog.longestAddress, DonationCatalog.silentPayment.address)

        for text in [DonationCatalog.headline, DonationCatalog.lede, DonationCatalog.fiatLinkTitle, DonationCatalog.thanks] {
            XCTAssertFalse(text.contains("·"))
            XCTAssertFalse(text.contains("•"))
        }
    }

    @MainActor
    func testEveryDonationQRCodeScansCleanly() throws {
        let detector = try XCTUnwrap(CIDetector(
            ofType: CIDetectorTypeQRCode,
            context: nil,
            options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]
        ))

        for option in DonationCatalog.allOptions {
            let view = QRCodeView(content: option.qrPayload)
                .frame(width: 240, height: 240)
                .padding(16)
                .background(Color.white)
            let renderer = ImageRenderer(content: view)
            renderer.scale = 2
            let image = try XCTUnwrap(renderer.cgImage, "Failed to render QR for \(option.name)")
            let found = detector
                .features(in: CIImage(cgImage: image))
                .compactMap { ($0 as? CIQRCodeFeature)?.messageString }
            XCTAssertEqual(found, [option.qrPayload], "Decoded QR mismatch for \(option.name)")
        }
    }

    @MainActor
    func testExportedPNGsAreSquareAndScanCleanly() throws {
        let detector = try XCTUnwrap(CIDetector(
            ofType: CIDetectorTypeQRCode,
            context: nil,
            options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]
        ))

        for option in DonationCatalog.allOptions {
            let data = try XCTUnwrap(DonationQRCodeExporter.renderPNGData(for: option.qrPayload))
            XCTAssertFalse(data.isEmpty)
            let image = try XCTUnwrap(UIImage(data: data)?.cgImage)
            XCTAssertEqual(image.width, Int(DonationQRCodeExporter.exportPixelSize))
            XCTAssertEqual(image.height, Int(DonationQRCodeExporter.exportPixelSize))
            let found = detector
                .features(in: CIImage(cgImage: image))
                .compactMap { ($0 as? CIQRCodeFeature)?.messageString }
            XCTAssertEqual(found, [option.qrPayload], "Decoded exported PNG mismatch for \(option.name)")
        }
    }
}
