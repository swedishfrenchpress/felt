package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.SampleActivity
import com.swedishfrenchpress.felt.Core.SampleActivityData
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.Vault.VaultWay
import com.swedishfrenchpress.felt.Core.displayTransactionAmount
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.components.TransactionRow
import com.swedishfrenchpress.felt.ui.components.TransactionRowModel
import com.swedishfrenchpress.felt.ui.components.formatRelativeTimestamp

/**
 * The vault's screens with made-up states, for looking at them without a
 * vault, in a debug build only:
 * `am start -n <package>/.App.MainActivity --es felt.catalog vault-protected`.
 * The states are the ones the iPhone app's catalog shows.
 */
enum class VaultCatalogPage(val id: String) {
    Row("vault-row"),
    Intro("vault-intro"),
    IntroReceive("vault-intro-receive"),
    IntroWaiting("vault-intro-waiting"),
    MovingIn("vault-moving-in"),
    MovingInLate("vault-moving-in-late"),
    Protected("vault-protected"),
    ProtectedNotice("vault-protected-notice"),

    /** Five blocks after the vault's own: its block has left the strip, and the guarding grid stands. */
    Guarding("vault-guarding"),
    Opening("vault-opening"),
    Sending("vault-sending"),
    MovingOut("vault-moving-out"),
    MovedOut("vault-moved-out"),

    /** Four blocks after the one that brought it back: the check grid. */
    Settled("vault-settled"),

    /** The vault to tap through on a made-up chain, where a block comes a few seconds after each payment. */
    Demo("vault-demo");

    companion object {
        fun fromId(id: String?): VaultCatalogPage? = entries.firstOrNull { it.id == id?.trim()?.lowercase() }
    }
}

internal object VaultSamples {
    private const val TXID = "6fff3c1d0a2b4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5a59f"
    private const val ADDRESS = "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f"
    private const val MINUTE = 60_000L

    /** The newest block on the made-up chain. */
    const val TIP = SampleActivityData.SAMPLE_TIP

    fun status(
        stage: VaultStatus.Stage,
        nowMillis: Long,
        sentMinutesAgo: Long? = null,
        tip: Long = TIP,
    ): VaultStatus {
        val waits = stage == VaultStatus.Stage.MovingIn || stage == VaultStatus.Stage.MovingOut
        val ago = sentMinutesAgo ?: 4L
        // The vault's blocks on the made-up chain: in a block ago, back in the newest.
        val inHeight = when (stage) {
            VaultStatus.Stage.MovingIn -> null
            VaultStatus.Stage.Protected, is VaultStatus.Stage.Opening, VaultStatus.Stage.Sending -> tip - 1
            VaultStatus.Stage.MovingOut -> tip - 2
            VaultStatus.Stage.MovedOut -> tip - 3
        }
        return VaultStatus(
            stage = stage,
            payment = if (waits) {
                VaultStatus.Payment(
                    id = TXID,
                    sentAtMillis = nowMillis - ago * MINUTE,
                    fee = if (stage == VaultStatus.Stage.MovingIn) 153L else 2_122L,
                    usualWaitMillis = 10 * MINUTE,
                )
            } else {
                null
            },
            spendId = TXID.takeIf { stage == VaultStatus.Stage.MovingOut || stage == VaultStatus.Stage.MovedOut },
            amount = 15_000L,
            fee = 2_122L,
            address = ADDRESS,
            expectedTries = VaultManager.LEVEL.expectedTries,
            forgeryBits = VaultManager.LEVEL.forgeryBits,
            inHeight = inHeight,
            outHeight = tip.takeIf { stage == VaultStatus.Stage.MovedOut },
        )
    }
}

@Composable
fun VaultCatalog(page: VaultCatalogPage, useBitcoinSymbol: Boolean, onClose: () -> Unit) {
    val now = remember { System.currentTimeMillis() }
    val formatter = remember { AmountFormatter() }
    val sats: (Long) -> String = { formatter.formatWalletSats(it, useBitcoinSymbol) }

    @Composable
    fun intro(way: VaultWay) = VaultIntroView(
        way = way,
        publicListUrl = VaultExplainer.PUBLIC_LIST_URL,
        onClose = onClose,
        onMoveIn = {},
        onReceive = {},
        onOpenLink = {},
    )

    @Composable
    fun vault(status: VaultStatus, notice: String? = null, tip: Long = VaultSamples.TIP) = VaultView(
        status = status,
        blocks = SampleActivityData.blocks(now, tip),
        notice = notice,
        explorerUrl = "https://mempool.space".takeIf { status.payment != null },
        publicListUrl = VaultExplainer.publicListUrl(status.spendId),
        useBitcoinSymbol = useBitcoinSymbol,
        onClose = onClose,
        onMoveOut = {},
        onCancel = {},
        onDone = {},
        onCopyTransactionId = {},
        onOpenLink = {},
        nowMillis = { now },
    )

    when (page) {
        VaultCatalogPage.Row -> Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .verticalScroll(rememberScrollState()),
        ) {
            SectionHeader(text = "Vault")
            val stages = listOf(
                null,
                VaultStatus.Stage.MovingIn,
                VaultStatus.Stage.Protected,
                VaultStatus.Stage.Opening(tries = 0L),
                VaultStatus.Stage.MovingOut,
            )
            stages.forEach { stage ->
                val status = stage?.let { VaultSamples.status(it, now) }
                VaultRow(status = status, amount = status?.let { sats(it.amount) }, amountHidden = false, onClick = {})
            }
            VaultRow(
                status = VaultSamples.status(VaultStatus.Stage.Protected, now),
                amount = sats(15_000L),
                amountHidden = true,
                onClick = {},
            )
            SectionHeader(text = "Recent activity")
            val dates = DateDisplay()
            SampleActivityData.wallet(SampleActivity.Demo, now).transactions.take(3).forEach { transaction ->
                val amount = formatter.displayTransactionAmount(
                    amount = transaction.amount,
                    preferredPrimary = "sats",
                    showFiat = false,
                    btcPrice = null,
                    currencyCode = "USD",
                    useBitcoinSymbol = useBitcoinSymbol,
                )
                TransactionRow(
                    model = TransactionRowModel(
                        transaction = transaction,
                        title = TransactionDisplay.title(transaction),
                        timestamp = formatRelativeTimestamp(transaction.dateEpochMillis, dates = dates),
                        primaryAmount = amount.primary,
                        secondaryAmount = amount.secondary,
                    ),
                    onClick = {},
                )
            }
        }
        VaultCatalogPage.Intro -> intro(VaultWay.MoveIn)
        VaultCatalogPage.IntroReceive ->
            intro(VaultWay.Receive("The vault is filled from your wallet. It takes ${sats(10_000L)} or more."))
        VaultCatalogPage.IntroWaiting -> intro(VaultWay.Waiting(VaultWay.WAITING_NOTE))
        VaultCatalogPage.MovingIn -> vault(VaultSamples.status(VaultStatus.Stage.MovingIn, now))
        VaultCatalogPage.MovingInLate ->
            vault(VaultSamples.status(VaultStatus.Stage.MovingIn, now, sentMinutesAgo = 26L))
        VaultCatalogPage.Protected -> vault(VaultSamples.status(VaultStatus.Stage.Protected, now))
        VaultCatalogPage.ProtectedNotice ->
            vault(VaultSamples.status(VaultStatus.Stage.Protected, now), notice = VaultManager.NOT_KNOWN_SENT)
        VaultCatalogPage.Opening ->
            vault(VaultSamples.status(VaultStatus.Stage.Opening(tries = 1_204_518_400L), now))
        VaultCatalogPage.Sending -> vault(VaultSamples.status(VaultStatus.Stage.Sending, now))
        VaultCatalogPage.MovingOut -> vault(VaultSamples.status(VaultStatus.Stage.MovingOut, now))
        VaultCatalogPage.MovedOut -> vault(VaultSamples.status(VaultStatus.Stage.MovedOut, now))
        VaultCatalogPage.Guarding ->
            vault(VaultSamples.status(VaultStatus.Stage.Protected, now), tip = VaultSamples.TIP + 4)
        VaultCatalogPage.Settled ->
            vault(VaultSamples.status(VaultStatus.Stage.MovedOut, now), tip = VaultSamples.TIP + 4)
        VaultCatalogPage.Demo -> VaultDemo(useBitcoinSymbol = useBitcoinSymbol, onClose = onClose)
    }
}

/**
 * The vault's screens to tap through on a phone: made-up amounts on a
 * made-up chain, where a block comes three seconds after each payment, so the
 * card's landings, the guarding grid and the check can be watched. No bitcoin
 * moves. The twin of iOS `VaultPreviewView`.
 */
@Composable
private fun VaultDemo(useBitcoinSymbol: Boolean, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tip by remember { mutableLongStateOf(VaultSamples.TIP) }
    var stage by remember { mutableStateOf<VaultStatus.Stage?>(null) }
    var inHeight by remember { mutableStateOf<Long?>(null) }
    var sentAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var clock by remember { mutableStateOf<Job?>(null) }
    val blocksAt = remember { mutableStateMapOf<Long, Long>() }

    fun run(work: suspend () -> Unit) {
        clock?.cancel()
        clock = scope.launch { work() }
    }

    fun mine() {
        tip += 1
        blocksAt[tip] = System.currentTimeMillis()
    }

    val now = System.currentTimeMillis()
    val blocks = (0 until 6).map { back ->
        val height = tip - back
        ChainBlock(height, blocksAt[height] ?: (now - (4 + back * 9) * 60_000L))
    }
    val current = stage
    if (current == null) {
        VaultIntroView(
            way = VaultWay.MoveIn,
            publicListUrl = null,
            onClose = onClose,
            onMoveIn = {
                inHeight = null
                sentAt = System.currentTimeMillis() - 60_000L
                stage = VaultStatus.Stage.MovingIn
                run {
                    delay(3_000)
                    mine()
                    inHeight = tip
                    stage = VaultStatus.Stage.Protected
                }
            },
            onReceive = {},
            onOpenLink = {},
        )
        return
    }
    val sample = VaultSamples.status(current, now, tip = tip).let { status ->
        status.copy(
            payment = status.payment?.copy(sentAtMillis = sentAt),
            inHeight = inHeight,
            outHeight = tip.takeIf { current == VaultStatus.Stage.MovedOut },
        )
    }
    VaultView(
        status = sample,
        blocks = blocks,
        notice = null,
        explorerUrl = null,
        publicListUrl = null,
        useBitcoinSymbol = useBitcoinSymbol,
        onClose = onClose,
        onMoveOut = {
            run {
                var tries = 0L
                stage = VaultStatus.Stage.Opening(tries)
                repeat(32) {
                    delay(250)
                    tries += 450_000L + (0L until 40_000L).random()
                    stage = VaultStatus.Stage.Opening(tries)
                }
                sentAt = System.currentTimeMillis() - 60_000L
                stage = VaultStatus.Stage.MovingOut
                delay(4_000)
                mine()
                stage = VaultStatus.Stage.MovedOut
                // Four more blocks, and the strip gives way to the check.
                repeat(4) {
                    delay(3_000)
                    mine()
                }
            }
        },
        onCancel = {
            clock?.cancel()
            stage = VaultStatus.Stage.Protected
        },
        onDone = {
            clock?.cancel()
            stage = null
        },
        onCopyTransactionId = {},
        onOpenLink = {},
    )
}
