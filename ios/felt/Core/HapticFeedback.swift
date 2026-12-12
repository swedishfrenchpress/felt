import CoreHaptics
import UIKit

/// Centralized haptic feedback utility following Apple HIG.
/// Reuses prepared static feedback generators on the main actor to avoid
/// allocating a fresh generator on every tap or keystroke.
@MainActor
enum HapticFeedback {
    private static let lightImpact = preparedImpactGenerator(.light)
    private static let mediumImpact = preparedImpactGenerator(.medium)
    private static let heavyImpact = preparedImpactGenerator(.heavy)
    private static let softImpact = preparedImpactGenerator(.soft)
    private static let rigidImpact = preparedImpactGenerator(.rigid)

    private static let notificationGenerator: UINotificationFeedbackGenerator = {
        let generator = UINotificationFeedbackGenerator()
        generator.prepare()
        return generator
    }()

    private static let selectionGenerator: UISelectionFeedbackGenerator = {
        let generator = UISelectionFeedbackGenerator()
        generator.prepare()
        return generator
    }()

    private static func preparedImpactGenerator(
        _ style: UIImpactFeedbackGenerator.FeedbackStyle
    ) -> UIImpactFeedbackGenerator {
        let generator = UIImpactFeedbackGenerator(style: style)
        generator.prepare()
        return generator
    }

    /// Light impact — for UI selections, toggles
    static func impact(_ style: UIImpactFeedbackGenerator.FeedbackStyle = .medium) {
        let generator: UIImpactFeedbackGenerator
        switch style {
        case .light:
            generator = lightImpact
        case .medium:
            generator = mediumImpact
        case .heavy:
            generator = heavyImpact
        case .soft:
            generator = softImpact
        case .rigid:
            generator = rigidImpact
        @unknown default:
            generator = UIImpactFeedbackGenerator(style: style)
        }
        generator.impactOccurred()
        generator.prepare()
    }

    /// Notification feedback — for success, error, warning outcomes
    static func notification(_ type: UINotificationFeedbackGenerator.FeedbackType) {
        notificationGenerator.notificationOccurred(type)
        notificationGenerator.prepare()
    }

    /// Selection changed — for picker/selection changes
    static func selection() {
        selectionGenerator.selectionChanged()
        selectionGenerator.prepare()
    }

    // MARK: Copy reading

    /// The engine for the copy reading's ticks, started when first needed. It
    /// shuts itself down when idle and starts again for the next pattern.
    private static var engine: CHHapticEngine?
    private static let supportsCoreHaptics = CHHapticEngine.capabilitiesForHardware().supportsHaptics

    /// Makes and starts the engine ahead of a copy, off the main thread, so
    /// the first reading's ticks start with it.
    static func prepareCopyReading() {
        guard supportsCoreHaptics, let engine = try? readyEngine() else { return }
        engine.start { _ in }
    }

    /// A single crisp transient tick whose intensity scales with hold progress
    /// (used by the vault disclaimer's Spark Field hold button). Starts the
    /// engine synchronously (no-op once warmed on press-down) so rapid late
    /// ticks fire without async callback jitter. Falls back to `selection()`.
    static func sparkTick(intensity: Float) {
        guard supportsCoreHaptics else {
            selection()
            return
        }
        let clamped = min(max(intensity, 0.2), 1.0)
        let event = CHHapticEvent(
            eventType: .hapticTransient,
            parameters: [
                CHHapticEventParameter(parameterID: .hapticIntensity, value: clamped),
                CHHapticEventParameter(parameterID: .hapticSharpness, value: 0.85),
            ],
            relativeTime: 0
        )
        do {
            let engine = try readyEngine()
            try engine.start()
            let player = try engine.makePlayer(with: CHHapticPattern(events: [event], parameters: []))
            try player.start(atTime: CHHapticTimeImmediate)
        } catch {
            selection()
        }
    }

    /// The copy reading's ratchet (`FeltMotion.CopyReading`): a faint tick for
    /// each group of the address as it lights, the last one a little firmer.
    /// Without Core Haptics it falls back to one light impact.
    static func copyReading(groups: Int) {
        let times = FeltMotion.CopyReading.tickTimes(groups: groups)
        guard !times.isEmpty else { return }
        guard supportsCoreHaptics else {
            impact(.light)
            return
        }
        let events = times.enumerated().map { index, time in
            let isLast = index == times.count - 1
            return CHHapticEvent(
                eventType: .hapticTransient,
                parameters: [
                    CHHapticEventParameter(
                        parameterID: .hapticIntensity,
                        value: isLast ? FeltMotion.CopyReading.lastTickIntensity : FeltMotion.CopyReading.tickIntensity
                    ),
                    CHHapticEventParameter(
                        parameterID: .hapticSharpness,
                        value: FeltMotion.CopyReading.tickSharpness
                    ),
                ],
                relativeTime: time
            )
        }
        do {
            let engine = try readyEngine()
            let player = try engine.makePlayer(with: CHHapticPattern(events: events, parameters: []))
            // The engine may have shut itself down while idle. Starting it
            // again without waiting keeps the tap's frame on time; the ticks
            // play as soon as it runs.
            engine.start { error in
                guard error == nil else { return }
                try? player.start(atTime: CHHapticTimeImmediate)
            }
        } catch {
            impact(.light)
        }
    }

    private static func readyEngine() throws -> CHHapticEngine {
        if let engine { return engine }
        let engine = try CHHapticEngine()
        engine.playsHapticsOnly = true
        engine.isAutoShutdownEnabled = true
        // A reset (the haptic server restarting) leaves the engine unusable;
        // the next reading makes a new one.
        engine.resetHandler = {
            Task { @MainActor in HapticFeedback.engine = nil }
        }
        self.engine = engine
        return engine
    }
}
