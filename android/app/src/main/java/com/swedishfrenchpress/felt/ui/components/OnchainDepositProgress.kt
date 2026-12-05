package com.swedishfrenchpress.felt.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.OnchainDepositStatus
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

private val SpinnerSize = 16.dp
private val SpinnerGap = 8.dp

/**
 * An incoming payment's amount with its progress beneath: a spinner hanging
 * left of one quiet word. The Receive tab draws it in the QR code's place.
 */
@Composable
fun OnchainDepositProgress(
    status: OnchainDepositStatus,
    amountLabel: String,
    modifier: Modifier = Modifier,
) {
    val fade = if (rememberReducedMotion()) snap<Float>() else tween<Float>(200)
    val quiet = MaterialTheme.typography.bodyLarge
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.micro),
    ) {
        AmountText(
            text = amountLabel,
            style = CashuTheme.type.amountConfirm.copy(textAlign = TextAlign.Center),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        // The spinner hangs outside the word's box, so the word stays centred
        // under the amount.
        Box(contentAlignment = Alignment.Center) {
            Crossfade(targetState = status.progressLine, animationSpec = fade, label = "deposit-line") {
                Text(it, style = quiet, color = ink, textAlign = TextAlign.Center)
            }
            if (status.showsProgress) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = -(SpinnerSize + SpinnerGap))
                        .size(SpinnerSize),
                    color = ink,
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

/** What a screen reader hears for the block: "10,000 sat, pending". */
fun onchainDepositSpoken(
    status: OnchainDepositStatus,
    useBitcoinSymbol: Boolean,
    formatter: AmountFormatter = AmountFormatter(),
): String = listOf(
    formatter.satsParts(status.amount, useBitcoinSymbol).spoken,
    status.progressLine.lowercase(),
).joinToString(", ")
