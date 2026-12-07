import SwiftUI

/// Subtle press feedback — scales to 0.97 on touch-down, springs back on release.
/// Asymmetric timing (faster compress than release) keeps the touch feeling immediate
/// while the release stays organic. No color or shadow change — the surface just
/// acknowledges the press. Under Reduce Motion it dims instead of shrinking,
/// so the press is still answered without movement.
struct PressableButtonStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(!reduceMotion && configuration.isPressed ? 0.97 : 1.0)
            .opacity(reduceMotion && configuration.isPressed ? 0.85 : 1)
            .animation(
                reduceMotion
                    ? nil
                    : CashuMotion.press(isPressed: configuration.isPressed),
                value: configuration.isPressed
            )
    }
}
