package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultSnapshot
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.ui.blocks.VaultReceiptGrid
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import java.util.Locale

const val VAULT_MOVE_COMPLETE_TAG = "vault-move-complete"

/**
 * The end of a vault move (iOS `VaultMoveFinish`): from the moment nothing is
 * left for the person to do, the vault screen says so on a screen of its own
 * (DESIGN.md, "Move complete").
 *
 * The vault's padlock lights row by row in its cells, open for a move out and
 * shut for a move in, dim until the bitcoin has fully landed. Under it "Move
 * complete", the amount and where it is, and one line saying there is nothing
 * to do and what is still happening. Whatever is still being checked sits
 * under that ([below]). The only button, Back to Home, belongs to the screen's bar.
 */
@Composable
fun VaultMoveFinish(
    movingOut: Boolean,
    landed: Boolean,
    words: VaultFinishWords,
    modifier: Modifier = Modifier,
    below: (@Composable () -> Unit)? = null,
) {
    val reduceMotion = rememberReducedMotion()
    val swap = if (reduceMotion) CashuMotion.reducedFade<Float>() else CashuMotion.crossFade()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp)
            .widthIn(max = 560.dp)
            .testTag(VAULT_MOVE_COMPLETE_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        VaultReceiptGrid(open = movingOut, settled = landed, modifier = Modifier.padding(top = 28.dp))
        Column(
            modifier = Modifier.padding(top = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "Move complete",
                style = CashuTheme.type.title,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            AnimatedContent(targetState = words.amountLine, transitionSpec = { fadeIn(swap) togetherWith fadeOut(swap) }, label = "finish-amount") {
                Text(
                    it,
                    style = MaterialTheme.typography.titleMedium.withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        AnimatedContent(
            targetState = words.line,
            transitionSpec = { fadeIn(swap) togetherWith fadeOut(swap) },
            label = "finish-line",
            modifier = Modifier.padding(top = 14.dp).widthIn(max = 320.dp),
        ) {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (below != null) {
            Column(Modifier.fillMaxWidth().padding(top = 32.dp)) { below() }
        }
    }
}

/** What a finish says: the amount and where it is, and the line under it. */
data class VaultFinishWords(
    /** "95,000 sat back on Liquid Testnet". */
    val amountLine: String,
    /** "Nothing left for you to do. …" */
    val line: String,
)

/** The Bitcoin vault's finish: when it shows and what it says (iOS `VaultView`'s finish). */
internal object VaultFinish {
    /**
     * Nothing is left for the person to do: a move out once its spend is
     * sent and the search's screen has gone (its block may take a while, and
     * felt keeps watching), and a move in once the payment in is sent. A
     * move in watched while the screen is open keeps its finish once it
     * locks, until the screen is left.
     */
    fun reached(stage: VaultStatus.Stage, showsSearch: Boolean, heldMoveIn: Boolean): Boolean = when (stage) {
        VaultStatus.Stage.MovingOut, VaultStatus.Stage.MovedOut -> !showsSearch
        VaultStatus.Stage.MovingIn -> true
        VaultStatus.Stage.Protected -> heldMoveIn
        is VaultStatus.Stage.Opening, VaultStatus.Stage.Sending -> false
    }

    /** A move out: the padlock drawn open. */
    fun movingOut(stage: VaultStatus.Stage): Boolean =
        stage == VaultStatus.Stage.MovingOut || stage == VaultStatus.Stage.MovedOut

    /** The bitcoin has fully landed: the padlock at full ink. */
    fun landed(stage: VaultStatus.Stage): Boolean =
        stage == VaultStatus.Stage.MovedOut || stage == VaultStatus.Stage.Protected

    /** Something is still on its way when the finish shows: worth a notification when it lands. */
    fun stillOnItsWay(stage: VaultStatus.Stage): Boolean =
        stage == VaultStatus.Stage.MovingOut || stage == VaultStatus.Stage.MovingIn

    fun words(status: VaultStatus, sats: (Long) -> String): VaultFinishWords {
        val nothing = VaultFinishTiming.NOTHING_TO_DO
        fun amount(value: Long, place: String) = "${sats(value)} $place"
        return when (status.stage) {
            VaultStatus.Stage.MovedOut -> {
                val block = status.outHeight?.let { " It is in block ${"%,d".format(Locale.getDefault(), it)}." } ?: ""
                VaultFinishWords(amountLine = amount(status.received, "back in your wallet"), line = nothing + block)
            }
            VaultStatus.Stage.MovingIn -> VaultFinishWords(
                amountLine = amount(status.amount, "on its way into the vault"),
                line = "$nothing It locks in the vault once it is in a Bitcoin block.",
            )
            VaultStatus.Stage.Protected -> VaultFinishWords(
                amountLine = amount(status.amount, "locked in the vault"),
                line = "$nothing It is behind the vault's lock.",
            )
            else -> VaultFinishWords(
                amountLine = amount(status.received, "on its way to your wallet"),
                line = "$nothing It is confirming on the Bitcoin network and will show in your balance shortly.",
            )
        }
    }
}

/** When both vaults move to their finish, and the words every finish starts with. */
internal object VaultFinishTiming {
    const val NOTHING_TO_DO = "Nothing left for you to do."

    /**
     * When a move reaches its finish on a screen that is open, the screen
     * moves to it this long later, once what was playing (the Liquid
     * vault's light reaching its key, the search's found cells) has been seen.
     */
    const val AFTER_THE_MOMENT_MS = 1_400L

    /** Opened this soon before the finish is reached, the screen counts as opened on it: shown at once. */
    const val OPENED_ON_IT_MS = 600L
}

/** The Liquid vault's finish: when it shows and what it says (iOS `ShrincsVaultView`'s finish). */
internal object ShrincsFinish {
    const val NOTHING_TO_DO = VaultFinishTiming.NOTHING_TO_DO

    /**
     * Nothing is left for the person to do: a move out once Liquid has the
     * spend in a block (and the picture has said so), and a move in once the
     * deposit is on its way. A move in watched while the screen is open keeps
     * its finish once it locks, until the screen is left. On mainnet a move
     * out is done with at its Liquid block ([inLiquidBlockOnMainnet]):
     * SideSwap may take hours more to pay, and felt keeps watching.
     */
    fun reached(
        stage: ShrincsVaultState.Stage,
        answered: Boolean,
        heldMoveIn: Boolean,
        inLiquidBlockOnMainnet: Boolean = false,
    ): Boolean = when (stage) {
        is ShrincsVaultState.Stage.Confirming -> inLiquidBlockOnMainnet
        is ShrincsVaultState.Stage.Confirmed -> answered
        ShrincsVaultState.Stage.Funding -> true
        ShrincsVaultState.Stage.Protected -> heldMoveIn
        else -> false
    }

    /** A move out: the padlock drawn open. */
    fun movingOut(stage: ShrincsVaultState.Stage): Boolean =
        stage is ShrincsVaultState.Stage.Confirming || stage is ShrincsVaultState.Stage.Confirmed

    /** The bitcoin has fully landed: the padlock at full ink. */
    fun landed(stage: ShrincsVaultState.Stage): Boolean =
        stage is ShrincsVaultState.Stage.Confirmed || stage == ShrincsVaultState.Stage.Protected

    /** Something is still on its way when the finish shows: worth a notification when it lands. */
    fun stillOnItsWay(stage: ShrincsVaultState.Stage): Boolean = !landed(stage)

    /** What the vault's finish says, from all the screen knows. */
    fun words(vault: ShrincsVaultSnapshot, sats: (Long) -> String): VaultFinishWords =
        words(vault.state, sats, shownSats = vault.shownSats, comingInSats = vault.comingInSats)

    /**
     * What the finish says. [shownSats] is what is moving back out, and
     * [comingInSats] what is on its way in, where the screen knows more than
     * the vault's own coin.
     */
    fun words(
        state: ShrincsVaultState,
        sats: (Long) -> String,
        shownSats: Long = state.amountSats,
        comingInSats: Long = state.amountSats,
    ): VaultFinishWords {
        val net = state.networkLabel
        fun amount(value: Long, place: String) = "${sats(value)} $place"
        return when (state.stage) {
            // Mainnet: in a Liquid block, while SideSwap sends the bitcoin back.
            is ShrincsVaultState.Stage.Confirming -> VaultFinishWords(
                amountLine = amount(shownSats, "on its way to your Bitcoin wallet"),
                line = "$NOTHING_TO_DO SideSwap is sending your bitcoin, and felt will tell you when it lands.",
            )
            // Mainnet: SideSwap has paid the bitcoin out.
            is ShrincsVaultState.Stage.Confirmed -> if (state.isMainnet) {
                VaultFinishWords(
                    amountLine = amount(state.btcPayoutSats ?: shownSats, "back in your Bitcoin wallet"),
                    line = "$NOTHING_TO_DO It is confirming on the Bitcoin network and will show in your balance shortly.",
                )
            } else {
                val block = state.confirmedHeight?.let { " in block ${"%,d".format(Locale.getDefault(), it)}" } ?: ""
                VaultFinishWords(
                    amountLine = amount(state.receivedSats, "back on $net"),
                    line = "$NOTHING_TO_DO $net confirmed it$block.",
                )
            }
            ShrincsVaultState.Stage.Protected -> VaultFinishWords(
                amountLine = amount(state.amountSats, "locked in the vault"),
                line = "$NOTHING_TO_DO It is held by SHRINCS on $net.",
            )
            else -> VaultFinishWords(
                amountLine = if (comingInSats > 0) amount(comingInSats, "on its way into the vault") else "On its way into the vault",
                line = if (state.isMainnet) {
                    "$NOTHING_TO_DO It locks into the vault once SideSwap sends it to Liquid."
                } else {
                    "$NOTHING_TO_DO It locks into the vault once the coins are in a Liquid block."
                },
            )
        }
    }
}
