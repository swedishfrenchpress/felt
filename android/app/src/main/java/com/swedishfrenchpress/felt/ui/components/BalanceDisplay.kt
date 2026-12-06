package com.swedishfrenchpress.felt.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import com.swedishfrenchpress.felt.Core.AmountDisplayText
import com.swedishfrenchpress.felt.Core.HomeBalanceCycle
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/**
 * Status-line height (titleMedium / delta / empty reserve): the line's own
 * height, so it holds one line at every text size.
 */
@Composable
fun balanceHeroStatusHeight(): Dp =
    with(LocalDensity.current) { MaterialTheme.typography.titleMedium.lineHeight.toDp() }

/**
 * The hero column's reserved height: primary line box + micro gap + status.
 *
 * Derived from the resolved type metrics rather than being a constant. It stays
 * fixed for a given text size, so a unit swap or a fiat show/hide still cannot
 * reflow the home canvas — that guarantee is why the reservation exists. But it
 * now grows with the text size, so a large-text user is no longer cropped by a
 * box that was sized for the default.
 */
@Composable
fun balanceHeroHeight(): Dp = amountHeroHeight(AmountScale.Hero) + 4.dp + balanceHeroStatusHeight()

/**
 * How far a status message may shrink to stay on its one line. Far enough
 * that the server notice is whole at the largest text size on a small phone.
 */
private const val StatusMinScale = 0.5f

/** What occupies the status line under the hero number. */
private sealed interface BalanceStatusLine {
    /** Transient "+2,500" received beat (takes over the fiat slot). */
    data class Delta(val text: String) : BalanceStatusLine

    /** A wallet lifecycle message that takes precedence over the regular sub-amount. */
    data class Status(val text: String, val spoken: String?, val testTag: String?) : BalanceStatusLine

    /** The regular fiat/secondary sub-amount. */
    data class Secondary(val text: String) : BalanceStatusLine

    data object None : BalanceStatusLine
}

/**
 * Large hero balance with optional secondary line.
 * The balance and its fiat line roll the digits that changed (iOS
 * `.numericText`); a sats ↔ fiat swap cross-fades. See [RollingAmountText].
 *
 * Primary and status lines use fixed heights so unit swaps / fiat show-hide never
 * reflow the home canvas (iOS MainWalletView parity).
 *
 * @param receivedDelta transient received-delta beat ("+2,500"): while non-null
 *   it takes over the secondary slot with the sanctioned celebration spring
 *   (scale 0.9 + fade in, fade out), then the fiat line fades back. Same slot,
 *   so the swap never reflows the balance.
 * @param statusMessage wallet lifecycle copy, such as runtime preparation or
 *   a server that cannot be reached, shown ahead of the regular secondary
 *   amount. Always one line: the slot's height is fixed, so a message is
 *   drawn a little smaller before it would wrap.
 * @param statusSpoken what TalkBack reads in place of [statusMessage], when
 *   the line is the short form of a longer thought.
 * @param statusTestTag names the status line for UI journeys.
 * @param onPrimaryClick advances the home balance tap cycle. The balance is
 *   tappable whenever this is set, with or without a fiat line, because the
 *   cycle always has private mode to go to.
 * @param primaryClickLabel what that tap does next, for TalkBack.
 * @param hidden private mode: [amount] is already masked, the hero reads
 *   "Balance hidden", and the fiat line stays empty. A delta beat and a
 *   status message still show.
 * @param primaryMaxWidth the widest the amount may run. A longer one shrinks to
 *   fit it (the hero's own auto-size) rather than reaching the screen's edges.
 */
@Composable
fun BalanceDisplay(
    amount: AmountDisplayText,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    receivedDelta: String? = null,
    statusMessage: String? = null,
    statusSpoken: String? = null,
    statusTestTag: String? = null,
    onPrimaryClick: (() -> Unit)? = null,
    primaryClickLabel: String? = null,
    hidden: Boolean = false,
    primaryMaxWidth: Dp = Dp.Unspecified,
) {
    val reduceMotion = rememberReducedMotion()
    val primaryClickModifier = if (onPrimaryClick != null) {
        Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                // The home balance is an informational lockup, not a button.
                // Keep its direct tap affordance quiet so the bounded Material
                // ripple does not draw a rectangular bar around the numeral.
                indication = null,
                role = Role.Button,
                // The hero's own label already names the amount; repeating it
                // here made TalkBack read the balance twice.
                onClickLabel = primaryClickLabel ?: amount.secondary?.let { "Make $it primary" },
                onClick = onPrimaryClick,
            )
            .sizeIn(minHeight = 48.dp)
    } else {
        Modifier
    }
    Column(
        modifier = modifier
            .padding(padding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.micro),
    ) {
        AmountHero(
            parts = amount.primaryParts,
            scale = AmountScale.Hero,
            modifier = Modifier.widthIn(max = primaryMaxWidth).then(primaryClickModifier),
            rollDigits = true,
            accessibilityPrefix = "Balance",
            accessibilityLabel = HomeBalanceCycle.HiddenLabel.takeIf { hidden },
        )
        val statusLine: BalanceStatusLine = when {
            receivedDelta != null -> BalanceStatusLine.Delta(receivedDelta)
            statusMessage != null -> BalanceStatusLine.Status(statusMessage, statusSpoken, statusTestTag)
            !hidden && amount.secondary != null -> BalanceStatusLine.Secondary(amount.secondary)
            else -> BalanceStatusLine.None
        }
        Box(
            modifier = Modifier.height(balanceHeroStatusHeight()),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = statusLine,
                transitionSpec = {
                    if (initialState is BalanceStatusLine.Secondary && targetState is BalanceStatusLine.Secondary) {
                        // Same slot, new value: the line rolls its own digits.
                        // No size transform either — it would clip the digits
                        // leaving a narrower amount mid-roll.
                        return@AnimatedContent (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    }
                    // Celebration spring only when the delta beat lands; everything
                    // else (fiat return, plain show/hide) is a quiet cross-fade.
                    // Reduce-motion collapses the beat to the same cross-fade.
                    val enter = if (targetState is BalanceStatusLine.Delta && !reduceMotion) {
                        fadeIn(quietSpec()) + scaleIn(
                            animationSpec = spring(
                                dampingRatio = 0.7f,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            initialScale = 0.9f,
                        )
                    } else {
                        fadeIn(quietSpec())
                    }
                    // The lines trade places where they stand: the slot takes
                    // the new line's size at once and both stay centred, so
                    // a wider line never slides in from the side.
                    enter.togetherWith(fadeOut(quietSpec()))
                        .using(SizeTransform(clip = false) { _, _ -> snap() })
                },
                contentAlignment = Alignment.Center,
                // Every fiat value shares one slot, so a new value reaches the
                // same rolling text instead of fading in a fresh one.
                contentKey = { line -> if (line is BalanceStatusLine.Secondary) BalanceStatusLine.Secondary::class else line },
                label = "balance-status-line",
            ) { line ->
                when (line) {
                    is BalanceStatusLine.Delta ->
                        // Quiet monochrome beat — no green, no checkmark, no bounce:
                        // the rolling balance above is the primary signal.
                        Text(
                            text = AnnotatedString(line.text).withLoweredHiddenDigits(CashuTheme.fonts),
                            style = MaterialTheme.typography.titleMedium
                                .withMonoDigits()
                                .copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    is BalanceStatusLine.Status -> {
                        val style = MaterialTheme.typography.titleMedium
                        Text(
                            text = line.text,
                            style = style,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            // One line, kept off the screen's edges: the
                            // slot's height is fixed, so a long message is
                            // drawn smaller instead of wrapping.
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            autoSize = style.shrinkingToFit(StatusMinScale),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = HeroAmountMetrics.SideInset)
                                // Only the width decides its size: measured
                                // against the slot's exact height, a line
                                // that fits was shrunk all the same.
                                .wrapContentHeight(unbounded = true)
                                .then(line.testTag?.let { Modifier.testTag(it) } ?: Modifier)
                                .semantics {
                                    liveRegion = LiveRegionMode.Polite
                                    line.spoken?.let { contentDescription = it }
                                },
                        )
                    }
                    is BalanceStatusLine.Secondary ->
                        AmountText(
                            text = line.text,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            rollDigits = true,
                        )
                    BalanceStatusLine.None ->
                        // Keep the slot — invisible stand-in so height never collapses.
                        Text(
                            text = "\u00A0",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.Transparent,
                        )
                }
            }
        }
    }
}
