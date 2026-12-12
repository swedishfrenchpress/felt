package com.swedishfrenchpress.felt.ui.vault

import com.swedishfrenchpress.felt.ui.debug.CatalogDataStore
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import com.swedishfrenchpress.felt.Core.Vault.VaultSearchBoard
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.Vault.VaultShortfall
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
    /** The wallet holds too little: Move bitcoin in opens Not Enough to Move In. */
    IntroShort("vault-intro-short"),
    /** First mainnet move in: Move bitcoin in opens the experimental-vault disclaimer. */
    Disclaimer("vault-disclaimer"),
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
    /**
     * A wallet short of the vault's minimum and the fee of moving in. Empty:
     * nothing in the wallet and no fee known. Worst: a fee spike.
     */
    fun shortfall(data: SampleActivity): VaultShortfall = when (data) {
        SampleActivity.Empty -> VaultShortfall(least = VaultManager.LEAST_AMOUNT, held = 0L, moveInFee = null)
        SampleActivity.Worst -> VaultShortfall(least = 1_590_000L, held = 1_589_999L, moveInFee = 81_090L)
        else -> VaultShortfall(least = VaultManager.LEAST_AMOUNT, held = 7_420L, moveInFee = 612L)
    }

    private const val TXID = "6fff3c1d0a2b4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5a59f"
    private const val ADDRESS = "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f"
    private const val MINUTE = 60_000L

    /** The newest block on the made-up chain. */
    const val TIP = SampleActivityData.SAMPLE_TIP

    /** A payment in at the top of a fee spike. */
    private const val SPIKE_FEE = 4_180_000L

    /** A payment stuck for three days. */
    private const val STUCK_MINUTES = 3 * 24 * 60L

    fun status(
        stage: VaultStatus.Stage,
        nowMillis: Long,
        sentMinutesAgo: Long? = null,
        tip: Long = TIP,
        data: SampleActivity = SampleActivity.Demo,
    ): VaultStatus {
        val waits = stage == VaultStatus.Stage.MovingIn || stage == VaultStatus.Stage.MovingOut
        // Worst: everything there is, moved at the top of a fee spike. One:
        // the least a vault takes. Empty: no fee known, no wait known. Many:
        // waiting for days, or locked a thousand blocks ago (iOS `VaultSamples`).
        val amount = when (data) {
            SampleActivity.Worst -> SampleActivityData.ALL_THE_BITCOIN
            SampleActivity.One -> 10_000L
            else -> 15_000L
        }
        val fee = when (data) {
            SampleActivity.Worst -> 530_000L
            SampleActivity.Empty -> 0L
            else -> 2_122L
        }
        val ago = if (data == SampleActivity.Huge) STUCK_MINUTES else sentMinutesAgo ?: 4L
        val held = if (data == SampleActivity.Huge) 1_000L else 1L
        // The vault's blocks on the made-up chain: in a block ago, back in the newest.
        val inHeight = when (stage) {
            VaultStatus.Stage.MovingIn -> null
            VaultStatus.Stage.Protected, is VaultStatus.Stage.Opening, VaultStatus.Stage.Sending -> tip - held
            VaultStatus.Stage.MovingOut -> tip - held - 1
            VaultStatus.Stage.MovedOut -> tip - held - 2
        }
        return VaultStatus(
            stage = stage,
            payment = if (waits) {
                VaultStatus.Payment(
                    id = TXID,
                    sentAtMillis = nowMillis - ago * MINUTE,
                    fee = when {
                        data == SampleActivity.Empty -> 0L
                        stage != VaultStatus.Stage.MovingIn -> fee
                        data == SampleActivity.Worst -> SPIKE_FEE
                        else -> 153L
                    },
                    usualWaitMillis = (10 * MINUTE).takeIf { data != SampleActivity.Empty },
                )
            } else {
                null
            },
            spendId = TXID.takeIf { stage == VaultStatus.Stage.MovingOut || stage == VaultStatus.Stage.MovedOut },
            amount = amount,
            fee = fee,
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
    // Flipped by the debug picker at the bottom of the screen.
    val data = CatalogDataStore.data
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
        useBitcoinSymbol = useBitcoinSymbol,
    )

    @Composable
    fun vault(
        status: VaultStatus,
        notice: String? = null,
        tip: Long = VaultSamples.TIP,
        search: VaultSearchBoard? = null,
    ) = VaultView(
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
        search = search,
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
                val status = stage?.let { VaultSamples.status(it, now, data = data) }
                VaultRow(status = status, amount = status?.let { sats(it.amount) }, amountHidden = false, onClick = {})
            }
            VaultRow(
                status = VaultSamples.status(VaultStatus.Stage.Protected, now, data = data),
                amount = sats(VaultSamples.status(VaultStatus.Stage.Protected, now, data = data).amount),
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
        VaultCatalogPage.IntroShort -> intro(VaultWay.NotEnough(VaultSamples.shortfall(data)))
        VaultCatalogPage.Disclaimer -> VaultIntroView(
            way = VaultWay.MoveIn,
            publicListUrl = VaultExplainer.publicListUrl(null),
            onClose = onClose,
            onMoveIn = {},
            onReceive = {},
            onOpenLink = {},
            useBitcoinSymbol = useBitcoinSymbol,
            requiresDisclaimer = true,
            onAcceptDisclaimer = {},
        )
        VaultCatalogPage.IntroWaiting -> intro(VaultWay.Waiting(VaultWay.WAITING_NOTE))
        VaultCatalogPage.MovingIn -> vault(VaultSamples.status(VaultStatus.Stage.MovingIn, now, data = data))
        VaultCatalogPage.MovingInLate ->
            vault(VaultSamples.status(VaultStatus.Stage.MovingIn, now, sentMinutesAgo = 26L, data = data))
        VaultCatalogPage.Protected -> vault(VaultSamples.status(VaultStatus.Stage.Protected, now, data = data))
        VaultCatalogPage.ProtectedNotice ->
            vault(VaultSamples.status(VaultStatus.Stage.Protected, now, data = data), notice = VaultManager.NOT_KNOWN_SENT)
        VaultCatalogPage.Opening -> {
            val openingTries = if (data == SampleActivity.Worst) 11_124_111_360L else 820_356_608L
            val openingElapsed = if (data == SampleActivity.Worst) 132.6 else 21.4
            vault(
                status = VaultSamples.status(VaultStatus.Stage.Opening(tries = openingTries), now, data = data),
                search = VaultSearchBoard(
                    lanes = listOf(8, 7, 8, 7, 8, 7),
                    tries = openingTries,
                    elapsedSeconds = openingElapsed,
                    triesPerSecond = 83_900_000.0,
                    foundBy = null,
                ),
            )
        }
        VaultCatalogPage.Sending -> vault(VaultSamples.status(VaultStatus.Stage.Sending, now, data = data))
        VaultCatalogPage.MovingOut -> vault(VaultSamples.status(VaultStatus.Stage.MovingOut, now, data = data))
        VaultCatalogPage.MovedOut -> vault(VaultSamples.status(VaultStatus.Stage.MovedOut, now, data = data))
        VaultCatalogPage.Guarding ->
            vault(VaultSamples.status(VaultStatus.Stage.Protected, now, data = data), tip = VaultSamples.TIP + 4)
        VaultCatalogPage.Settled ->
            vault(VaultSamples.status(VaultStatus.Stage.MovedOut, now, data = data), tip = VaultSamples.TIP + 4)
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
    var search by remember { mutableStateOf<VaultSearchBoard?>(null) }
    var pausedTries by remember { mutableStateOf<Long?>(null) }
    var priorElapsed by remember { mutableStateOf(0.0) }
    var clock by remember { mutableStateOf<Job?>(null) }
    var visit by remember { mutableIntStateOf(0) }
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
    val sample = VaultSamples.status(current, now, tip = tip, data = CatalogDataStore.data).let { status ->
        status.copy(
            payment = status.payment?.copy(sentAtMillis = sentAt),
            pausedTries = pausedTries.takeIf { current == VaultStatus.Stage.Protected },
            inHeight = inHeight,
            outHeight = tip.takeIf { current == VaultStatus.Stage.MovedOut },
        )
    }
    // Back to Home leaves the screen: here it opens the vault afresh, as a
    // second visit would, or after a finished move, starts again.
    key(visit) {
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
                    val laneCount = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
                    val lanes = IntArray(laneCount)
                    val resumedFrom = pausedTries ?: 0L
                    val resumedElapsed = priorElapsed
                    var tries = 0L
                    val startedAt = System.currentTimeMillis()
                    search = VaultSearchBoard(
                        lanes = lanes.toList(),
                        tries = 0L,
                        resumedFrom = resumedFrom,
                        elapsedSeconds = 0.0,
                        priorElapsedSeconds = resumedElapsed,
                        triesPerSecond = 83_900_000.0,
                        foundBy = null,
                    )
                    stage = VaultStatus.Stage.Opening(resumedFrom)
                    repeat(24) { step ->
                        delay(180)
                        val idx = step % laneCount
                        lanes[idx] += 1
                        lanes[(idx + 2) % laneCount] += if (step % 2 == 0) 1 else 0
                        tries += 10_500_000L + (0L until 1_000_000L).random()
                        val elapsed = (System.currentTimeMillis() - startedAt) / 1000.0
                        search = VaultSearchBoard(
                            lanes = lanes.toList(),
                            tries = tries,
                            resumedFrom = resumedFrom,
                            elapsedSeconds = elapsed,
                            priorElapsedSeconds = resumedElapsed,
                            triesPerSecond = 83_900_000.0,
                            foundBy = null,
                        )
                        stage = VaultStatus.Stage.Opening(resumedFrom + tries)
                    }
                    val winner = laneCount / 2
                    lanes[winner] += 1
                    pausedTries = null
                    priorElapsed = 0.0
                    search = VaultSearchBoard(
                        lanes = lanes.toList(),
                        tries = tries,
                        resumedFrom = resumedFrom,
                        elapsedSeconds = (System.currentTimeMillis() - startedAt) / 1000.0,
                        priorElapsedSeconds = resumedElapsed,
                        triesPerSecond = 83_900_000.0,
                        foundBy = winner,
                    )
                    stage = VaultStatus.Stage.Sending
                    delay(600)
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
                val active = search
                if (active != null && active.totalTries > 0L) {
                    pausedTries = active.totalTries
                    priorElapsed = active.totalElapsedSeconds
                }
                search = null
                stage = VaultStatus.Stage.Protected
            },
            onDone = {
                if (current == VaultStatus.Stage.MovedOut) {
                    clock?.cancel()
                    search = null
                    pausedTries = null
                    priorElapsed = 0.0
                    stage = null
                } else {
                    visit += 1
                }
            },
            onCopyTransactionId = {},
            onOpenLink = {},
            search = search,
        )
    }
}
