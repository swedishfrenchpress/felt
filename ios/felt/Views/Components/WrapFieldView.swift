import SwiftUI

/// The quiet field behind onboarding: soft ribbons in the colours of the
/// roses in felt's icon, drifting up from the bottom of the screen under a
/// little film grain. Drawn by `Shaders/WrapField.metal`.
///
/// It is a background, never a subject: `strength` keeps it close to the page
/// colour, and the owner fades it out towards the title with a mask.
struct WrapFieldView: View {
    /// Freezes the field at a chosen moment, for screenshots and tests.
    var staticTime: Double? = nil
    /// False while the owner is not showing the field; the clock stops.
    var active: Bool = true
    /// How far the field stands out from the page, 0 to 1.
    var strength: Double = WrapFieldView.backgroundStrength

    /// The strength for a field sitting behind text and buttons: present,
    /// never prominent. Debug builds can try another with `FIELD_STRENGTH`.
    static let backgroundStrength: Double = {
        #if DEBUG
        if let override = ProcessInfo.processInfo.environment["FIELD_STRENGTH"].flatMap(Double.init) {
            return override
        }
        #endif
        return 0.2
    }()

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.displayScale) private var displayScale
    @State private var lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    /// Wall-clock zero. Time always comes from the clock, never from a frame
    /// count, so a pause never rewinds or replays the field.
    @State private var startTime = CACurrentMediaTime()
    /// The moment the clock stopped at, so repaints while it is stopped (a
    /// theme change, a resize) reuse it.
    @State private var frozenTime: Double?

    /// Where the effect's clock starts, a moment the ribbons look settled at.
    private static let timeOffset: Double = 2.71
    private static let framesPerSecond: Double = 30

    /// One still frame under Reduce Motion, Low Power Mode, a fixed time and
    /// UI tests (a clock that never stops keeps the app from ever going idle,
    /// which every test tap waits for); stopped while the app is in the
    /// background or the owner is not showing the field.
    private var clockRuns: Bool {
        staticTime == nil
            && !reduceMotion
            && !lowPower
            && !IntegrationTestConfig.shouldDisableAnimations
            && active
            && scenePhase == .active
    }

    private func currentTime() -> Double {
        CACurrentMediaTime() - startTime + Self.timeOffset
    }

    var body: some View {
        Group {
            if clockRuns {
                TimelineView(.animation(minimumInterval: 1 / Self.framesPerSecond)) { _ in
                    field(time: currentTime())
                }
            } else {
                field(time: staticTime ?? frozenTime ?? Self.timeOffset)
            }
        }
        .onChange(of: clockRuns) { _, runs in
            if runs {
                // Pick up from where the field stood, not from where the wall
                // clock went while it was stopped.
                if let frozenTime { startTime = CACurrentMediaTime() - (frozenTime - Self.timeOffset) }
                frozenTime = nil
            } else {
                frozenTime = currentTime()
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)) { _ in
            lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
        .accessibilityHidden(true)
        .allowsHitTesting(false)
    }

    private func field(time: Double) -> some View {
        GeometryReader { geometry in
            Rectangle()
                .fill(.black)
                .colorEffect(
                    ShaderLibrary.wrapField(
                        .float2(geometry.size),
                        .float(time),
                        .float(strength),
                        .float(Self.grain),
                        .float(displayScale),
                        .float(Self.turn),
                        .float(Self.scale),
                        .floatArray(Self.stops(for: colorScheme))
                    )
                )
        }
    }

    // MARK: - Look

    /// The ribbons come up from the bottom edge, turned a little so they run
    /// on a diagonal.
    private static let turn: Float = 28
    private static let scale: Float = 1.15
    /// The grain is kept quiet: it is there to break up banding in the soft
    /// gradients, not to be seen.
    private static let grain: Float = 0.35

    /// From cold (the page itself) to hot, as sRGB hex and a position.
    private static let darkPalette: [(Double, UInt32)] = [
        (0, 0x000000), (0.25, 0x173326), (0.45, 0x3B6B52), (0.62, 0x8C3A5C), (0.8, 0xD4699A), (1, 0xF7C5DC),
    ]
    private static let lightPalette: [(Double, UInt32)] = [
        (0, 0xFFFFFF), (0.25, 0xFBE6EF), (0.45, 0xF2A9C8), (0.62, 0xD4699A), (0.8, 0x5F8F74), (1, 0x234A38),
    ]

    private static let darkStops = oklabStops(darkPalette)
    private static let lightStops = oklabStops(lightPalette)

    private static func stops(for scheme: ColorScheme) -> [Float] {
        scheme == .dark ? darkStops : lightStops
    }

    /// Four floats a stop for the shader: OKLab L, a, b, then the position.
    /// Colours are blended in OKLab so the run between two of them stays even.
    static func oklabStops(_ palette: [(Double, UInt32)]) -> [Float] {
        palette.flatMap { position, hex -> [Float] in
            let lab = oklab(hex: hex)
            return [Float(lab.0), Float(lab.1), Float(lab.2), Float(position)]
        }
    }

    static func oklab(hex: UInt32) -> (Double, Double, Double) {
        func linear(_ channel: UInt32) -> Double {
            let c = Double(channel) / 255
            return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
        }
        let r = linear((hex >> 16) & 0xFF), g = linear((hex >> 8) & 0xFF), b = linear(hex & 0xFF)
        let l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        let m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        let s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return (
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        )
    }
}
