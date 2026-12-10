package com.swedishfrenchpress.felt.ui.blocks

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.OnchainDepositStatus
import com.swedishfrenchpress.felt.Core.SampleActivityData
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.history.TransactionReceiptContent
import com.swedishfrenchpress.felt.ui.history.transactionReceiptAmountDisplay
import com.swedishfrenchpress.felt.ui.home.NewestBlocksStrip
import com.swedishfrenchpress.felt.ui.receive.ReceivePaymentFace
import com.swedishfrenchpress.felt.ui.receive.receiveStory
import com.swedishfrenchpress.felt.ui.send.SendFactsLine
import com.swedishfrenchpress.felt.ui.send.SendStatusBlock
import com.swedishfrenchpress.felt.ui.send.SendStatusPhase
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.Core.DateDisplay
import java.time.ZoneOffset
import java.util.Locale
import com.swedishfrenchpress.felt.Core.Shrincs.BlockstreamEsploraCheck
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsMoveTimeline
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.VaultShortfall
import com.swedishfrenchpress.felt.ui.vault.EspressoCheckSection
import com.swedishfrenchpress.felt.ui.vault.ShrincsDirectDepositContent
import com.swedishfrenchpress.felt.ui.vault.ShrincsMoveTimelineCard
import com.swedishfrenchpress.felt.ui.vault.VaultShortfallContent
import com.swedishfrenchpress.felt.ui.vault.VaultRow
import com.swedishfrenchpress.felt.ui.vault.VaultSamples
import com.swedishfrenchpress.felt.ui.vault.VaultIntroView
import com.swedishfrenchpress.felt.ui.vault.VaultView
import com.swedishfrenchpress.felt.Core.Vault.VaultWay

// Every place the blocks show, as the screens draw them (iOS catalog pages of
// the same names). Fixture data on a fixed clock. Distinct viewport sizes keep
// Layoutlib from reusing a cached layer.

private const val NOW = BLOCKS_NOW
private const val MINUTE = 60_000L
private const val TIP = SampleActivityData.SAMPLE_TIP
private const val ADDRESS = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
private const val TXID = "4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b"

// region Home's empty state

@PreviewTest
@Preview(name = "empty-wallet-live", widthDp = 390, heightDp = 200, showBackground = true)
@Preview(name = "empty-wallet-live-dark", widthDp = 390, heightDp = 201, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "empty-wallet-live-narrow", widthDp = 300, heightDp = 200, showBackground = true)
@Preview(name = "empty-wallet-live-large-text", widthDp = 390, heightDp = 260, fontScale = 2f, showBackground = true)
@Composable
fun emptyWalletLiveScreenshot() {
    Frame { NewestBlocksStrip(blocks = sampleBlocks, network = BitcoinNetwork.Bitcoin, nowMillis = NOW, modifier = Modifier.padding(horizontal = 8.dp)) }
}

@PreviewTest
@Preview(name = "empty-wallet-loading", widthDp = 390, heightDp = 202, showBackground = true)
@Composable
fun emptyWalletLoadingScreenshot() {
    Frame { NewestBlocksStrip(blocks = emptyList(), network = BitcoinNetwork.Bitcoin, nowMillis = NOW, modifier = Modifier.padding(horizontal = 8.dp)) }
}

@PreviewTest
@Preview(name = "empty-wallet-regtest", widthDp = 390, heightDp = 203, showBackground = true)
@Composable
fun emptyWalletRegtestScreenshot() {
    Frame { NewestBlocksStrip(blocks = sampleBlocks, network = BitcoinNetwork.Regtest, nowMillis = NOW, modifier = Modifier.padding(horizontal = 8.dp)) }
}

// endregion

// region Receipts

private fun row(
    type: TransactionType,
    status: TransactionStatus,
    sentMinutesAgo: Long,
    confirmedHeight: Long? = null,
    confirmedMinutesAgo: Long? = null,
    amount: Long = 12_400L,
) = WalletTransaction(
    id = TXID, amount = amount, type = type, dateEpochMillis = NOW - sentMinutesAgo * MINUTE, status = status,
    fee = if (type == TransactionType.Outgoing) 705L else 0L, address = ADDRESS,
    confirmedHeight = confirmedHeight, confirmedAtMillis = confirmedMinutesAgo?.let { NOW - it * MINUTE },
)

@Composable
private fun Receipt(transaction: WalletTransaction, expectedWaitMillis: Long? = null) {
    val formatter = AmountFormatter()
    TransactionReceiptContent(
        transaction = transaction,
        blocks = sampleBlocks,
        expectedWaitMillis = expectedWaitMillis,
        amount = transactionReceiptAmountDisplay(transaction, formatter, "sats", false, null, "USD", false),
        fields = TransactionDisplay.detailFields(transaction) { formatter.formatWalletSats(it, false) },
        onCopy = { _, _ -> },
        onOpenExplorer = {},
        nowMillis = NOW,
    )
}

@PreviewTest
@Preview(name = "receipt-receiving", widthDp = 390, heightDp = 720, showBackground = true)
@Preview(name = "receipt-receiving-dark", widthDp = 390, heightDp = 721, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun receiptReceivingScreenshot() {
    Frame { Receipt(row(TransactionType.Incoming, TransactionStatus.Pending, 2, amount = 50_000L)) }
}

@PreviewTest
@Preview(name = "receipt-sending", widthDp = 390, heightDp = 722, showBackground = true)
@Composable
fun receiptSendingScreenshot() {
    Frame { Receipt(row(TransactionType.Outgoing, TransactionStatus.Pending, 4), expectedWaitMillis = 10 * MINUTE) }
}

@PreviewTest
@Preview(name = "receipt-landed", widthDp = 390, heightDp = 723, showBackground = true)
@Composable
fun receiptLandedScreenshot() {
    Frame { Receipt(row(TransactionType.Incoming, TransactionStatus.Completed, 20, TIP - 1, 15, amount = 50_000L)) }
}

@PreviewTest
@Preview(name = "receipt-received", widthDp = 390, heightDp = 724, showBackground = true)
@Preview(name = "receipt-received-dark", widthDp = 390, heightDp = 725, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun receiptSettledScreenshot() {
    Frame { Receipt(row(TransactionType.Incoming, TransactionStatus.Completed, 24 * 60, TIP - 140, 24 * 60, amount = 87_400L)) }
}

@PreviewTest
@Preview(name = "receipt-sent", widthDp = 390, heightDp = 726, showBackground = true)
@Composable
fun receiptSentScreenshot() {
    Frame { Receipt(row(TransactionType.Outgoing, TransactionStatus.Completed, 2 * 24 * 60, TIP - 280, 2 * 24 * 60)) }
}

// endregion

// region Receive

@Composable
private fun ReceiveFace(transaction: WalletTransaction) {
    val status = if (transaction.status == TransactionStatus.Completed) {
        OnchainDepositStatus.Received(transaction.amount)
    } else {
        OnchainDepositStatus.Pending(transaction.amount)
    }
    // The QR's square, as the Receive tab gives it.
    Box(Modifier.size(312.dp), contentAlignment = Alignment.Center) {
        ReceivePaymentFace(
            status = status,
            amountLabel = AmountFormatter().satsParts(transaction.amount, false).joined,
            story = transaction.receiveStory(),
            blocks = sampleBlocks,
            nowMillis = NOW,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@PreviewTest
@Preview(name = "receive-pending", widthDp = 390, heightDp = 400, showBackground = true)
@Preview(name = "receive-pending-dark", widthDp = 390, heightDp = 401, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "receive-pending-large-text", widthDp = 390, heightDp = 402, fontScale = 2f, showBackground = true)
@Composable
fun receivePendingScreenshot() {
    Frame { ReceiveFace(row(TransactionType.Incoming, TransactionStatus.Pending, 2, amount = 2_100L)) }
}

@PreviewTest
@Preview(name = "receive-received", widthDp = 390, heightDp = 403, showBackground = true)
@Composable
fun receiveReceivedScreenshot() {
    Frame { ReceiveFace(row(TransactionType.Incoming, TransactionStatus.Completed, 12, TIP, 4, amount = 2_100L)) }
}

// endregion

// region Send's result

@Composable
private fun Sent(landedHeight: Long?, sentMinutesAgo: Long = 4) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        SendStatusBlock(
            phase = SendStatusPhase.Sent,
            sentAtMillis = NOW - sentMinutesAgo * MINUTE,
            expectedWaitMillis = 10 * MINUTE,
            landedHeight = landedHeight,
            nowMillis = NOW,
        )
        SendFactsLine(fee = "705 sat", total = "25,705 sat", modifier = Modifier.padding(top = 32.dp))
    }
}

@PreviewTest
@Preview(name = "send-sent", widthDp = 390, heightDp = 320, showBackground = true)
@Preview(name = "send-sent-dark", widthDp = 390, heightDp = 321, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendSentScreenshot() {
    Frame { Sent(landedHeight = null) }
}

@PreviewTest
@Preview(name = "send-sent-late", widthDp = 390, heightDp = 322, showBackground = true)
@Composable
fun sendSentLateScreenshot() {
    Frame { Sent(landedHeight = null, sentMinutesAgo = 26) }
}

@PreviewTest
@Preview(name = "send-landed", widthDp = 390, heightDp = 323, showBackground = true)
@Composable
fun sendLandedScreenshot() {
    Frame { Sent(landedHeight = 978_930L) }
}

// endregion

// region The vault

@PreviewTest
@Preview(name = "vault-row", widthDp = 390, heightDp = 560, showBackground = true)
@Preview(name = "vault-row-dark", widthDp = 390, heightDp = 561, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "vault-row-large-text", widthDp = 390, heightDp = 900, fontScale = 2f, showBackground = true)
@Composable
fun vaultRowScreenshot() {
    Frame(padded = false) {
        Column {
            listOf(
                null,
                VaultStatus.Stage.MovingIn,
                VaultStatus.Stage.Protected,
                VaultStatus.Stage.Opening(0L),
                VaultStatus.Stage.MovingOut,
            ).forEach { stage ->
                val status = stage?.let { VaultSamples.status(it, NOW) }
                VaultRow(status = status, amount = status?.let { "15,000 sat" }, amountHidden = false, onClick = {})
            }
        }
    }
}

@PreviewTest
@Preview(name = "vault-intro", widthDp = 390, heightDp = 1200, showBackground = true)
@Preview(name = "vault-intro-dark", widthDp = 390, heightDp = 1201, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun vaultIntroScreenshot() {
    Frame(padded = false) {
        VaultIntroView(
            way = VaultWay.MoveIn,
            publicListUrl = "https://quantum.espressosys.com",
            onClose = {},
            onMoveIn = {},
            onReceive = {},
            onOpenLink = {},
        )
    }
}

@Composable
private fun Vault(stage: VaultStatus.Stage, tip: Long = TIP) {
    VaultView(
        status = VaultSamples.status(stage, NOW),
        notice = null,
        explorerUrl = "https://mempool.space",
        publicListUrl = "https://quantum.espressosys.com",
        useBitcoinSymbol = false,
        onClose = {},
        onMoveOut = {},
        onCancel = {},
        onDone = {},
        onCopyTransactionId = {},
        onOpenLink = {},
        blocks = SampleActivityData.blocks(NOW, tip),
        nowMillis = { NOW },
        cardNowMillis = NOW,
    )
}

@PreviewTest
@Preview(name = "vault-moving-in", widthDp = 390, heightDp = 1100, showBackground = true)
@Preview(name = "vault-moving-in-dark", widthDp = 390, heightDp = 1101, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun vaultMovingInScreenshot() {
    Frame(padded = false) { Vault(VaultStatus.Stage.MovingIn) }
}

@PreviewTest
@Preview(name = "vault-protected", widthDp = 390, heightDp = 1102, showBackground = true)
@Composable
fun vaultProtectedScreenshot() {
    Frame(padded = false) { Vault(VaultStatus.Stage.Protected) }
}

@PreviewTest
@Preview(name = "vault-guarding", widthDp = 390, heightDp = 1103, showBackground = true)
@Preview(name = "vault-guarding-dark", widthDp = 390, heightDp = 1104, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun vaultGuardingScreenshot() {
    Frame(padded = false) { Vault(VaultStatus.Stage.Protected, tip = TIP + 4) }
}

@PreviewTest
@Preview(name = "vault-opening", widthDp = 390, heightDp = 1105, showBackground = true)
@Composable
fun vaultOpeningScreenshot() {
    Frame(padded = false) { Vault(VaultStatus.Stage.Opening(3_204_518L)) }
}

@PreviewTest
@Preview(name = "vault-moving-out", widthDp = 390, heightDp = 1106, showBackground = true)
@Composable
fun vaultMovingOutScreenshot() {
    Frame(padded = false) { Vault(VaultStatus.Stage.MovingOut) }
}

@PreviewTest
@Preview(name = "vault-settled", widthDp = 390, heightDp = 1107, showBackground = true)
@Preview(name = "vault-settled-dark", widthDp = 390, heightDp = 1108, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun vaultSettledScreenshot() {
    Frame(padded = false) { Vault(VaultStatus.Stage.MovedOut, tip = TIP + 4) }
}

/** Not Enough to Move In: the sheet's body on the sheet's own surface. */
@PreviewTest
@Preview(name = "vault-shortfall", widthDp = 390, heightDp = 420, showBackground = true)
@Preview(name = "vault-shortfall-dark", widthDp = 390, heightDp = 421, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "vault-shortfall-large-text", widthDp = 390, heightDp = 760, fontScale = 2f, showBackground = true)
@Composable
fun vaultShortfallScreenshot() {
    Sheet {
        VaultShortfallContent(
            shortfall = VaultShortfall(least = 10_000L, held = 7_420L, moveInFee = 612L),
            useBitcoinSymbol = false,
            onReceive = {},
        )
    }
}

/** A move out's finish with Espresso's check under it, still reading their list. */
@PreviewTest
@Preview(name = "vault-finish-espresso", widthDp = 390, heightDp = 1109, showBackground = true)
@Preview(name = "vault-finish-espresso-dark", widthDp = 390, heightDp = 1110, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun vaultFinishEspressoScreenshot() {
    Frame(padded = false) {
        VaultView(
            status = VaultSamples.status(VaultStatus.Stage.MovingOut, NOW),
            notice = null,
            explorerUrl = "https://mempool.space",
            publicListUrl = null,
            useBitcoinSymbol = false,
            onClose = {},
            onMoveOut = {},
            onCancel = {},
            onDone = {},
            onCopyTransactionId = {},
            onOpenLink = {},
            blocks = SampleActivityData.blocks(NOW, TIP),
            espressoCheck = { EspressoCheckSection(state = EspressoChecks.State.Looking, useBitcoinSymbol = false) },
            nowMillis = { NOW },
            cardNowMillis = NOW,
        )
    }
}

/** Deposit L-BTC directly: the Liquid vault's address, as the sheet shows it. */
@PreviewTest
@Preview(name = "shrincs-direct-deposit", widthDp = 390, heightDp = 560, showBackground = true)
@Preview(name = "shrincs-direct-deposit-dark", widthDp = 390, heightDp = 561, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun shrincsDirectDepositScreenshot() {
    Sheet {
        ShrincsDirectDepositContent(
            address = ShrincsVaultState.testnetSample.address,
            networkLabel = ShrincsVaultState.testnetSample.networkLabel,
            onCopy = {},
        )
    }
}

/** The finished move's timeline opened, with Blockstream's Statistics for nerds open. */
@PreviewTest
@Preview(name = "shrincs-timeline-stats", widthDp = 390, heightDp = 1500, showBackground = true)
@Preview(name = "shrincs-timeline-stats-dark", widthDp = 390, heightDp = 1501, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun shrincsTimelineStatsScreenshot() {
    Frame {
        ShrincsMoveTimelineCard(
            timeline = ShrincsMoveTimeline.sample(now = NOW),
            check = BlockstreamEsploraCheck.liveTestnetSample,
            isLive = false,
            costMwu = 26_388_706L,
            signingMs = 38L,
            leafIndex = 1,
            startsOpen = true,
            statsStartOpen = true,
            // Times in one zone and clock, whatever the computer drawing them.
            dates = DateDisplay(locale = Locale.US, uses24HourClock = false, zone = ZoneOffset.UTC),
        )
    }
}

// endregion

/** A sheet's body, at the top of the compact sheet's surface. */
@Composable
private fun Sheet(content: @Composable () -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = CashuTheme.colors.compactSheetContainer) {
            Box(modifier = Modifier.fillMaxSize().padding(top = 16.dp), contentAlignment = Alignment.TopCenter) { content() }
        }
    }
}

@Composable
private fun Frame(padded: Boolean = true, content: @Composable () -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(
                modifier = Modifier.fillMaxSize().padding(if (padded) 16.dp else 0.dp),
                contentAlignment = if (padded) Alignment.Center else Alignment.TopCenter,
            ) { content() }
        }
    }
}
