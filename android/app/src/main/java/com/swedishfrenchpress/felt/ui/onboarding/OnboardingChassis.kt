package com.swedishfrenchpress.felt.ui.onboarding

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.theme.atSize
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.SecondaryButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.morphBlur
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

// ---------------------------------------------------------------------------
// The fixed bottom action chassis shared by every onboarding step
// (docs/product/onboarding-restyle-brief.md §3).
//
// The chassis pins primary → secondary → tertiary at the bottom of every step
// (titles live at the top of the stage); the stage owns all vertical slack.
// Absent actions
// contribute zero height, so the stack always hugs the bottom edge rather than
// reserving empty slots (design review 2026-08-05, replacing the earlier hidden
// slot templates). Everything therefore grows UPWARD into the stage on a step
// change; the bottom edge is the fixed point.
//
// Motion rule: only the stack's HEIGHT animates, and only on a spring. Nothing
// ever moves laterally and nothing is ever clipped — every AnimatedContent here
// must opt out of Compose's default SizeTransform(clip = true) and out of its
// default Alignment.TopStart, or content pins to the top-left of a box whose
// size is springing while the parent re-centers it, which reads as a button
// sliding in from the left with its sides sheared off.
// ---------------------------------------------------------------------------

// Shared onboarding metrics (iOS parity: headers 28pt, CTA stacks 24pt).
internal val HeaderPadding = 28.dp
internal val CtaPadding = 24.dp
internal val BottomPadding = 24.dp

// Cross-fade mask for a whole-capsule slot swap — wider than the label mask in
// Buttons.kt because there is more of the outgoing object to bridge.
private val SlotMorphBlur = 3.dp
// Matches PrimaryButton's morph and iOS OnboardingChassisView's slotMorph (0.96).
private const val SlotEnterInitialScale = 0.96f

/**
 * Step-layout metrics. Onboarding draws no `TopAppBar`, so these state the
 * top-chrome geometry once instead of letting each step hand-roll it: a bar
 * band holding the back button, with the title on the line below. Every step
 * resolves to the same [TitleTopInset], so the title stays put across the
 * stage swap rather than jumping per screen.
 *
 * Same rule as iOS `OnboardingMetrics`, each platform in its own native
 * measure — the band is M3's 48 dp minimum touch target (what `IconButton`
 * occupies) where iOS uses its 44 pt navigation bar.
 */
internal object OnboardingMetrics {
    /** Margin above the bar band (`spacing.snug`). */
    val BarTopInset = 8.dp

    /**
     * Bar band height: M3's minimum interactive size, which is what an
     * [IconButton] lays out as (40 dp state layer inside a 48 dp target).
     */
    val BarHeight = 48.dp

    /** Band-to-title gap (`spacing.snug`). */
    val TitleGap = 8.dp

    /**
     * Start padding for the back button. The 24 dp icon centers in the 48 dp
     * target, so its glyph lands on the [HeaderPadding] gutter (16 + 12 = 28).
     */
    val BarStartInset = 16.dp

    /**
     * Where the title starts on a step that draws no back button, so it lands
     * on the same line as the steps that do.
     */
    val TitleTopInset = BarTopInset + BarHeight + TitleGap
}

/** felt's standard 28sp semibold title role (matching iOS `.title`). */
@Composable
internal fun onboardingTitleStyle(): TextStyle =
    MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold)

enum class ChassisButtonStyle { Primary, Secondary, Ghost }

/** One action slot in the chassis. Slot position ≠ style: the restore-method
 * chooser hosts a Secondary-styled button in the primary slot, preserving
 * today's hierarchy. */
@Immutable
class ChassisAction(
    val label: String,
    val onClick: () -> Unit,
    val style: ChassisButtonStyle = ChassisButtonStyle.Primary,
    val enabled: Boolean = true,
    val loading: Boolean = false,
    val testTag: String? = null,
    val colors: ButtonColors? = null,
    val holdState: SealHoldState? = null,
)

/** Per-step content for the bottom action chassis.
 *
 * Actions only: every step — welcome included — titles itself at the top of its
 * stage with [OnboardingStepHeader], so the chassis holds nothing but the
 * buttons and they hug the bottom edge. */
@Immutable
class OnboardingChassisModel(
    val primary: ChassisAction? = null,
    val secondary: ChassisAction? = null,
    val tertiary: ChassisAction? = null,
)

@Composable
fun OnboardingChassis(
    model: OnboardingChassisModel,
    modifier: Modifier = Modifier,
    accessory: (@Composable () -> Unit)? = null,
) {
    // Deliberately no background: the onboarding field runs on behind the
    // buttons to the bottom of the screen (WrapField.kt), and an opaque
    // ground here would cut it off at the chassis edge. The scaffold
    // stacks the chassis below the stage, so nothing ever scrolls under it —
    // unlike iOS, whose safe-area-inset chassis needs a conditional ground.
    //
    // Accessory occupancy rides the same fade + size-spring pair as the slots
    // below it: iOS cross-fades the accessory in place while the chassis
    // height animates on the step transaction; a bare `if` here snapped it in
    // and jumped the stack. The snapshot keeps the outgoing accessory visible
    // through its fade-out, mirroring ChassisSlot's.
    val reducedMotion = rememberReducedMotion()
    val accessoryEnterSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val accessoryExitSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val accessorySizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    var accessorySnapshot by remember { mutableStateOf(accessory) }
    if (accessory != null) accessorySnapshot = accessory
    Column(modifier = modifier.fillMaxWidth()) {
        // Indicator slot — resolved as "no indicator" (brief §3): the flow
        // branches into paths of different lengths, so page dots would imply
        // a linear path that doesn't exist. The stage carries the sense of
        // place; the slot stays here for the record.

        AnimatedContent(
            targetState = accessory != null,
            transitionSpec = {
                fadeIn(accessoryEnterSpec)
                    .togetherWith(fadeOut(accessoryExitSpec))
                    .using(
                        if (reducedMotion) null else SizeTransform(clip = false) { _, _ -> accessorySizeSpec },
                    )
            },
            contentAlignment = Alignment.BottomCenter,
            label = "chassis-accessory",
        ) { present ->
            // The snapshot exists only to carry the exit: during the fade-out
            // the incoming `present == false` content must render NOTHING, or
            // the ghost accessory squats in the chassis forever (its height
            // included), squashing the stage above it — the same guard
            // ChassisSlot's settled-empty case needs.
            val shown = if (present) (accessory ?: accessorySnapshot) else null
            if (shown != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = HeaderPadding)
                        .padding(top = FeltTheme.spacing.comfortable),
                ) {
                    shown()
                }
            } else {
                // Zero height, full width: the empty state must contribute no
                // height (see above), but it must keep the slot's width. An
                // empty 0×0 content makes the size spring grow the width from
                // zero too, and with BottomCenter alignment the incoming block
                // is centred in a container narrower than itself — it enters
                // from off-screen left, clipped by the window edge.
                Spacer(Modifier.fillMaxWidth())
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CtaPadding)
                .padding(top = FeltTheme.spacing.comfortable)
                .padding(bottom = BottomPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Per-slot top padding lives inside each slot's visible branch, so
            // absent actions contribute zero height and the stack hugs the
            // bottom (design review 2026-08-05 — no reserved slots).
            ChassisSlot(model.primary, topPadding = 0.dp)
            ChassisSlot(model.secondary, topPadding = FeltTheme.spacing.snug)
            ChassisSlot(model.tertiary, topPadding = FeltTheme.spacing.snug)
        }
    }
}

/**
 * The production onboarding frame: flexible stage over the pinned chassis.
 * Instrumented and screenshot tests compose exactly this, so what they measure
 * is what ships.
 */
@Composable
fun OnboardingScaffold(
    chassis: OnboardingChassisModel,
    modifier: Modifier = Modifier,
    accessory: (@Composable () -> Unit)? = null,
    stage: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            stage()
        }
        OnboardingChassis(model = chassis, accessory = accessory)
    }
}

@Composable
private fun ChassisSlot(action: ChassisAction?, topPadding: Dp) {
    // Occupancy and style changes cross-fade the whole slot in place; label
    // changes within the same style flow through the button's own label
    // cross-fade.
    //
    // An empty slot measures 0×0, so an occupancy change is a real size
    // animation — see the file header. clip = false keeps the button whole while
    // its slot springs open, and BottomCenter anchors it to the stack's fixed
    // bottom edge so it rides up with the stack instead of unwrapping downward
    // from a moving top edge. Reduce Motion drops the size animation entirely
    // (`using(null)`): the stack snaps and only opacity moves.
    val reducedMotion = rememberReducedMotion()
    // transitionSpec is not composable — capture the motion-scheme specs here.
    // The size spring is stated rather than left to Compose's built-in default:
    // this was the one place the chassis ignored MotionScheme.expressive() and
    // drifted off the app's curve identity. Spatial (not effects) because a
    // slot's height is a spatial property — the slight overshoot spatial specs
    // carry is M3 Expressive's signature and is chartered in
    // docs/android/DESIGN-ANDROID.md, which is explicitly off the iOS
    // "no bounce" constraint.
    val slotEnterSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val slotExitSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    // Critically damped so a mid-step CTA arrival lifts Continue cleanly with no overshoot.
    val slotSizeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<IntSize>()
    AnimatedContent(
        targetState = action?.style,
        transitionSpec = {
            val enter = if (reducedMotion) {
                fadeIn(slotEnterSpec)
            } else {
                fadeIn(slotEnterSpec) + scaleIn(
                    animationSpec = slotEnterSpec,
                    initialScale = SlotEnterInitialScale,
                )
            }
            enter
                // Exits subtler than entrances (DESIGN.md §6).
                .togetherWith(fadeOut(slotExitSpec))
                .using(
                    if (reducedMotion) null else SizeTransform(clip = false) { _, _ -> slotSizeSpec },
                )
        },
        contentAlignment = Alignment.BottomCenter,
        label = "chassis-slot",
    ) { style ->
        // Snapshot the action that was live when this content entered, so an
        // emptying or restyled slot fades out showing its own outgoing button
        // rather than snapping empty or to the new label.
        var snapshot by remember { mutableStateOf(action?.takeIf { it.style == style }) }
        if (action != null && action.style == style && action !== snapshot) snapshot = action
        val shown = if (style != null) snapshot else null
        if (style != null && shown != null) {
            // While this content is exiting, `action` no longer matches —
            // neutralize the click (not `enabled`, which would restyle the
            // outgoing button to disabled colors mid-fade) so a tap can't
            // fire a stale step.
            val live = action?.style == style
            val haptics = rememberWalletHaptics()
            val holdState = shown.holdState
            val isHoldActive = holdState != null && !holdState.isSealed
            val isHeldFromButton = holdState?.activeSource == SealHoldSource.Button
            val holdPressScale by animateFloatAsState(
                targetValue = if (isHeldFromButton && !reducedMotion) 0.97f else 1f,
                animationSpec = tween(
                    durationMillis = if (isHeldFromButton) 90 else 160,
                    easing = SealEaseOut,
                ),
                label = "chassis-hold-scale",
            )
            val holdPressAlpha by animateFloatAsState(
                targetValue = if (isHeldFromButton) 0.85f else 1f,
                animationSpec = tween(
                    durationMillis = if (isHeldFromButton) 90 else 160,
                    easing = SealEaseOut,
                ),
                label = "chassis-hold-alpha",
            )
            val onClick = if (live) {
                if (isHoldActive && holdState != null) {
                    // TalkBack / Switch Access double-tap seals directly.
                    { holdState.completeImmediately(haptics) }
                } else {
                    shown.onClick
                }
            } else {
                fun() {}
            }
            val tagModifier = shown.testTag?.let { Modifier.testTag(it) } ?: Modifier
            val primaryColors = shown.colors ?: ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            )
            Box(Modifier.padding(top = topPadding).then(morphBlur(SlotMorphBlur))) {
                when (style) {
                    ChassisButtonStyle.Primary -> Box(
                        modifier = Modifier.graphicsLayer {
                            scaleX = holdPressScale
                            scaleY = holdPressScale
                            alpha = holdPressAlpha
                        },
                    ) {
                        PrimaryButton(
                            text = shown.label,
                            onClick = onClick,
                            modifier = tagModifier,
                            enabled = shown.enabled,
                            loading = shown.loading,
                            colors = primaryColors,
                        )
                        if (live && isHoldActive && holdState != null) {
                            // Frame-0 instant touch-down surface for Hold to Seal; unmounts
                            // immediately on seal so Open Wallet takes the very next tap cleanly.
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .pointerInput(holdState) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            holdState.beginHold(SealHoldSource.Button, haptics)
                                            waitForUpOrCancellation()
                                            holdState.endHold()
                                        }
                                    },
                            )
                        }
                    }
                    ChassisButtonStyle.Secondary -> SecondaryButton(
                        text = shown.label,
                        onClick = onClick,
                        modifier = tagModifier,
                        enabled = shown.enabled,
                    )
                    ChassisButtonStyle.Ghost -> GhostButton(
                        context = TextButtonContext.Screen,
                        text = shown.label,
                        onClick = onClick,
                        modifier = tagModifier,
                        enabled = shown.enabled,
                        animatedLabel = true,
                    )
                }
            }
        } else {
            // Zero height, full width — see the accessory's empty branch: the
            // slot must open vertically only, never from a zero width.
            Spacer(Modifier.fillMaxWidth())
        }
    }
}

// MARK: step chrome ---------------------------------------------------------

/** Top-of-step title + supporting copy — every step, welcome included, so the
 * title sits in the same place from the first screen onward. */
@Composable
fun OnboardingStepHeader(
    title: String,
    subhead: String? = null,
    modifier: Modifier = Modifier,
    centered: Boolean = true,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = HeaderPadding),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
    ) {
        Text(
            text = title,
            style = onboardingTitleStyle(),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
        )
        if (subhead != null) {
            Text(
                text = subhead,
                // iOS `.callout`: 16.
                style = MaterialTheme.typography.bodyLarge.atSize(16.sp, leading = 1.194f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            )
        }
    }
}

/**
 * Bar-band icon colors.
 *
 * These MUST be set explicitly. The onboarding root paints its canvas with
 * `Modifier.background(colorScheme.background)` rather than wrapping in a
 * `Surface`, and only a `Surface` provides `LocalContentColor` — so the
 * ambient value stays at Compose's default of **black**, which is invisible on
 * the dark canvas. Never let a bar-band icon inherit `LocalContentColor` here.
 */
@Composable
private fun barButtonColors() = IconButtonDefaults.iconButtonColors(
    contentColor = MaterialTheme.colorScheme.onSurface,
)

/** M3 back affordance for onboarding — a plain icon button, no top app bar. */
@Composable
fun OnboardingBackButton(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // iOS's chevron in a 44 circle on a quiet surface; flat, never glass.
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (dark) Color(0xFF1C1C1E) else Color(0xFFF4F4F5))
            .border(0.5.dp, (if (dark) Color.White else Color.Black).copy(alpha = 0.08f), CircleShape)
            .clickable(onClickLabel = null, role = Role.Button, onClick = onBack)
            .semantics { contentDescription = "Back" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBackIos,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(18.dp).offset(x = 3.dp),
        )
    }
}
