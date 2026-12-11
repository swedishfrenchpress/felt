package com.swedishfrenchpress.felt.ui.send

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequest
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestCopy
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.PreparedSend
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendFailure
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.Bitcoin.SendProblem
import com.swedishfrenchpress.felt.ui.components.AmountNote
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation

// The Send tab, step by step, as iOS's catalog pages show it: the window, the
// address read, the amount, the review and what happened, with fixture data.
// Distinct viewport sizes keep Layoutlib from reusing a cached layer.

private const val Address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
private const val Balance = 184_250L
private const val Now = 1_765_400_000_000L
private const val Minute = 60_000L

/** The room the app's floating tab bar takes at the foot of every tab. */
private val TabBarRoom = 96.dp

/** The window, waiting for an address: no camera in a preview, so the drawn code. */
@PreviewTest
@Preview(name = "send-window", widthDp = 402, heightDp = 874, showBackground = true)
@Preview(name = "send-window-dark", widthDp = 402, heightDp = 875, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "send-window-narrow", widthDp = 360, heightDp = 700, showBackground = true)
@Composable
fun sendWindowScreenshot() {
    SendFrame { Page(flow = flow()) }
}

/** What was given could not be paid, and the line says what it was. */
@PreviewTest
@Preview(name = "send-window-refusal", widthDp = 402, heightDp = 876, showBackground = true)
@Preview(name = "send-window-refusal-dark", widthDp = 402, heightDp = 877, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendWindowRefusalScreenshot() {
    SendFrame { Page(flow = flow(), landing = SendLanding(BitcoinRequestCopy.Lightning, isCaution = true)) }
}

/** Camera access is off: the block turns it on. */
@PreviewTest
@Preview(name = "send-window-camera-off", widthDp = 402, heightDp = 878, showBackground = true)
@Composable
fun sendWindowCameraOffScreenshot() {
    SendFrame {
        Page(flow = flow(), landing = SendLanding(SendCopy.CameraOffInSettings, blockAction = "open Settings"))
    }
}

/** An address just read: its own code in the block, and the address whole under it. */
@PreviewTest
@Preview(name = "send-read", widthDp = 402, heightDp = 879, showBackground = true)
@Preview(name = "send-read-dark", widthDp = 402, heightDp = 880, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendReadScreenshot() {
    SendFrame { Page(flow = flow { take(BitcoinRequest(Address), holding = true) }) }
}

/** The read code while its cells still search. */
@PreviewTest
@Preview(name = "send-read-settling", widthDp = 402, heightDp = 881, showBackground = true)
@Composable
fun sendReadSettlingScreenshot() {
    SendFrame { Page(flow = flow { take(BitcoinRequest(Address), holding = true) }, codeFrozenAt = 0.15) }
}

/** The page after the address, nothing typed yet. */
@PreviewTest
@Preview(name = "send-amount-empty", widthDp = 402, heightDp = 882, showBackground = true)
@Composable
fun sendAmountEmptyScreenshot() {
    SendFrame { Page(flow = paying()) }
}

/** An amount typed on the keypad, under the recipient's mark and address. */
@PreviewTest
@Preview(name = "send-amount", widthDp = 402, heightDp = 883, showBackground = true)
@Preview(name = "send-amount-dark", widthDp = 402, heightDp = 884, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "send-amount-narrow", widthDp = 360, heightDp = 701, showBackground = true)
@Preview(name = "send-amount-large-text", widthDp = 402, heightDp = 885, fontScale = 1.5f, showBackground = true)
@Composable
fun sendAmountScreenshot() {
    SendFrame { Page(flow = paying { type("25000") }) }
}

/** More than the wallet holds: the note takes the conversion's place and Continue is off. */
@PreviewTest
@Preview(name = "send-amount-too-much", widthDp = 402, heightDp = 886, showBackground = true)
@Composable
fun sendAmountTooMuchScreenshot() {
    SendFrame {
        Page(
            flow = paying { type("250000") },
            note = SendAmountEntry.InsufficientBalanceNote,
            canContinue = false,
        )
    }
}

/** Max on: the amount is everything less the fee, and the capsule names the fee. */
@PreviewTest
@Preview(name = "send-max", widthDp = 402, heightDp = 887, showBackground = true)
@Preview(name = "send-max-dark", widthDp = 402, heightDp = 888, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendMaxScreenshot() {
    SendFrame { Page(flow = paying { toggleMax(Balance) }) }
}

/** A payment into the wallet's own vault: it is named, not spelled out. */
@PreviewTest
@Preview(name = "send-to-vault", widthDp = 402, heightDp = 889, showBackground = true)
@Composable
fun sendToVaultScreenshot() {
    SendFrame { Page(flow = paying { type("25000") }, isVault = true) }
}

/** The review: who is paid, the amount and the three speeds. No total, no balance. */
@PreviewTest
@Preview(name = "send-review", widthDp = 402, heightDp = 890, showBackground = true)
@Preview(name = "send-review-dark", widthDp = 402, heightDp = 891, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "send-review-narrow", widthDp = 360, heightDp = 702, showBackground = true)
@Preview(name = "send-review-large-text", widthDp = 402, heightDp = 892, fontScale = 1.5f, showBackground = true)
@Composable
fun sendReviewScreenshot() {
    SendFrame { Page(flow = reviewing()) }
}

/** The fees are still being worked out: every speed waits, and its fee keeps its room. */
@PreviewTest
@Preview(name = "send-review-loading", widthDp = 402, heightDp = 893, showBackground = true)
@Composable
fun sendReviewLoadingScreenshot() {
    SendFrame { Page(flow = reviewing(PreviewWallet(answersFees = false)), canSend = false) }
}

/** The server gave no fee estimates: the app never guesses one. */
@PreviewTest
@Preview(name = "send-review-no-fees", widthDp = 402, heightDp = 894, showBackground = true)
@Composable
fun sendReviewNoFeesScreenshot() {
    SendFrame {
        Page(flow = reviewing(PreviewWallet(rates = null)), note = SendCopy.FeesUnavailable, canSend = false)
    }
}

/** A speed the balance cannot cover is dimmed and cannot be chosen. */
@PreviewTest
@Preview(name = "send-review-speed-unavailable", widthDp = 402, heightDp = 895, showBackground = true)
@Composable
fun sendReviewSpeedUnavailableScreenshot() {
    SendFrame {
        Page(flow = reviewing(PreviewWallet(fees = mapOf(FeeSpeed.Normal to 705L, FeeSpeed.Slow to 141L))))
    }
}

/** The largest amount there can be: it shrinks to fit, and the commit takes two lines. */
@PreviewTest
@Preview(name = "send-review-worst-case", widthDp = 402, heightDp = 896, showBackground = true)
@Preview(name = "send-review-worst-case-narrow", widthDp = 320, heightDp = 703, fontScale = 1.3f, showBackground = true)
@Composable
fun sendReviewWorstCaseScreenshot() {
    SendFrame {
        Page(
            flow = paying(PreviewWallet(fees = FeeSpeed.entries.associateWith { 1_234_567L })) {
                type("2099999997690000")
                continueToReview()
            },
        )
    }
}

@PreviewTest
@Preview(name = "send-sending", widthDp = 402, heightDp = 897, showBackground = true)
@Composable
fun sendSendingScreenshot() {
    SendFrame { Page(flow = reviewing(PreviewWallet(outcome = null)) { send() }) }
}

/** Sent: the check drawn in ink at once, when its block is due, and the fee and total by Done. */
@PreviewTest
@Preview(name = "send-sent", widthDp = 402, heightDp = 898, showBackground = true)
@Preview(name = "send-sent-dark", widthDp = 402, heightDp = 899, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "send-sent-narrow", widthDp = 360, heightDp = 704, showBackground = true)
@Composable
fun sendSentScreenshot() {
    SendFrame { Page(flow = reviewing { send() }) }
}

/** Its block is found: the check takes its colour. */
@PreviewTest
@Preview(name = "send-confirmed", widthDp = 402, heightDp = 900, showBackground = true)
@Preview(name = "send-confirmed-dark", widthDp = 402, heightDp = 901, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendConfirmedScreenshot() {
    SendFrame { Page(flow = reviewing { send() }, landedHeight = 978_930L) }
}

@PreviewTest
@Preview(name = "send-failed", widthDp = 402, heightDp = 902, showBackground = true)
@Composable
fun sendFailedScreenshot() {
    SendFrame {
        Page(
            flow = reviewing(PreviewWallet(outcome = SendOutcome.Failed(SendFailure.Rejected))) {
                send()
            },
        )
    }
}

@PreviewTest
@Preview(name = "send-unconfirmed", widthDp = 402, heightDp = 903, showBackground = true)
@Composable
fun sendUnconfirmedScreenshot() {
    SendFrame {
        Page(flow = reviewing(PreviewWallet(outcome = SendOutcome.Unconfirmed("preview"))) { send() })
    }
}

/** Nothing to spend: the empty block and its words, and no address asked for. */
@PreviewTest
@Preview(name = "send-empty", widthDp = 402, heightDp = 904, showBackground = true)
@Preview(name = "send-empty-dark", widthDp = 402, heightDp = 905, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "send-empty-large-text", widthDp = 402, heightDp = 906, fontScale = 2f)
@Composable
fun sendEmptyScreenshot() {
    SendFrame { Page(flow = flow(), balance = 0L, empty = true) }
}

/** Enter address: the field, empty, typed and refused. */
@PreviewTest
@Preview(name = "send-to", widthDp = 402, heightDp = 520, showBackground = true)
@Preview(name = "send-to-dark", widthDp = 402, heightDp = 521, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendToScreenshot() {
    SendFrame {
        Box(Modifier.weight(1f)) { EnterAddress(destination = "", hint = null) }
        Box(Modifier.weight(1f)) { EnterAddress(destination = Address, hint = null) }
        Box(Modifier.weight(1f)) {
            EnterAddress(destination = "lnbc2500u1pvjluezpp5qqqsyqcyq5rqwzqf", hint = BitcoinRequestCopy.Lightning)
        }
    }
}

/** The block's four faces at the size of the mark's row and above it. */
@PreviewTest
@Preview(name = "send-window-faces", widthDp = 402, heightDp = 200, showBackground = true)
@Preview(name = "send-window-faces-dark", widthDp = 402, heightDp = 201, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendWindowFacesScreenshot() {
    SendFrame {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SendWindow(face = SendWindowFace.Unread, side = 120.dp)
            SendWindow(face = SendWindowFace.Code(Address), side = 120.dp)
            SendWindow(face = SendWindowFace.Mark(Address), side = 44.dp)
            SendWindow(face = SendWindowFace.Mark("bc1q6rz28mcfaxtmd6v789l9rrlrusdprr9pf2ghwm"), side = 44.dp)
        }
    }
}

/** Max, off and on, and the three speeds on their own. */
@PreviewTest
@Preview(name = "send-parts", widthDp = 402, heightDp = 300, showBackground = true)
@Preview(name = "send-parts-dark", widthDp = 402, heightDp = 301, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendPartsScreenshot() {
    SendFrame {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            MaxCapsule(isOn = false, detail = "₿184,250", onToggle = {})
            MaxCapsule(isOn = true, detail = "less ₿705 fee", onToggle = {})
        }
        FeeSpeedTiles(
            selected = FeeSpeed.Normal,
            fees = mapOf(FeeSpeed.Fast to "₿1,234,567", FeeSpeed.Normal to "₿705"),
            isLoading = false,
            onSelect = {},
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

// region Fixtures

/** A wallet that answers at once, so a flow reaches any step while a preview is composed. */
private class PreviewWallet(
    private val fees: Map<FeeSpeed, Long> = mapOf(FeeSpeed.Fast to 2_820L, FeeSpeed.Normal to 705L, FeeSpeed.Slow to 141L),
    private val rates: FeeRates? = FeeRates(FeeSpeed.entries.associateWith { 250L }),
    /** False leaves the fees being worked out for good. */
    private val answersFees: Boolean = true,
    /** Null leaves the payment going out for good. */
    private val outcome: SendOutcome? = SendOutcome.Sent("preview"),
) : SendWallet {
    override val network = BitcoinNetwork.Bitcoin

    override suspend fun feeRates(): FeeRates? = if (answersFees) rates else awaitCancellation()

    override suspend fun prepareSend(draft: SendDraft, rates: FeeRates): Map<FeeSpeed, SendPreparation> =
        FeeSpeed.entries.associateWith { speed ->
            val fee = fees[speed] ?: return@associateWith SendPreparation.Failed(SendProblem.InsufficientFunds)
            val amount = when (val wanted = draft.amount) {
                is SendAmount.Exact -> wanted.sats
                SendAmount.Max -> Balance - fee
            }
            SendPreparation.Ready(PreparedSend(speed.ordinal.toLong(), draft.address, amount, fee))
        }

    override suspend fun send(prepared: PreparedSend): SendOutcome = outcome ?: awaitCancellation()

    override suspend fun usualWaitMillis(txid: String, fee: Long, sentAtMillis: Long): Long = 10 * Minute
}

/** A flow walked to a step. The payment, when one goes out, went out four minutes ago. */
@Composable
private fun flow(wallet: SendWallet = PreviewWallet(), walk: SendFlow.() -> Unit = {}): SendFlow = remember {
    SendFlow(
        scope = CoroutineScope(Dispatchers.Unconfined),
        wallet = wallet,
        now = { Now - 4 * Minute },
        // Held for as long as the picture is taken.
        readHoldMillis = Long.MAX_VALUE / 2,
        commitGuardMillis = 0,
    ).apply(walk)
}

@Composable
private fun paying(wallet: SendWallet = PreviewWallet(), walk: SendFlow.() -> Unit = {}): SendFlow =
    flow(wallet) {
        take(BitcoinRequest(Address), holding = false)
        walk()
    }

@Composable
private fun reviewing(wallet: SendWallet = PreviewWallet(), walk: SendFlow.() -> Unit = {}): SendFlow =
    paying(wallet) {
        type("25000")
        continueToReview()
        walk()
    }

@Composable
private fun Page(
    flow: SendFlow,
    landing: SendLanding = SendLanding(SendCopy.Hint),
    balance: Long = Balance,
    empty: Boolean = false,
    note: String? = null,
    isVault: Boolean = false,
    canContinue: Boolean = flow.enteredSats(balance) > 0L,
    canSend: Boolean = flow.selectedSend != null,
    landedHeight: Long? = null,
    codeFrozenAt: Double? = null,
) {
    val formatter = AmountFormatter()
    val entered = flow.enteredSats(balance)
    val built = flow.selectedSend
    SendPage(
        flow = flow,
        values = SendPageValues(
            balance = balance,
            showsEmptyState = empty,
            shownSats = flow.sent?.amountSats
                ?: built?.amountSats?.takeIf { flow.step == SendFlow.Step.Review }
                ?: flow.maxAfterFee
                ?: entered,
            primary = AmountDisplayPrimary.Sats,
            btcPrice = 64_000.0,
            currencyCode = "USD",
            useBitcoinSymbol = true,
            note = note?.let { AmountNote(it, NoticeSeverity.Caution) }
                ?: (flow.selected as? SendPreparation.Failed)
                    ?.takeIf { flow.step == SendFlow.Step.Review }
                    ?.let { AmountNote(it.reason.message, NoticeSeverity.Caution) },
            isVaultRecipient = isVault,
            maxDetail = built?.takeIf { flow.maxAfterFee != null }
                ?.let { "less ${formatter.formatWalletSats(it.feeSats, useBitcoinSymbol = true)} fee" }
                ?: formatter.formatWalletSats(balance, useBitcoinSymbol = true),
            canContinue = canContinue,
            canSend = canSend,
            landedHeight = landedHeight,
            nowMillis = Now,
            codeFrozenAt = codeFrozenAt,
        ),
        landing = landing,
        cameraIsLive = false,
        onPaste = {},
        onEnterAddress = {},
        onBlockAction = {},
        onFlip = {},
        onToggleMax = {},
        onFinished = {},
        contentPadding = PaddingValues(bottom = TabBarRoom),
    )
}

@Composable
private fun EnterAddress(destination: String, hint: String?) {
    EnterAddressFace(
        destination = destination,
        onDestinationChange = {},
        onSubmit = {},
        onPaste = {},
        onClear = {},
        clipboardHasText = true,
        inputHint = hint,
    )
}

@Composable
private fun SendFrame(content: @Composable ColumnScope.() -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) { content() }
        }
    }
}

// endregion
