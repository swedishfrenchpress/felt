import SwiftUI

/// Subtle press feedback — scales to 0.97 on touch-down, springs back on release.
/// Asymmetric timing (faster compress than release) keeps the touch feeling immediate
/// while the release stays organic. No color or shadow change — the surface just
/// acknowledges the press. Under Reduce Motion it dims instead of shrinking,
/// so the press is still answered without movement.
struct PressableButtonStyle: ButtonStyle {
    var enabled: Bool = true
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let pressed = enabled && configuration.isPressed
        configuration.label
            .scaleEffect(!reduceMotion && pressed ? 0.97 : 1.0)
            .opacity(reduceMotion && pressed ? 0.85 : 1)
            .animation(
                reduceMotion
                    ? nil
                    : FeltMotion.press(isPressed: pressed),
                value: pressed
            )
    }
}
