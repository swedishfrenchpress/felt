package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

internal val LocalCompactPaymentDetails = compositionLocalOf { false }

/**
 * The Receive tab's code and the address under it, centred together in the
 * room above the actions, as iOS `ReceiveView` sets them; they scroll only
 * when large text or a small screen leaves no room. The code is as large as
 * fits, iOS's rule: at least 160, at most 280, 96 narrower than the screen
 * and 184 shorter than the room. Both slots are told the code's size, so
 * what is under it can be as wide as its card.
 */
@Composable
fun PaymentDetailContent(
    modifier: Modifier = Modifier,
    fitsContent: Boolean = false,
    hero: @Composable (Dp) -> Unit,
    details: @Composable ColumnScope.(Dp) -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val compact = !fitsContent && maxHeight < 600.dp
        val qrSize = if (fitsContent) {
            minOf(280.dp, maxWidth - 96.dp)
        } else {
            maxOf(160.dp, minOf(280.dp, maxWidth - 96.dp, maxHeight - 184.dp))
        }
        val room = maxHeight
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = room)
                .padding(horizontal = CashuTheme.spacing.comfortable, vertical = CashuTheme.spacing.snug),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.comfortable, Alignment.CenterVertically),
        ) {
            hero(qrSize)
            CompositionLocalProvider(LocalCompactPaymentDetails provides compact) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.comfortable),
                ) {
                    details(qrSize)
                }
            }
        }
    }
}
