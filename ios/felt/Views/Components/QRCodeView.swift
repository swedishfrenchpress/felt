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
    /// When the copy reading started, while it runs (`CashuMotion.CopyReading`).
    var readingStart: Date? = nil
    /// How many groups the copied address has: the code is read over the same span.
    var readingGroups = 0

    var body: some View {
        QRCodeView(
            content: content,
            onCopy: isLoading ? nil : onCopy,
            onShare: isLoading ? nil : onShare,
            readingStart: readingStart,
            readingGroups: readingGroups
        )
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
    /// While the copy reading runs, when it started. The code is drawn module
    /// by module only then; at rest it is the plain image.
    var readingStart: Date? = nil
    /// How many groups the copied address has.
    var readingGroups = 0

    var body: some View {
        Group {
            // The image is cached per source string: a fresh UIImage on every
            // body pass would cross-dissolve with the last one inside an
            // animated update and grey the modules for a frame.
            if let image = Self.cachedQRImage(for: content) {
                code(image)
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
        .task(id: content) {
            // Read the modules ahead of a copy, so the reading's first frame
            // does not wait on them.
            guard onCopy != nil, let image = Self.cachedQRImage(for: content) else { return }
            _ = Self.cachedModules(for: content, image: image)
        }
    }

    /// The code: the cached image at rest, or, while the copy reading runs, its
    /// modules drawn one by one, each row opening into the vault grid's rounded
    /// cells as the reading passes it and settling back to a square.
    @ViewBuilder
    private func code(_ image: UIImage) -> some View {
        if let readingStart, let modules = Self.cachedModules(for: content, image: image) {
            TimelineView(.animation) { context in
                let elapsed = context.date.timeIntervalSince(readingStart)
                Canvas { canvas, area in
                    Self.draw(modules, in: &canvas, side: min(area.width, area.height), elapsed: elapsed, groups: readingGroups)
                }
            }
            .aspectRatio(1, contentMode: .fit)
        } else {
            Image(uiImage: image)
                .interpolation(.none)
                .resizable()
                .scaledToFit()
        }
    }

    private static func draw(_ modules: QRModules, in canvas: inout GraphicsContext, side: CGFloat, elapsed: TimeInterval, groups: Int) {
        let reading = CashuMotion.CopyReading.self
        let pitch = side / CGFloat(modules.count)
        // Squares at rest overlap by a hair so no seam shows between neighbours.
        let seam = 0.25
        var squares = Path()
        var cells = Path()
        for row in 0..<modules.count {
            let lift = reading.rowLift(at: elapsed, row: row, rows: modules.count, groups: groups)
            for column in 0..<modules.count where modules.isDark(row: row, column: column) {
                let x = CGFloat(column) * pitch
                let y = CGFloat(row) * pitch
                if lift < 0.001 {
                    squares.addRect(CGRect(x: x, y: y, width: pitch, height: pitch).insetBy(dx: -seam, dy: -seam))
                } else {
                    let cell = pitch * (1 - (1 - reading.peakCellSize) * lift)
                    let inset = (pitch - cell) / 2
                    let corner = cell * reading.peakCornerRatio * lift
                    cells.addRoundedRect(
                        in: CGRect(x: x + inset, y: y + inset, width: cell, height: cell),
                        cornerSize: CGSize(width: corner, height: corner)
                    )
                }
            }
        }
        canvas.fill(squares, with: .color(.black))
        canvas.fill(cells, with: .color(.black))
    }

    private nonisolated(unsafe) static let moduleCache: NSCache<NSString, QRModules> = {
        let cache = NSCache<NSString, QRModules>()
        cache.countLimit = 8
        return cache
    }()

    private nonisolated static func cachedModules(for string: String, image: UIImage) -> QRModules? {
        let key = string as NSString
        if let cached = moduleCache.object(forKey: key) { return cached }
        guard let cgImage = image.cgImage, let modules = QRModules(cgImage) else { return nil }
        moduleCache.setObject(modules, forKey: key)
        return modules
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

/// The code's modules, read back from its image: one pixel per module, as
/// `QRCodeView.generateQRImage` draws it, quiet border included.
final class QRModules {
    /// Modules along a side.
    let count: Int
    private let dark: [Bool]

    init?(_ image: CGImage) {
        let side = image.width
        guard side > 0, image.height == side else { return nil }
        var pixels = [UInt8](repeating: 255, count: side * side)
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress, width: side, height: side,
                bitsPerComponent: 8, bytesPerRow: side,
                space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue
            ) else { return false }
            context.interpolationQuality = .none
            context.draw(image, in: CGRect(x: 0, y: 0, width: side, height: side))
            return true
        }
        guard drawn else { return nil }
        count = side
        dark = pixels.map { $0 < 128 }
    }

    func isDark(row: Int, column: Int) -> Bool {
        dark[row * count + column]
    }
}

#Preview("QR") {
    QRCodeView(content: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        .frame(width: 250, height: 250)
        .padding()
        .background(Color.white)
        .clipShape(.rect(cornerRadius: 12))
}
