package com.swedishfrenchpress.felt.ui.receive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.OnchainDepositStatus
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.blocks.BlockConfirmationCard
import com.swedishfrenchpress.felt.ui.components.AmountText
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.Core.AmountParts
import com.swedishfrenchpress.felt.ui.components.OnchainDepositProgress
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

/**
 * The payment that reached [address], as a row of the wallet: the one the
 * Receive tab's face tells, the twin of [receivedPayment].
 */
internal fun receivedTransaction(transactions: List<WalletTransaction>, address: String): WalletTransaction? =
    transactions.firstOrNull {
        it.address == address && (it.type == TransactionType.Incoming || it.isSelfTransfer)
    }

/** The block card's story for a payment arriving on the Receive tab: incoming, with no known wait. */
internal fun WalletTransaction.receiveStory(): BlockConfirmation.Story =
    BlockConfirmation.Story.Payment(
        isIncoming = true,
        sentAtMillis = dateEpochMillis,
        expectedWaitMillis = null,
        confirmedHeight = confirmedHeight,
        confirmedAtMillis = confirmedAtMillis ?: (if (status == TransactionStatus.Completed) dateEpochMillis else null),
        amount = amount,
    )

/**
 * A seen payment in the QR's square (iOS `ReceivePaymentFace`): "Receiving
 * Bitcoin" is the sheet's title, and here the amount stands over the compact
 * block card. Where even the compact card cannot fit the square (the largest
 * text sizes), the face keeps the amount and the plain "Pending" line.
 */
@Composable
internal fun ReceivePaymentFace(
    status: OnchainDepositStatus,
    amountLabel: String,
    story: BlockConfirmation.Story?,
    /** The amount as value and unit, so the unit is set quieter, as iOS's lockup does. */
    amountParts: AmountParts? = null,
    blocks: List<ChainBlock>,
    modifier: Modifier = Modifier,
    nowMillis: Long? = null,
) {
    val plain: @Composable () -> Unit = { OnchainDepositProgress(status = status, amountLabel = amountLabel) }
    if (story == null) {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) { plain() }
        return
    }
    SubcomposeLayout(modifier) { constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        // The amount and the compact card if they fit the square, as iOS's
        // ViewThatFits; the plain line otherwise.
        val full = subcompose("card") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                // iOS's 10.
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (amountParts != null) {
                    AmountHero(
                        parts = amountParts,
                        scale = AmountScale.Confirm,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                } else {
                    AmountText(
                        text = amountLabel,
                        style = CashuTheme.type.amountConfirm.copy(textAlign = TextAlign.Center),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
                BlockConfirmationCard(story = story, blocks = blocks, compact = true, nowMillis = nowMillis)
            }
        }.first().measure(loose.copy(maxHeight = Constraints.Infinity))
        val shown = if (full.height <= constraints.maxHeight) {
            full
        } else {
            subcompose("plain") { plain() }.first().measure(loose)
        }
        val width = constraints.constrainWidth(shown.width)
        val height = constraints.constrainHeight(shown.height)
        layout(width, height) {
            shown.place((width - shown.width) / 2, (height - shown.height) / 2)
        }
    }
}
