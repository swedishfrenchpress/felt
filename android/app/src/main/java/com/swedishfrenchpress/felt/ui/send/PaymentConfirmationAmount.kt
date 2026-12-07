package com.swedishfrenchpress.felt.ui.send

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.AmountParts
import com.swedishfrenchpress.felt.Core.displayText
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

internal data class PaymentConfirmationAmountPresentation(
    val primary: String,
    val alternate: String?,
    val talkBackDescription: String,
)

internal fun paymentConfirmationAmountPresentation(
    amount: Long,
    preferredPrimary: String,
    showFiat: Boolean,
    btcPrice: Double?,
    currencyCode: String,
    useBitcoinSymbol: Boolean,
    formatter: AmountFormatter = AmountFormatter(),
): PaymentConfirmationAmountPresentation {
    val display = formatter.displayText(
        amountSats = amount,
        preferredPrimary = preferredPrimary,
        showFiat = showFiat,
        btcPrice = btcPrice,
        currencyCode = currencyCode,
        useBitcoinSymbol = useBitcoinSymbol,
    )
    val description = buildString {
        append("Payment amount, ")
        append(display.primary)
        display.secondary?.let {
            append(". Alternate value, ")
            append(it)
        }
    }
    return PaymentConfirmationAmountPresentation(
        primary = display.primary,
        alternate = display.secondary,
        talkBackDescription = description,
    )
}

/**
 * Read-only confirmation hero, at the entry hero's size. The persisted primary
 * unit leads while the conversion remains visible as supporting information;
 * the whole pair is one concise TalkBack stop instead of an iOS-style
 * unit-flip control.
 */
@Composable
internal fun PaymentConfirmationAmount(
    amount: Long,
    preferredPrimary: String,
    showFiat: Boolean,
    btcPrice: Double?,
    currencyCode: String,
    useBitcoinSymbol: Boolean,
    formatter: AmountFormatter,
    modifier: Modifier = Modifier,
) {
    val presentation = paymentConfirmationAmountPresentation(
        amount = amount,
        preferredPrimary = preferredPrimary,
        showFiat = showFiat,
        btcPrice = btcPrice,
        currencyCode = currencyCode,
        useBitcoinSymbol = useBitcoinSymbol,
        formatter = formatter,
    )
    PaymentConfirmationAmount(presentation, modifier = modifier)
}

@Composable
internal fun PaymentConfirmationAmount(
    presentation: PaymentConfirmationAmountPresentation,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = presentation.talkBackDescription
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
    ) {
        // Entry, review and the status face share one hero size, so the
        // amount holds its size from the keypad to completion.
        AmountHero(
            parts = AmountParts.parse(presentation.primary),
            scale = AmountScale.Hero,
            animated = false,
        )
        // The conversion is plain secondary text under the amount, as on iOS.
        presentation.alternate?.let { alternate ->
            // One line, whole: a long conversion shrinks rather than
            // breaking in the middle of its digits.
            val style = MaterialTheme.typography.labelLarge.withMonoDigits()
            Text(
                text = alternate,
                style = style,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                autoSize = style.shrinkingToFit(0.5f),
            )
        }
    }
}
