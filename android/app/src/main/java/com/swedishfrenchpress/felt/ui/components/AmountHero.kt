package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.AmountParts
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.AmountUnitScale
import com.swedishfrenchpress.felt.ui.theme.BitcoinSymbol
import com.swedishfrenchpress.felt.ui.theme.CashuFonts
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.asSubordinateUnit
import com.swedishfrenchpress.felt.ui.theme.oneStepDown
import com.swedishfrenchpress.felt.ui.theme.scaledBy
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/**
 * The gap between the numerals and a unit word, as a fraction of the value's
 * size.
 *
 * Carried by `letterSpacing` on a near-zero-size carrier rather than by a space
 * character, so the gap is an exact measurement instead of whatever advance the
 * face happens to give a space — which differs between families and would
 * silently retune itself on a font swap.
 */
private const val UnitGapEm = 0.15f

/**
 * A currency *symbol* is not a unit *word* and does not want the same handling.
 * `sat` is a label and recedes; the `$` in `$18.42` is part of reading the
 * number, and a greyed, half-size `$` reads as a rendering defect. So a symbol
 * keeps full ink and weight, drops only slightly in size, and tucks tight.
 */
private const val SymbolScale = 0.85f

/**
 * The one hero numeral.
 *
 * Owns the value/unit lockup, tabular figures, the line box and the autoscale
 * floor, so that no caller can get any of them individually wrong — which is
 * how the same amount ended up rendering at six different sizes in two
 * different typefaces before this existed.
 *
 * **One `Text`, two styled runs, deliberately.** An outer `Row` of two `Text`s
 * would shrink the value and the unit independently, so the size relationship
 * between them would drift exactly when it matters most — on the long amounts
 * that trigger scaling. Runs inside one string scale together.
 *
 * **An amount is never cut short.** One too long for its line is set smaller,
 * as a whole: the numeral, its symbol or unit, the gap between them, the
 * tracking and the line box all come from one scaled style, so the lockup
 * keeps its proportions at any size. (Shrinking the font alone left a
 * full-size symbol beside small digits, and at a large text size a line
 * taller than the hero's box, which cut the amount off along its bottom.)
 *
 * The reserved height is derived from the resolved line box rather than being a
 * constant: stable within a text size, so a unit swap or a fiat show/hide can
 * never reflow the home canvas, but growing with the text size, so large-text
 * users are not cropped. That pair of properties is the whole reason the old
 * fixed `62.dp` had to go.
 *
 * [rollDigits] rolls the digits that changed instead of cross-fading the whole
 * lockup — the home balance only, matching its iOS `.numericText`.
 */
@Composable
fun AmountHero(
    parts: AmountParts,
    scale: AmountScale,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    animated: Boolean = true,
    rollDigits: Boolean = false,
    accessibilityPrefix: String? = null,
    /** Replaces the spoken amount outright, e.g. "Balance hidden" in private mode. */
    accessibilityLabel: String? = null,
    /** Centred everywhere but Send, where the amount is set on the page's margin. */
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally,
) {
    val leading = alignment == Alignment.Start
    val role = CashuTheme.type.amount(scale)
    val fonts = CashuTheme.fonts
    val unitInk = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth().height(amountHeroHeight(scale)),
        contentAlignment = if (leading) Alignment.CenterStart else Alignment.Center,
    ) {
        val room = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        // The role's own size when the amount fits, otherwise the largest
        // size at which it does.
        val style = remember(parts, role, fonts, room, measurer) {
            fun width(candidate: TextStyle): Int = measurer.measure(
                text = lockup(parts, candidate, fonts, unitInk),
                style = candidate.withMonoDigits(),
                softWrap = false,
                maxLines = 1,
            ).size.width
            if (width(role) <= room) {
                role
            } else {
                // Text does not narrow in step with its size, least of all
                // under the system's large-text curve, so the fit is searched
                // for: the largest size, down to the floor, that fits.
                var fits = AmountHeroMinScale
                var tooWide = 1f
                repeat(FitSteps) {
                    val middle = (fits + tooWide) / 2f
                    if (width(role.scaledBy(middle)) <= room) fits = middle else tooWide = middle
                }
                role.scaledBy(fits)
            }
        }
        AmountText(
            text = parts.value,
            annotated = lockup(parts, style, fonts, unitInk),
            // At its own size the line keeps its own height, from the top
            // of the box reserved for it, and may run past the box's bottom
            // edge. The line the text system makes is a little taller than
            // that box, more so at a large system text size; squeezed into
            // it, the amount lost its bottom edge and a comma read as a full
            // stop. A shrunk amount is shorter than the box and sits centred.
            modifier = if (style === role) {
                Modifier.wrapContentHeight(align = Alignment.Top, unbounded = true)
            } else {
                Modifier
            },
            style = style.copy(textAlign = if (leading) TextAlign.Start else TextAlign.Center),
            color = color,
            animated = animated,
            rollDigits = rollDigits,
            maxLines = 1,
            semanticsLabel = accessibilityLabel
                ?: accessibilityPrefix?.let { "$it: ${parts.spoken}" }
                ?: parts.spoken,
        )
    }
}

/** Halvings of the search for the fitting size: twelve find it to a 4000th. */
private const val FitSteps = 12

/** Where a tab's big amount sits. */
object HeroAmountMetrics {
    /**
     * From the bottom of the tab's top bar ([TabTopBarHeight]) to the top of
     * the amount. The Wallet tab's balance and the Send tab's amount both use
     * it, so the number holds its place when the tab changes.
     */
    val TopInset = 34.dp

    /** The least room kept between a tab's big amount and the screen's edges. */
    val SideInset = 24.dp
}

/**
 * One autoscale floor for every hero, rather than the 0.4/0.5/0.7 spread. Low
 * enough that the largest amount there can be (every bitcoin,
 * 2,099,999,997,690,000 sat) still shows whole, with its unit, at the largest
 * text size on a small phone: an amount is never cut short with an ellipsis.
 */
const val AmountHeroMinScale = 0.15f

/** The height an [AmountHero] occupies, for parents that must pre-reserve it. */
@Composable
fun amountHeroHeight(scale: AmountScale): Dp =
    with(LocalDensity.current) { CashuTheme.type.amount(scale).lineHeight.toDp() }

/**
 * Composes the value and its unit into a single styled string.
 *
 * A unit word is demoted on three independent axes — size, weight and ink — so
 * the digits are unmistakably the subject. At parity the unit occupies roughly a
 * third of the lockup while carrying none of the information.
 */
private fun lockup(parts: AmountParts, style: TextStyle, fonts: CashuFonts, secondary: Color): AnnotatedString {
    val unitStyle = style.asSubordinateUnit()

    // Center the unit beside the digits. Compose applies this shift against
    // the parent font's ascent.
    val unitRise = (1f - AmountUnitScale) * fonts.capHeightRatio / 2f
    val wordSpan = SpanStyle(
        fontSize = AmountUnitScale.em,
        fontWeight = unitStyle.fontWeight,
        color = secondary,
        baselineShift = BaselineShift(unitRise / fonts.ascentRatio),
    )
    val gapSpan = SpanStyle(
        fontSize = 1.sp,
        letterSpacing = (style.fontSize.value * UnitGapEm).sp,
    )
    val symbolSpan = SpanStyle(fontSize = style.fontSize * SymbolScale)
    val bitcoinSymbolSpan = SpanStyle(
        fontSize = style.fontSize,
        fontFamily = BitcoinSymbol,
        fontWeight = style.fontWeight,
    )

    return buildAnnotatedString {
        when (val affix = parts.affix) {
            // A hidden balance steps down one weight. Geist's asterisk carries
            // about 15% more ink than SF's at the same weight, so at the hero's
            // semibold it reads heavier than the iOS mask; at medium it sits
            // within 4% of it.
            is AmountParts.Affix.None -> if (parts.value == AmountFormatter.HiddenDigits) {
                withStyle(SpanStyle(fontWeight = (style.fontWeight ?: FontWeight.Normal).oneStepDown())) {
                    append(parts.value)
                }
            } else {
                append(parts.value)
            }
            is AmountParts.Affix.Prefix -> {
                withStyle(if (affix.symbol == "₿") bitcoinSymbolSpan else symbolSpan) {
                    append(affix.symbol)
                }
                append(parts.value)
            }
            is AmountParts.Affix.Suffix -> {
                append(parts.value)
                withStyle(gapSpan) { append(" ") }
                withStyle(wordSpan) { append(affix.word) }
            }
        }
    }
}
