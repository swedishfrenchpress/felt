import SwiftUI

/// The app's motion values in one place. The rules behind them live in
/// docs/product/DESIGN.md §6; Android's twin is `ui/theme/Motion.kt`.
///
/// A name here is a role, not a number: reach for the role that matches what
/// is happening on screen, and retune the role rather than a call site. Values
/// used in a single place stay where they are used.
enum FeltMotion {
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
    /// The vault search's grown card giving the screen back: the strong
    /// ease-out, quicker than it grew.
    static let searchGiveBack: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.28)
    /// What's happening on the grown search: the grid and words rise or
    /// settle on screen. A spring, so turning it back mid-way keeps its speed.
    static let nerdRaise: Animation = .smooth(duration: 0.26)
    /// Lead-in before newly mounted search boards fade up, so the mount frame
    /// commits and the grid has started rising (60 ms + 200 ms = 260 ms total).
    static let nerdBoardsLeadIn: Duration = .milliseconds(60)
    /// The two-tier search board and explainer fading up on the strong ease-out.
    /// No baked-in delay so interrupting a close mid-fade retargets immediately.
    static let nerdBoardsIn: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.20)
    /// The search boards and explainer leaving cleanly on the strong ease-out.
    static let nerdOut: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.15)
    /// The switch arriving in the vault search bar once the card has grown.
    static let nerdSwitchIn: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.20).delay(0.10)
    /// A bottom-bar CTA trading places with the next stage's button.
    static let actionSwap: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.18)
    /// The Receive tab's QR square giving way to an incoming payment, and back:
    /// the leaving face clears quickly while the arriving face settles in a beat
    /// later on the strong ease-out curve so the bright QR never collides with
    /// the amount and blocks.
    static let takeoverOut: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.15)
    static let takeoverIn: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.22).delay(0.05)

    /// An onboarding or restore step giving way to the next.
    static let stepSwap: Animation = .easeInOut(duration: 0.28)

    /// What a moving change collapses to under Reduce Motion.
    static let reducedFade: Animation = .easeOut(duration: 0.2)

    /// A sheet row going away as its switch turns off: quick, so it is gone
    /// before the rows below have slid up through it.
    static let rowOut: Animation = .easeOut(duration: 0.12)

    /// A payment landing in a list while it shows: the rows below glide down
    /// and the new row fades in where it sits, under the balance's roll.
    static let arrival: Animation = .smooth(duration: 0.4)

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

    // MARK: The Send tab (DESIGN.md §6, animation 12)

    /// The window's block shrinking into the recipient's mark, the address
    /// coming to sit beside it, and both going back. The strong ease-out: it
    /// follows a read, so it starts at once and settles. The same 0.3 s as
    /// the faces trading places under it (`SharedAxis`), so the page turns on
    /// one clock. Only scale and offset move.
    static let markCarry: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.3)
    /// The page under the mark arriving: the amount, Max and the keypad. The
    /// address crosses where the amount stands on its way up, and is within a
    /// few points of home by 0.14 s; the page waits that long, then fades in
    /// to finish with the carry. Opacity only, so Reduce Motion keeps it.
    static let payFaceIn: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.16).delay(0.14)
    /// The Max capsule filling with ink, or emptying: its fill and its words
    /// trade light for dark. The strong ease-out, so they pass each other
    /// inside the first frame or two. On a spring's soft start the words sat
    /// grey on grey for several frames.
    static let inkFlip: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.2)
    /// A read code's cells searching, then settling into the address's own
    /// code: how long the last cell waits, and how long each takes to settle.
    static let codeSettleSpread: TimeInterval = 0.26
    static let codeSettleCell: TimeInterval = 0.14
    /// How long a read address is held under its code before the page turns:
    /// long enough to be seen read, not long enough to wait on. The keypad
    /// cannot be used until it is over, so it is kept short.
    static let readHold: Duration = .milliseconds(500)

    // MARK: Sections that open

    /// A section opening or folding in place, its content fading in as it grows.
    static let disclosure: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.26)

    // MARK: A move's timeline (DESIGN.md, "A move's timeline")

    /// The timeline arriving under the vault's picture: its room opens as it fades up.
    static let timelineArrival: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.42)
    /// The timeline folding to one line once the move is done, or opening again.
    static let timelineFold: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.38)
    /// A finished step's stretch of rail drawing down to the next step.
    static let railFill: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.34)

    // MARK: Espresso's check (DESIGN.md, "Espresso's check")

    /// The section taking or losing Espresso's cream tint as it opens or folds.
    static let espressoTint: Animation = .easeOut(duration: 0.3)
    /// Espresso's glow brightening or dimming as the section opens, folds, or passes.
    static let espressoGlowFade: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.25)
    /// The glow growing from 0.9 and turning upright as the section opens.
    static let espressoGlowBloom: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: 0.7)
    /// The glow's slow turn while it is on screen: once every 140 seconds.
    static let espressoGlowTurnPeriod: TimeInterval = 140
    /// How often the turning glow is drawn: 20 times a second. At this speed a
    /// frame moves its edge about a quarter of a point, too little to see
    /// stepping, and the blurred mark is not redrawn at the display's full rate.
    static let espressoGlowFrameInterval: TimeInterval = 1.0 / 20

    // MARK: Checked by SHRINCSnet (DESIGN.md, "SHRINCS key figure")

    /// The SHRINCS key figure's path drawing from the signature's leaf up to
    /// its root, its nodes lighting as it reaches them, after the card has
    /// begun to open. Ease-in-out, since the path travels: the root lights as
    /// the draw arrives rather than at the end of a long tail.
    static let shrincsKeyDraw: Animation = .timingCurve(0.77, 0, 0.175, 1, duration: 0.7).delay(0.2)
    /// How long a reading that landed while watched shows its lit step
    /// before the card settles and folds, as Espresso's.
    static let shrincsnetFoldHold: Duration = .seconds(1.6)

    // MARK: Button labels

    /// A button's word giving way to another in place ("Copy" to "Copied"):
    /// the old word blurs out quickly, the new one comes into focus a beat later.
    static let labelOut: Animation = .easeOut(duration: 0.16)
    static let labelIn: Animation = .smooth(duration: 0.26).delay(0.06)

    // MARK: Hold to confirm

    /// How long a press-and-hold confirmation takes to fill completely.
    static let holdDuration: TimeInterval = 1.2
    /// Linear sweep while holding: honest time passing, never eased.
    static func holdFill(remaining: TimeInterval) -> Animation {
        .linear(duration: max(remaining, 0))
    }
    /// Fast snap-back when released before completing: strong ease-out.
    static let holdResetDuration: TimeInterval = 0.2
    static let holdReset: Animation = .timingCurve(0.23, 1, 0.32, 1, duration: holdResetDuration)
    static let holdResetCurve = UnitCurve.bezier(
        startControlPoint: UnitPoint(x: 0.23, y: 1),
        endControlPoint: UnitPoint(x: 0.32, y: 1)
    )
    /// Matches press release (0.18 s) so the button finishes settling at full
    /// scale and ink before the sheet begins dismissing.
    static let holdCompleteSettle: Duration = .milliseconds(180)
    /// Accelerating progress thresholds where Spark Field fires haptic ticks.
    static let holdSparkTicks: [Double] = [0.10, 0.24, 0.38, 0.50, 0.61, 0.71, 0.79, 0.86, 0.92, 0.96]
    /// How long the in-place "Keep holding" hint stays after an accidental tap.
    static let holdHintDisplay: Duration = .milliseconds(1200)

    // MARK: Copy reading

    /// One reading through the Receive tab's code and address when the address
    /// is copied (DESIGN.md §6, "Copy reading"). The code's cells shrink into
    /// the rounded cells of the vault's grid, row by row from the top, while
    /// the address lights group by group; a faint tick plays for each group.
    /// One clock drives the code, the address and the ticks, so they stay in
    /// step. iPhone only for now: Android's Copy still swaps its word.
    enum CopyReading {
        /// How much later each group of the address starts than the one before.
        static let stride: TimeInterval = 0.03
        /// How long one group, or one row of the code, takes to rise and settle.
        static let cellLength: TimeInterval = 0.28
        /// The share of `cellLength` spent rising; the rest settles back.
        static let rise = 0.22
        /// A module at its peak is the vault grid's cell: 58% of its pitch,
        /// with corners at 28% of its side.
        static let peakCellSize = 0.58
        static let peakCornerRatio = 0.28
        /// The ticks: light, and the last one, the end of the address, firmer.
        static let tickIntensity: Float = 0.4
        static let lastTickIntensity: Float = 0.65
        static let tickSharpness: Float = 0.85

        /// Starts fast, so the first cell moves as the first tick lands.
        private static let riseCurve = UnitCurve.bezier(
            startControlPoint: UnitPoint(x: 0.23, y: 1),
            endControlPoint: UnitPoint(x: 0.32, y: 1)
        )
        private static let settleCurve = UnitCurve.easeInOut

        /// From the first group starting to the last one settling.
        static func duration(groups: Int) -> TimeInterval {
            stride * Double(max(groups - 1, 0)) + cellLength
        }

        /// How far a cell is lifted, from 0 at rest to 1 at its peak, given how
        /// far it is through its own `cellLength`.
        static func lift(_ progress: Double) -> Double {
            guard progress > 0, progress < 1 else { return 0 }
            if progress < rise { return riseCurve.value(at: progress / rise) }
            return 1 - settleCurve.value(at: (progress - rise) / (1 - rise))
        }

        /// The lift of one group of the address, `elapsed` into the reading.
        static func groupLift(at elapsed: TimeInterval, group: Int) -> Double {
            lift((elapsed - Double(group) * stride) / cellLength)
        }

        /// The lift of one row of the code. The rows start over the same span
        /// as the groups, top row with the first group and bottom row with the
        /// last, so the code and the address are read together.
        static func rowLift(at elapsed: TimeInterval, row: Int, rows: Int, groups: Int) -> Double {
            let span = stride * Double(max(groups - 1, 0))
            let start = rows > 1 ? Double(row) / Double(rows - 1) * span : 0
            return lift((elapsed - start) / cellLength)
        }

        /// When each tick plays, from the start of the reading: one per group,
        /// as that group starts to light.
        static func tickTimes(groups: Int) -> [TimeInterval] {
            (0..<max(groups, 0)).map { Double($0) * stride }
        }
    }

    // MARK: One of a kind

    /// The single bounce in the app: a payment landing.
    static let celebration: Animation = .spring(response: 0.5, dampingFraction: 0.7)

    /// The confirmation toast sliding in, and fading out.
    static let toastEnter: Animation = .spring(response: 0.38, dampingFraction: 0.9)
    static let toastExit: Animation = .easeOut(duration: 0.14)
}
