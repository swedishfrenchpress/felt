package com.swedishfrenchpress.felt.ui.vault

import java.text.NumberFormat
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import com.swedishfrenchpress.felt.Core.Vault.VaultKeySource
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.vaultkit.VaultLevel

/**
 * What is happening to the vault right now and what to expect next, in plain
 * words, for each stage. The facts are Espresso's design (PQSB) as felt uses
 * it: 79 secrets behind the vault's address, nine shown to spend it, a search
 * for the one transaction they fit.
 *
 * The words are the iPhone app's (`VaultExplainer.swift`), with "your phone"
 * where it says "your iPhone".
 */
object VaultExplainer {
    /**
     * Espresso's own explorer: every vault spend it finds on Bitcoin, each
     * one checked again by them. A source that is not this app. It lists
     * Bitcoin's main network only.
     */
    const val PUBLIC_LIST_URL = "https://quantum.espressosys.com"

    /**
     * Their page for one vault spend: the list opens straight on it, with
     * the checks they ran. Their page takes the transaction ID after a `#`.
     */
    fun publicListUrl(spendId: String?): String =
        if (spendId.isNullOrEmpty()) PUBLIC_LIST_URL else "$PUBLIC_LIST_URL/#$spendId"

    fun publicListLabel(hasSpend: Boolean): String =
        if (hasSpend) "Your spend on Espresso's explorer" else "Espresso's public list of vault spends"

    /** The words under the link to it, for the stage the vault is in. */
    fun publicListNote(stage: VaultStatus.Stage?): String = when (stage) {
        VaultStatus.Stage.MovingOut ->
            "Espresso Systems, who designed the vault, list every vault spend they find on Bitcoin and check each one again. Yours should appear there once it is in a block."
        VaultStatus.Stage.MovedOut ->
            "Espresso Systems, who designed the vault, list every vault spend they find on Bitcoin and check each one again. Yours should be among them within a day."
        else ->
            "Espresso Systems, who designed the vault, list every vault spend they find on Bitcoin and check each one again. It is a record that does not come from this app."
    }

    /**
     * The line under the amount while the found spend is handed to the
     * network. It is called on its way only once the server has taken it.
     */
    const val SENDING_LINE = "Sending to the network"

    /** What a person has to know before the first time, tailored to the chosen security level. */
    fun beforeFirstUse(level: VaultLevel): List<VaultFact> = when (level) {
        VaultLevel.LEVEL_80 -> listOf(
            VaultFact(
                mark = VaultFact.Mark.Text("7×"),
                title = "Moving back costs more",
                detail = "About seven ordinary payments' worth of network fee. Same at every level.",
            ),
            VaultFact(
                mark = VaultFact.Mark.Clock,
                title = "Moving back takes minutes",
                detail = "Your phone tries about 3.7 billion transactions on average until nine of the vault's 79 secrets fit. You can pause and resume.",
            ),
            VaultFact(
                mark = VaultFact.Mark.Exclamation,
                title = "Experimental (Level 80)",
                detail = "Espresso's default: 256× harder to forge per try (1 in 2⁸⁰) while your spend waits for a block. Still new and unaudited — only use an amount you could lose.",
            ),
        )
        VaultLevel.LEVEL_64, VaultLevel.LEVEL_72 -> listOf(
            VaultFact(
                mark = VaultFact.Mark.Text("7×"),
                title = "Moving back costs more",
                detail = "About seven ordinary payments' worth of network fee. Same at every level.",
            ),
            VaultFact(
                mark = VaultFact.Mark.Clock,
                title = "Moving back takes seconds",
                detail = "Your phone tries about 14.5 million transactions on average until nine of the vault's 79 secrets fit.",
            ),
            VaultFact(
                mark = VaultFact.Mark.Exclamation,
                title = "Experimental (Level 72)",
                detail = "New and unaudited, and lighter than Espresso's default (1 in 2⁷² per try while your spend waits for a block), so opening takes seconds. Only use an amount you could lose.",
            ),
        )
    }

    /** Default facts for level 72. */
    val beforeFirstUse: List<VaultFact> = beforeFirstUse(VaultLevel.LEVEL_72)

    fun facts(status: VaultStatus, formatSats: (Long) -> String): List<VaultFact> {
        val fee = formatSats(status.fee)
        val back = formatSats(status.received)
        val tries = triesText(status.expectedTries)

        val isTrezor = status.keySource == VaultKeySource.Trezor
        val keyOwner = if (isTrezor) status.trezorDeviceName ?: "your Trezor" else "your 12 words"

        return when (status.stage) {
            VaultStatus.Stage.MovingIn -> listOf(
                VaultFact(
                    mark = VaultFact.Mark.Clock,
                    title = "Your bitcoin is on its way in",
                    detail = "This is an ordinary payment from your wallet to the vault's address. It is waiting for a miner to put it in a block, which takes about ten minutes when the fee is right.",
                ),
                VaultFact(
                    mark = VaultFact.Mark.Lock,
                    title = "The vault is locked by hashes",
                    detail = if (isTrezor) {
                        "Its address stands for a script that holds the fingerprints of 79 secrets. Only $keyOwner can work those secrets out, and this phone holds no keys for the vault. The lock is mostly hashes: its one ordinary signature stays hidden until you move the bitcoin back, and is not enough on its own to take it."
                    } else {
                        "Its address stands for a script that holds the fingerprints of 79 secrets. Only your 12 words can work those secrets out. The lock is mostly hashes: its one ordinary signature stays hidden until you move the bitcoin back, and is not enough on its own to take it."
                    },
                ),
                VaultFact(
                    mark = VaultFact.Mark.Check,
                    title = "What happens next",
                    detail = "Once the payment is in a block, the vault is protected and you can move the bitcoin back whenever you like. You can leave felt in the meantime. Nothing here needs you.",
                ),
            )
            VaultStatus.Stage.Protected -> listOf(
                VaultFact(
                    mark = VaultFact.Mark.Lock,
                    title = "Your bitcoin is in the vault",
                    detail = if (isTrezor) {
                        "It can only be moved by showing nine of the vault's 79 secrets, and only $keyOwner can work them out. This phone holds no keys for this vault."
                    } else {
                        "It can only be moved by showing nine of the vault's 79 secrets, and only your 12 words can work them out."
                    },
                ),
                VaultFact(
                    mark = VaultFact.Mark.Hidden,
                    title = "Hidden until you move it back",
                    detail = "The vault's lock is written out on the chain only when it is opened, so until then no one can inspect it, not even Espresso Systems, who designed it. That is part of what keeps it safe. Espresso can check it once you move the bitcoin back.",
                ),
                VaultFact(
                    mark = VaultFact.Mark.Search,
                    title = "Moving back starts with a search",
                    detail = "Which nine secrets are needed depends on the exact transaction, so your phone tries transactions until it finds one that nine of them fit: $tries tries on average. Then it sends that one.",
                ),
                VaultFact(
                    mark = VaultFact.Mark.Text("7×"),
                    title = if (status.fee > 0) "It will cost about $fee" else "It costs more than a normal payment",
                    detail = "The transaction that opens the vault is about seven times the size of an ordinary one. Its fee is set generously up front, because it cannot be raised later.",
                ),
                VaultFact(
                    mark = VaultFact.Mark.Text("1×"),
                    title = "Everything moves back at once",
                    detail = "A vault is used a single time. The next time you move bitcoin in, felt makes a new one.",
                ),
            )
            is VaultStatus.Stage.Opening -> listOf(
                VaultFact(
                    mark = VaultFact.Mark.Search,
                    title = "Your phone is searching",
                    detail = "It changes a counter inside the transaction, which changes nothing about where the bitcoin goes, and checks whether nine of the vault's secrets fit. It takes $tries tries on average. Some searches take a few times longer; that is luck, not a fault.",
                ),
                VaultFact(
                    mark = VaultFact.Mark.Hand,
                    title = "Nothing has been sent yet",
                    detail = if (status.level == VaultLevel.LEVEL_80) {
                        "Pause is safe. Your progress is saved so you can pick up right here later."
                    } else {
                        "Cancel is safe. The bitcoin stays in the vault and you can start again."
                    },
                ),
            )
            VaultStatus.Stage.Sending -> listOf(
                VaultFact(
                    mark = VaultFact.Mark.Clock,
                    title = "Sending it to the network",
                    detail = "Your phone found the one transaction that opens the vault and is handing it to the network. Until the network takes it, the bitcoin is still in the vault. If the network cannot be reached, the same transaction is sent the next time.",
                ),
            )
            VaultStatus.Stage.MovingOut -> listOf(
                VaultFact(
                    mark = VaultFact.Mark.Clock,
                    title = "The vault's payment is on the network",
                    detail = if (status.fee > 0) {
                        "It is waiting for a block. $back will arrive in your wallet: what the vault held, less the $fee fee."
                    } else {
                        "It is waiting for a block. The bitcoin arrives in your wallet when it gets one."
                    },
                ),
                VaultFact(
                    mark = VaultFact.Mark.LockOpen,
                    title = "Nine secrets are now public",
                    detail = "They were shown to open the vault, and they fit this one transaction. To send the bitcoin anywhere else, someone would need another transaction the same nine fit. The odds of that are about one in ${oddsText(status.forgeryBits)} for each try, and they only have until this payment is in a block.",
                ),
                VaultFact(
                    mark = VaultFact.Mark.Check,
                    title = "What happens next",
                    detail = "When it is in a block, the bitcoin is ordinary bitcoin in your wallet again and this vault is used up. If it takes long, fees have risen since it was sent; it goes through when they come back down.",
                ),
            )
            VaultStatus.Stage.MovedOut -> listOf(
                VaultFact(
                    mark = VaultFact.Mark.Check,
                    title = "Back in your wallet",
                    detail = "The bitcoin is ordinary bitcoin again, and this vault is used up. felt makes a new vault the next time you move bitcoin in.",
                ),
            )
        }
    }

    /** "about 14 million", "about 3.7 billion". */
    fun triesText(tries: Double): String {
        if (tries >= 1_000_000_000) return "about ${oneDecimalAtMost(tries / 1_000_000_000)} billion"
        if (tries >= 1_000_000) return "about ${floor(tries / 1_000_000).toLong()} million"
        return "about ${NumberFormat.getIntegerInstance().format((tries / 1_000).toLong())} thousand"
    }

    /** Two to the power of [bits], said in words a person can hold. */
    fun oddsText(bits: Double): String {
        val names = listOf(
            "", "thousand", "million", "billion", "trillion", "quadrillion", "quintillion",
            "sextillion", "septillion", "octillion", "nonillion",
        )
        val digits = bits * log10(2.0)
        val group = minOf((digits / 3).toInt(), names.size - 1)
        val lead = 10.0.pow(digits - group * 3)
        val number = if (lead >= 10) lead.roundToLong().toString() else oneDecimalAtMost(lead)
        return if (group == 0) number else "$number ${names[group]}"
    }

    /** "16 min late", "2 h late". */
    fun lateText(minutes: Long): String = if (minutes < 90) "$minutes min late" else "${minutes / 60} h late"

    private fun oneDecimalAtMost(value: Double): String =
        NumberFormat.getNumberInstance().apply {
            minimumFractionDigits = 0
            maximumFractionDigits = 1
        }.format(value)
}
