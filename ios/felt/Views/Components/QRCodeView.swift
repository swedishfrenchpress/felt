import SwiftUI
import CoreImage.CIFilterBuiltins

/// Names shared by the QR's long-press menu and its VoiceOver actions, the
/// same options Android's shared QrCard announces to TalkBack.
enum QRContextAccessibility {
    static let copyActionName = "Copy"
    static let shareActionName = "Share"
    static let downloadActionName = "Download QR"
}

/// Shared payment-code presentation. Both the context menu and VoiceOver
/// invoke the same actions; the caller owns the payload.
struct PaymentCodeCard: View {
    let content: String
    let size: CGFloat
    var isLoading = false
    let onCopy: () -> Void
    let onShare: () -> Void
    var onDownload: (() -> Void)? = nil
    /// When the copy reading started, while it runs (`FeltMotion.CopyReading`).
    var readingStart: Date? = nil
    /// How many groups the copied address has: the code is read over the same span.
    var readingGroups = 0
    /// VoiceOver label and hint for the rendered code.
    var qrAccessibilityLabel = "QR code"
    var qrAccessibilityHint = "Contains a scannable Bitcoin address"

    var body: some View {
        QRCodeView(
            content: content,
            onCopy: isLoading ? nil : onCopy,
            onShare: isLoading ? nil : onShare,
            onDownload: isLoading ? nil : onDownload,
            readingStart: readingStart,
            readingGroups: readingGroups,
            qrAccessibilityLabel: qrAccessibilityLabel,
            qrAccessibilityHint: qrAccessibilityHint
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
            .animation(FeltMotion.crossFade, value: isLoading)
            .allowsHitTesting(!isLoading)
            .contextMenu {
                if !isLoading {
                    Button(action: onCopy) { Label("Copy", systemImage: "doc.on.doc") }
                    Button(action: onShare) { Label("Share", systemImage: "square.and.arrow.up") }
                    if let onDownload {
                        Button(action: onDownload) { Label("Download QR", systemImage: "arrow.down.to.line") }
                    }
                }
            }
    }
}

/// A single static QR code: a Bitcoin address, or a `bitcoin:` request,
/// drawn in felt's cells (`QRStyle`).
struct QRCodeView: View {
    private nonisolated(unsafe) static let ciContext = CIContext()

    let content: String
    /// VoiceOver Copy action, mirroring the long-press context menu's Copy.
    /// Leave nil on non-actionable QRs so assistive tech never promises an
    /// unavailable action.
    var onCopy: (() -> Void)? = nil
    /// VoiceOver Share action, mirroring the long-press context menu's Share.
    var onShare: (() -> Void)? = nil
    /// VoiceOver Download QR action, mirroring the long-press context menu's Download QR.
    var onDownload: (() -> Void)? = nil
    /// While the copy reading runs, when it started. The cells move only then.
    var readingStart: Date? = nil
    /// How many groups the copied address has.
    var readingGroups = 0
    var qrAccessibilityLabel = "QR code"
    var qrAccessibilityHint = "Contains a scannable Bitcoin address"

    var body: some View {
        Group {
            if let code = Self.cachedCode(for: content) {
                drawing(code)
                    .accessibilityElement()
                    .accessibilityLabel(qrAccessibilityLabel)
                    .accessibilityHint(qrAccessibilityHint)
                    .accessibilityActions {
                        if let onCopy {
                            Button(QRContextAccessibility.copyActionName, action: onCopy)
                        }
                        if let onShare {
                            Button(QRContextAccessibility.shareActionName, action: onShare)
                        }
                        if let onDownload {
                            Button(QRContextAccessibility.downloadActionName, action: onDownload)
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

    /// The code at rest, or, while the copy reading runs, its cells drawn row
    /// by row, each row shrinking into the vault grid's cell as the reading
    /// passes it and settling back.
    @ViewBuilder
    private func drawing(_ code: QRCode) -> some View {
        if let readingStart {
            TimelineView(.animation) { context in
                let elapsed = context.date.timeIntervalSince(readingStart)
                Canvas { canvas, area in
                    let groups = readingGroups
                    code.draw(in: &canvas, side: min(area.width, area.height)) { row in
                        FeltMotion.CopyReading.rowLift(at: elapsed, row: row, rows: code.count, groups: groups)
                    }
                }
            }
            .aspectRatio(1, contentMode: .fit)
        } else {
            Canvas { canvas, area in
                code.draw(in: &canvas, side: min(area.width, area.height))
            }
            .aspectRatio(1, contentMode: .fit)
        }
    }

    private nonisolated(unsafe) static let codeCache: NSCache<NSString, QRCode> = {
        let cache = NSCache<NSString, QRCode>()
        cache.countLimit = 32
        return cache
    }()

    private nonisolated static func cachedCode(for string: String) -> QRCode? {
        guard !string.isEmpty else { return nil }
        let key = string as NSString
        if let cached = codeCache.object(forKey: key) { return cached }
        guard let image = generateQRImage(from: string), let cgImage = image.cgImage,
              let code = QRCode(cgImage) else { return nil }
        codeCache.setObject(code, forKey: key)
        return code
    }

    /// Rasterizes the QR at one pixel per module, with a one-module border;
    /// `QRCode` reads the modules back from it.
    nonisolated static func generateQRImage(from string: String) -> UIImage? {
        guard !string.isEmpty else { return nil }

        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = QRStyle.correctionLevel

        guard let outputImage = filter.outputImage,
              let cgImage = ciContext.createCGImage(outputImage, from: outputImage.extent) else {
            return nil
        }

        return UIImage(cgImage: cgImage)
    }
}

/// How felt draws a QR code (DESIGN.md §5, "QR cells"): every module a
/// rounded cell, the three finders rounded blocks, and the app icon's f set
/// on the code's own grid in the middle. Each value was checked against
/// Apple Vision, ZXing and ZBar, shrunk, blurred, washed out and tilted,
/// and reads as well as plain squares; change them only with that check.
enum QRStyle {
    /// Q recovers about 15% of the code, enough to cover the f. H would pack
    /// the same address into more, smaller modules, which read worse.
    static let correctionLevel = "Q"
    /// A cell at rest: 85% of the pitch. The vault grid's 62% fails tilted
    /// and small codes; 85% reads like squares.
    static let cellSize = 0.85
    /// Corners at 28% of the side, as the vault grid's cells and the icon's bars.
    static let cornerRatio = 0.28
    /// The finder's hole, its corners a little tighter so the ring stays even.
    static let finderHoleCornerRatio = 0.22
    /// The f's square of cleared modules: the icon's nine-by-nine grid.
    static let markSide = 9
    /// Codes with room for the f: 33 to 41 modules a side (versions 4 to 6).
    /// Smaller codes cannot lose nine by nine modules; from version 7 an
    /// alignment pattern sits in the middle, where the f would go.
    static let markSymbolSizes = 33...41

    /// The f's bars on a seven-by-seven grid, as (row, column) runs, inset one
    /// module in the cleared square: the stem, the hook, its tick, the crossbar.
    static let markBars: [(from: (Int, Int), to: (Int, Int))] = [
        ((0, 2), (6, 2)),
        ((0, 2), (0, 5)),
        ((0, 5), (1, 5)),
        ((2, 1), (2, 3)),
    ]
}

/// A code's modules, read back from its image (one pixel per module, as
/// `QRCodeView.generateQRImage` draws it, the one-module border included),
/// and its drawing in `QRStyle`.
final class QRCode {
    /// Modules along a side, border included.
    let count: Int
    private let dark: [Bool]
    /// The border each side, in modules.
    static let border = 1

    init?(_ image: CGImage) {
        let side = image.width
        guard side > 2, image.height == side else { return nil }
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

    /// Modules along a side of the symbol itself, border left out.
    var symbolSize: Int { count - 2 * Self.border }

    /// Whether the f is drawn: only on codes with room for it.
    var hasMark: Bool { QRStyle.markSymbolSizes.contains(symbolSize) }

    /// Whether a module (in bordered coordinates) belongs to a finder.
    func isFinder(row: Int, column: Int) -> Bool {
        let r = row - Self.border, c = column - Self.border, n = symbolSize
        return (r < 7 && c < 7) || (r < 7 && c >= n - 7) || (r >= n - 7 && c < 7)
    }

    /// The first row and column of the f's cleared square, in bordered coordinates.
    var markOrigin: Int { Self.border + (symbolSize - QRStyle.markSide) / 2 }

    /// Whether a module is cleared for the f.
    func isUnderMark(row: Int, column: Int) -> Bool {
        guard hasMark else { return false }
        let range = markOrigin..<(markOrigin + QRStyle.markSide)
        return range.contains(row) && range.contains(column)
    }

    /// Draws the code into a square of `side`. `lift` is how far each row is
    /// into the copy reading, 0 at rest and 1 at its peak, where a cell is the
    /// vault grid's (`FeltMotion.CopyReading.peakCellSize`). The finders
    /// and the f stay still.
    func draw(in canvas: inout GraphicsContext, side: CGFloat, lift: (Int) -> Double = { _ in 0 }) {
        let pitch = side / CGFloat(count)
        let rest = QRStyle.cellSize
        let peak = FeltMotion.CopyReading.peakCellSize
        var cells = Path()
        for row in 0..<count {
            let size = pitch * (rest + (peak - rest) * lift(row))
            let inset = (pitch - size) / 2
            let corner = size * QRStyle.cornerRatio
            for column in 0..<count where isDark(row: row, column: column)
                && !isFinder(row: row, column: column) && !isUnderMark(row: row, column: column) {
                cells.addRoundedRect(
                    in: CGRect(x: CGFloat(column) * pitch + inset, y: CGFloat(row) * pitch + inset, width: size, height: size),
                    cornerSize: CGSize(width: corner, height: corner)
                )
            }
        }
        canvas.fill(cells, with: .color(.black))
        canvas.fill(finders(pitch: pitch), with: .color(.black), style: FillStyle(eoFill: true))
        if hasMark {
            canvas.fill(mark(pitch: pitch), with: .color(.black))
        }
    }

    /// The three finders: a rounded ring of seven modules around a rounded
    /// block of three, in the same proportions as the square ones.
    private func finders(pitch: CGFloat) -> Path {
        let n = symbolSize, b = Self.border
        var path = Path()
        for (row, column) in [(b, b), (b, b + n - 7), (b + n - 7, b)] {
            let outer = CGRect(x: CGFloat(column) * pitch, y: CGFloat(row) * pitch, width: 7 * pitch, height: 7 * pitch)
            let hole = outer.insetBy(dx: pitch, dy: pitch)
            let block = outer.insetBy(dx: 2 * pitch, dy: 2 * pitch)
            path.addRoundedRect(in: outer, cornerSize: Self.corner(outer.width * QRStyle.cornerRatio))
            path.addRoundedRect(in: hole, cornerSize: Self.corner(hole.width * QRStyle.finderHoleCornerRatio))
            path.addRoundedRect(in: block, cornerSize: Self.corner(block.width * QRStyle.cornerRatio))
        }
        return path
    }

    /// The app icon's f, its bars the cells' weight, centred in the cleared square.
    private func mark(pitch: CGFloat) -> Path {
        let origin = CGFloat(markOrigin + (QRStyle.markSide - 7) / 2)
        let weight = pitch * QRStyle.cellSize
        var path = Path()
        for bar in QRStyle.markBars {
            let x0 = (origin + CGFloat(bar.from.1) + 0.5) * pitch - weight / 2
            let y0 = (origin + CGFloat(bar.from.0) + 0.5) * pitch - weight / 2
            let x1 = (origin + CGFloat(bar.to.1) + 0.5) * pitch + weight / 2
            let y1 = (origin + CGFloat(bar.to.0) + 0.5) * pitch + weight / 2
            path.addRoundedRect(
                in: CGRect(x: x0, y: y0, width: x1 - x0, height: y1 - y0),
                cornerSize: Self.corner(weight * QRStyle.cornerRatio)
            )
        }
        return path
    }

    private static func corner(_ radius: CGFloat) -> CGSize {
        CGSize(width: radius, height: radius)
    }
}

#Preview("QR") {
    QRCodeView(content: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        .frame(width: 250, height: 250)
        .padding()
        .background(Color.white)
        .clipShape(.rect(cornerRadius: 12))
}
