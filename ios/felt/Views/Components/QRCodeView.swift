import SwiftUI
import CoreImage.CIFilterBuiltins

/// Names shared by the QR's long-press menu and its VoiceOver actions, the
/// same options Android's shared QrCard announces to TalkBack.
enum QRContextAccessibility {
    static let copyActionName = "Copy"
    static let shareActionName = "Share"
}

/// Shared payment-code presentation. Both the context menu and VoiceOver
/// invoke the same actions; the caller owns the payload.
struct PaymentCodeCard: View {
    let content: String
    let size: CGFloat
    var isLoading = false
    let onCopy: () -> Void
    let onShare: () -> Void

    var body: some View {
        QRCodeView(content: content, onCopy: isLoading ? nil : onCopy, onShare: isLoading ? nil : onShare)
            .opacity(isLoading ? 0.25 : 1)
            .accessibilityHidden(isLoading)
            .frame(width: size, height: size)
            .padding(16)
            .background(Color.white, in: RoundedRectangle(cornerRadius: 20))
            .overlay {
                if isLoading {
                    ProgressView()
                        .controlSize(.large)
                        .tint(.black)
                        .accessibilityLabel("Updating QR code")
                }
            }
            .animation(CashuMotion.crossFade, value: isLoading)
            .allowsHitTesting(!isLoading)
            .contextMenu {
                if !isLoading {
                    Button(action: onCopy) { Label("Copy", systemImage: "doc.on.doc") }
                    Button(action: onShare) { Label("Share", systemImage: "square.and.arrow.up") }
                }
            }
    }
}

/// A single static QR code: a Bitcoin address, or a `bitcoin:` request.
struct QRCodeView: View {
    private nonisolated(unsafe) static let ciContext = CIContext()
    private nonisolated(unsafe) static let imageCache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 32
        return cache
    }()

    let content: String
    /// VoiceOver Copy action, mirroring the long-press context menu's Copy.
    /// Leave nil on non-actionable QRs so assistive tech never promises an
    /// unavailable action.
    var onCopy: (() -> Void)? = nil
    /// VoiceOver Share action, mirroring the long-press context menu's Share.
    var onShare: (() -> Void)? = nil

    var body: some View {
        Group {
            // The image is cached per source string: a fresh UIImage on every
            // body pass would cross-dissolve with the last one inside an
            // animated update and grey the modules for a frame.
            if let image = Self.cachedQRImage(for: content) {
                Image(uiImage: image)
                    .interpolation(.none)
                    .resizable()
                    .scaledToFit()
                    .accessibilityLabel("QR code")
                    .accessibilityHint("Contains a scannable Bitcoin address")
                    .accessibilityActions {
                        if let onCopy {
                            Button(QRContextAccessibility.copyActionName, action: onCopy)
                        }
                        if let onShare {
                            Button(QRContextAccessibility.shareActionName, action: onShare)
                        }
                    }
            } else {
                Rectangle()
                    .fill(.tertiary)
                    .overlay(
                        Image(systemName: "qrcode")
                            .font(.title)
                            .foregroundStyle(.secondary)
                    )
                    .accessibilityLabel("QR code loading")
            }
        }
    }

    private nonisolated static func cachedQRImage(for string: String) -> UIImage? {
        guard !string.isEmpty else { return nil }
        let key = string as NSString
        if let cached = imageCache.object(forKey: key) {
            return cached
        }
        guard let image = generateQRImage(from: string) else { return nil }
        imageCache.setObject(image, forKey: key)
        return image
    }

    /// Rasterizes the QR at native 1 px per module; `Image.interpolation(.none)`
    /// scales modules crisply on the GPU without allocating a multi-megapixel bitmap.
    nonisolated static func generateQRImage(from string: String) -> UIImage? {
        guard !string.isEmpty else { return nil }

        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = "M"

        guard let outputImage = filter.outputImage,
              let cgImage = ciContext.createCGImage(outputImage, from: outputImage.extent) else {
            return nil
        }

        return UIImage(cgImage: cgImage)
    }
}

#Preview("QR") {
    QRCodeView(content: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        .frame(width: 250, height: 250)
        .padding()
        .background(Color.white)
        .clipShape(.rect(cornerRadius: 12))
}
