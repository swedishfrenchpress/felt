import Photos
import SwiftUI
import UIKit

/// Renders a donation QR code in felt's cell style onto an opaque white PNG
/// and saves it to the user's Photos library.
enum DonationQRCodeExporter {
    static let exportPixelSize: CGFloat = 1024
    static let exportPadding: CGFloat = 96

    enum SaveResult: Equatable {
        case saved
        case permissionDenied
        case failed
    }

    @MainActor
    static func renderPNGImage(for payload: String) -> UIImage? {
        guard !payload.isEmpty else { return nil }
        let codeSide = exportPixelSize - 2 * exportPadding
        let view = QRCodeView(content: payload)
            .frame(width: codeSide, height: codeSide)
            .padding(exportPadding)
            .background(Color.white)
        let renderer = ImageRenderer(content: view)
        renderer.scale = 1
        renderer.isOpaque = true
        return renderer.uiImage
    }

    @MainActor
    static func renderPNGData(for payload: String) -> Data? {
        renderPNGImage(for: payload)?.pngData()
    }

    @MainActor
    static func saveToPhotos(option: DonationOption) async -> SaveResult {
        guard let image = renderPNGImage(for: option.qrPayload),
              let pngData = image.pngData(),
              !pngData.isEmpty else {
            return .failed
        }

        // UI tests exercise the full PNG render path without triggering the
        // system Photos permission alert.
        if IntegrationTestConfig.isEnabled {
            return .saved
        }

        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            return .permissionDenied
        }

        do {
            try await PHPhotoLibrary.shared().performChanges {
                let request = PHAssetCreationRequest.forAsset()
                let options = PHAssetResourceCreationOptions()
                options.originalFilename = "felt-donate-\(option.id).png"
                request.addResource(with: .photo, data: pngData, options: options)
            }
            return .saved
        } catch {
            return .failed
        }
    }
}
