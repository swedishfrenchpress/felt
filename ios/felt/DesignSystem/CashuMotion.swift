import SwiftUI

/// The app's motion values in one place. The rules behind them live in
/// docs/product/DESIGN.md §6; Android's twin is `ui/theme/Motion.kt`.
///
/// A name here is a role, not a number: reach for the role that matches what
/// is happening on screen, and retune the role rather than a call site. Values
/// used in a single place stay where they are used.
enum CashuMotion {
    // MARK: Press (DESIGN.md §6, animation 4)

    /// Fast on touch-down, slower on release.
    static func press(isPressed: Bool) -> Animation {
        .snappy(duration: isPressed ? 0.09 : 0.18)
    }

    // MARK: State changes

    /// A control or line changing state in place: a flip, a toggle, a hint
    /// arriving under a field. The default for anything tapped often.
    static let flip: Animation = .snappy(duration: 0.25)

    /// A block arriving or leaving at an unhurried half second: an error line,
    /// the error banner, a restore row changing phase. Prefer `flip` for
    /// anything the user triggers repeatedly.
    static let settle: Animation = .snappy

    // MARK: Entrances and reflows

    /// A face, row or block arriving, or content reflowing around it.
    static let reflow: Animation = .smooth(duration: 0.3)

    // MARK: Cross-fades

    /// Two faces of one thing trading places by opacity.
    static let crossFade: Animation = .easeInOut(duration: 0.2)

    /// An onboarding or restore step giving way to the next.
    static let stepSwap: Animation = .easeInOut(duration: 0.28)

    /// What a moving change collapses to under Reduce Motion.
    static let reducedFade: Animation = .easeOut(duration: 0.2)

    // MARK: Numbers

    /// A money value rolling to a new value. Half a second, because the roll is
    /// the signal that money moved (DESIGN.md, "Received delta beat").
    static let valueRoll: Animation = .snappy

    // MARK: Blocks (DESIGN.md §6, animation 9)

    /// Blocks moving along the confirmation strip, arriving and leaving.
    static let blockSlide: Animation = .smooth(duration: 0.6)
    /// How much later each block along the strip starts than the one before.
    static let blockCascade: Double = 0.045
    /// A waiting payment's block filling as time passes. Linear: it is a clock.
    static func blockFill(seconds: Double) -> Animation { .linear(duration: seconds) }
    /// The last of the fill before the block turns: quick, then the turn. A
    /// strong ease-out: the built-in curve is too weak to read as a fill.
    static let blockTopUp: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.3)
    /// The next block turning into a mined one once it is found: the mined
    /// block comes in over the fill while it tops up.
    static let blockTurn: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.24)
    /// How long the found block takes in its place before the chain moves.
    static let blockFoundHold: Double = 0.3
    /// The block settling after it turns, from a little larger.
    static let blockSettle: Animation = .smooth(duration: 0.55)
    /// The strip giving way to the settled block or the vault's guarding grid.
    static let blockScene: Animation = .smooth(duration: 0.5)

    // MARK: Sections that open

    /// A section opening or folding in place, its content fading in as it grows.
    static let disclosure: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.26)

    // MARK: Espresso's check (DESIGN.md, "Espresso's check")

    /// The section taking or losing Espresso's cream tint as it opens or folds.
    static let espressoTint: Animation = .easeOut(duration: 0.3)
    /// Espresso's glow brightening or dimming as the section opens or folds.
    static let espressoGlowFade: Animation = .easeOut(duration: 0.42)
    /// The glow growing from 0.9 and turning upright as the section opens.
    static let espressoGlowBloom: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.7)
    /// The glow's slow turn while it is on screen: once every 140 seconds.
    static let espressoGlowTurn: Animation = .linear(duration: 140).repeatForever(autoreverses: false)

    // MARK: One of a kind

    /// The single bounce in the app: a payment landing.
    static let celebration: Animation = .spring(response: 0.5, dampingFraction: 0.7)

    /// The confirmation toast sliding in, and fading out.
    static let toastEnter: Animation = .spring(response: 0.38, dampingFraction: 0.9)
    static let toastExit: Animation = .easeOut(duration: 0.14)
}
