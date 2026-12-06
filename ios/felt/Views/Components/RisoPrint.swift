import AVFoundation
import CoreImage
import SwiftUI

/// The print behind the settled bloom, in the Tulip look (picked 2026-12-06
/// from the prototypes in dev/tulip: Window, then Print, then Riso). Archive
/// film of tulips as a two-ink halftone, a little out of register: pink and
/// grey in light, white with a trace of pink in dark. Each dot is sized by how
/// light or dark the film is at that spot, and the print fades to nothing at
/// its rim, so it has no edge. One still frame under Reduce Motion, Low Power
/// Mode and UI tests, and the clock stops while the app is in the background.
///
/// The film is not in the repository: `dev/tulip/fetch-footage.sh` copies it
/// into `felt/Resources/TulipFootage/`, which git ignores, until each archive
/// source's rights are confirmed. Without it this draws nothing and the bloom
/// stands alone.
struct RisoPrint: View {
    static let side: CGFloat = 132
    fileprivate static let pitch: CGFloat = 3.4
    fileprivate static let cells = Int((side / pitch).rounded(.up))

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @State private var source: RisoSource?
    @State private var shown = false

    private var dark: Bool { colorScheme == .dark }

    /// The pink tulips in light; the black and white ones in dark.
    private var clip: String { dark ? "tulips-white" : "tulips-pink" }

    private var still: Bool {
        reduceMotion || lowPower || IntegrationTestConfig.shouldDisableAnimations || scenePhase != .active
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30, paused: still || source == nil)) { _ in
            let levels = source?.currentLevels()
            Canvas { context, _ in
                if let levels { Self.draw(levels, in: &context, dark: dark) }
            }
        }
        .frame(width: Self.side, height: Self.side)
        .opacity(shown ? 1 : 0)
        .task(id: "\(clip) \(still)") {
            let made = await RisoSource.make(clip: clip, still: still, cells: Self.cells)
            // A still frame still loading when the film starts must not replace the film.
            guard !Task.isCancelled else { made?.stop(); return }
            source?.stop()
            source = made
            // The print comes in after the bloom has settled into its place.
            withAnimation(reduceMotion ? nil : .easeOut(duration: 0.7)) { shown = source != nil }
        }
        .onDisappear { source?.stop() }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
            lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
        .accessibilityHidden(true)
    }

    /// Two passes of dots: the pink a little off register, then the main ink.
    private static func draw(_ levels: [Float], in context: inout GraphicsContext, dark: Bool) {
        func pass(_ color: Color, dx: CGFloat, dy: CGFloat, gain: CGFloat) {
            var dots = Path()
            for row in 0..<cells {
                for column in 0..<cells {
                    let x = CGFloat(column) * pitch + pitch / 2 + dx
                    let y = CGFloat(row) * pitch + pitch / 2 + dy
                    let level = CGFloat(levels[row * cells + column])
                    // Ink is where the film is dark on a light page, and where it is light on a dark one.
                    let ink = dark ? level : 1 - level
                    let radius = ink.squareRoot() * pitch * 0.5 * gain * fade(x, y)
                    guard radius >= 0.25 else { continue }
                    dots.addEllipse(in: CGRect(x: x - radius, y: y - radius, width: radius * 2, height: radius * 2))
                }
            }
            context.fill(dots, with: .color(color))
        }
        if dark {
            pass(Tulip.petal.opacity(0.35), dx: 0.9, dy: 0.7, gain: 0.9)
            pass(.white.opacity(0.5), dx: 0, dy: 0, gain: 0.85)
        } else {
            pass(Tulip.petal.opacity(0.38), dx: 0.9, dy: 0.7, gain: 1)
            pass(Color(red: 60 / 255, green: 60 / 255, blue: 67 / 255).opacity(0.32), dx: 0, dy: 0, gain: 0.8)
        }
    }

    /// Full ink in the middle, none at the rim: the gentle edge.
    private static func fade(_ x: CGFloat, _ y: CGFloat) -> CGFloat {
        let distance = hypot(x - side / 2, y - side / 2) / (side / 2)
        let t = min(1, max(0, (1 - distance) / 0.62))
        return t * t * (3 - 2 * t)
    }
}

/// The film's brightness, cell by cell, from a looping clip at half speed or
/// from its first frame.
@MainActor
private final class RisoSource {
    private let cells: Int
    private var player: AVPlayer?
    private var output: AVPlayerItemVideoOutput?
    private var loop: NSObjectProtocol?
    private var levels: [Float]?

    private static let context = CIContext(options: [.workingColorSpace: NSNull(), .cacheIntermediates: false])

    private init(cells: Int) { self.cells = cells }

    static func make(clip: String, still: Bool, cells: Int) async -> RisoSource? {
        guard let url = Bundle.main.url(forResource: clip, withExtension: "mp4")
            ?? Bundle.main.url(forResource: clip, withExtension: "mp4", subdirectory: "TulipFootage") else { return nil }
        let source = RisoSource(cells: cells)
        let asset = AVURLAsset(url: url)
        if still {
            let generator = AVAssetImageGenerator(asset: asset)
            generator.appliesPreferredTrackTransform = true
            guard let frame = try? await generator.image(at: .zero).image else { return nil }
            source.levels = levels(of: CIImage(cgImage: frame), cells: cells)
        } else {
            let item = AVPlayerItem(asset: asset)
            let output = AVPlayerItemVideoOutput(pixelBufferAttributes: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA])
            item.add(output)
            let player = AVPlayer(playerItem: item)
            player.isMuted = true
            player.preventsDisplaySleepDuringVideoPlayback = false
            player.actionAtItemEnd = .none
            // Half speed, round and round: the clips are a few seconds long.
            source.loop = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak player] _ in
                player?.seek(to: .zero)
                player?.rate = 0.5
            }
            player.rate = 0.5
            source.player = player
            source.output = output
        }
        return source
    }

    /// The newest frame's levels, or the last ones when no new frame is ready.
    func currentLevels() -> [Float]? {
        if let output {
            let time = output.itemTime(forHostTime: CACurrentMediaTime())
            if output.hasNewPixelBuffer(forItemTime: time),
               let buffer = output.copyPixelBuffer(forItemTime: time, itemTimeForDisplay: nil) {
                levels = Self.levels(of: CIImage(cvPixelBuffer: buffer), cells: cells)
            }
        }
        return levels
    }

    func stop() {
        player?.pause()
        if let loop { NotificationCenter.default.removeObserver(loop) }
        loop = nil
        player = nil
        output = nil
    }

    /// The middle square of `image`, shrunk to one pixel per cell, as brightness from 0 to 1.
    private static func levels(of image: CIImage, cells: Int) -> [Float]? {
        let extent = image.extent
        let side = min(extent.width, extent.height)
        guard side > 0 else { return nil }
        let origin = CGPoint(x: extent.midX - side / 2, y: extent.midY - side / 2)
        let square = image
            .cropped(to: CGRect(origin: origin, size: CGSize(width: side, height: side)))
            .transformed(by: CGAffineTransform(translationX: -origin.x, y: -origin.y))
            .applyingFilter("CILanczosScaleTransform", parameters: [kCIInputScaleKey: CGFloat(cells) / side, kCIInputAspectRatioKey: 1])
        var bytes = [UInt8](repeating: 0, count: cells * cells * 4)
        context.render(square, toBitmap: &bytes, rowBytes: cells * 4,
                       bounds: CGRect(x: 0, y: 0, width: cells, height: cells),
                       format: .RGBA8, colorSpace: CGColorSpaceCreateDeviceRGB())
        return (0..<cells * cells).map { index in
            (0.2126 * Float(bytes[index * 4]) + 0.7152 * Float(bytes[index * 4 + 1]) + 0.0722 * Float(bytes[index * 4 + 2])) / 255
        }
    }
}
