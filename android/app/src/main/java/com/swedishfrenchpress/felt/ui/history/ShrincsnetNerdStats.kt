package com.swedishfrenchpress.felt.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsSigning
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsTransactionDetails
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsWalletDetails
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsnetBroadcaster
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsnetReading
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.vault.Disclosure
import com.swedishfrenchpress.felt.ui.vault.NerdFactRow
import com.swedishfrenchpress.felt.ui.vault.alignedToText
import com.swedishfrenchpress.felt.ui.vault.grouped
import com.swedishfrenchpress.felt.ui.vault.twoDecimals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.max

/** Test tags, as the iPhone app's accessibility identifiers. */
internal object ShrincsnetTags {
    const val Section = "shrincsnet-check"
    const val LookAgain = "shrincsnet-look-again"
    const val NerdStats = "shrincsnet-nerd-stats"
    const val CopyJson = "shrincsnet-copy-json"
    const val ExplorerLink = "shrincsnet-explorer-link"
    const val ReceiptRow = "transaction-detail-shrincs"
}

/**
 * Everything felt and SHRINCSnet know about a SHRINCSnet payment, for
 * whoever wants it, under Checked by SHRINCSnet as Espresso's Statistics for
 * nerds is under its check (iOS `ShrincsnetNerdStats`): the payment, the
 * lock, the signature, its footprint beside a Taproot payment, and what
 * SHRINCSnet's explorer read.
 */
@Composable
internal fun ShrincsnetNerdStats(
    transaction: WalletTransaction,
    details: ShrincsTransactionDetails,
    wallet: ShrincsWalletDetails?,
    reading: ShrincsnetReading?,
    useBitcoinSymbol: Boolean,
    startsOpen: Boolean = false,
) {
    var isOpen by rememberSaveable { mutableStateOf(startsOpen) }
    val formatter = remember { AmountFormatter() }
    val uses24HourClock = DateDisplay.systemUses24HourClock
    val dates = remember(uses24HourClock) { DateDisplay() }
    val groups = remember(transaction, details, wallet, reading, useBitcoinSymbol, dates) {
        shrincsnetNerdGroups(
            transaction = transaction,
            details = details,
            wallet = wallet,
            reading = reading,
            sats = { formatter.formatWalletSats(it, useBitcoinSymbol) },
            dates = dates,
        )
    }
    val copy = rememberCopyAction()
    val context = LocalContext.current
    Disclosure(
        isOpen = isOpen,
        onToggle = { isOpen = !isOpen },
        headerPadding = PaddingValues(vertical = 12.dp),
        modifier = Modifier.testTag(ShrincsnetTags.NerdStats),
        header = {
            Text(
                text = "Statistics for nerds",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
    ) {
        Column(modifier = Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            groups.forEach { group ->
                Column {
                    Text(
                        text = group.title,
                        style = FeltTheme.type.metadata,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    group.rows.forEach { NerdFactRow(it.label, it.value, it.isCode) }
                    if (group.note != null) {
                        Text(
                            text = group.note,
                            style = FeltTheme.type.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ShrincsnetSources.forEach { (title, url) ->
                    GhostButton(
                        text = title,
                        onClick = { runCatching { context.openInBrowser(url) } },
                        context = TextButtonContext.Compact,
                        modifier = Modifier.alignedToText(),
                    )
                }
                GhostButton(
                    text = "Copy these as JSON",
                    onClick = {
                        copy(shrincsnetDetailsJson(transaction, details, reading), "Copied the payment's details")
                    },
                    context = TextButtonContext.Compact,
                    modifier = Modifier.alignedToText().testTag(ShrincsnetTags.CopyJson),
                )
            }
        }
    }
}

/** Where SHRINCS and SHRINCSnet are written up. */
private val ShrincsnetSources = listOf(
    "SHRINCS, draft BIP 363" to "https://github.com/bitcoin/bips/pull/2407",
    "Hashstone, the network's rules" to "https://hashstone.org/",
    "SHRINCSnet" to "https://shrincsnet.com",
)

internal data class ShrincsStatRow(val label: String, val value: String, val isCode: Boolean = false)

internal data class ShrincsStatGroup(val title: String, val rows: List<ShrincsStatRow>, val note: String? = null)

internal fun shrincsnetNerdGroups(
    transaction: WalletTransaction,
    details: ShrincsTransactionDetails,
    wallet: ShrincsWalletDetails?,
    reading: ShrincsnetReading?,
    sats: (Long) -> String,
    dates: DateDisplay,
): List<ShrincsStatGroup> {
    val result = mutableListOf<ShrincsStatGroup>()
    val isOutgoing = details.spends.isNotEmpty()

    val payment = mutableListOf(ShrincsStatRow("Transaction ID", transaction.id, isCode = true))
    (reading?.height ?: transaction.confirmedHeight)?.let { payment += ShrincsStatRow("Block", grouped(it)) }
    (reading?.blockTimeSeconds?.times(1000) ?: transaction.confirmedAtMillis)?.let {
        payment += ShrincsStatRow("Block time", dates.dateAndTimeWithSeconds(it))
    }
    if (isOutgoing) payment += ShrincsStatRow("Inputs", grouped(details.spends.size.toLong()))
    payment += ShrincsStatRow("Outputs", grouped(details.outputs.toLong()))
    if (isOutgoing && transaction.fee > 0) {
        val rate = transaction.fee.toDouble() / max(details.vsize, 1L).toDouble()
        payment += ShrincsStatRow("Fee", "${sats(transaction.fee)} at ${twoDecimals(rate)} sat/vB")
    }
    result += ShrincsStatGroup("The payment", payment)

    val lock = mutableListOf(ShrincsStatRow("Address type", "Pay-to-Merkle-Root"))
    wallet?.address?.let { lock += ShrincsStatRow("Address", it, isCode = true) }
    lock += ShrincsStatRow("Leaf 0xc2", "SHRINCS")
    result += ShrincsStatGroup(
        "The lock",
        lock,
        note = "Coins at this address can be spent only with a SHRINCS signature. There is no other key. " +
            "These are the rules SHRINCSnet took up when it restarted on December 23, 2026; they are a draft and may change.",
    )

    if (isOutgoing) {
        val signature = mutableListOf<ShrincsStatRow>()
        val many = details.spends.size > 1
        details.spends.forEachIndexed { index, spend ->
            val counter = details.counters.getOrNull(index)
            signature += ShrincsStatRow(if (many) "Input ${index + 1}" else "Kind", ShrincsReceipt.signatureKind(spend))
            signature += ShrincsStatRow("Size", "${grouped(spend.signatureBytes.toLong())} bytes")
            signature += ShrincsStatRow("Leaf", ShrincsReceipt.leafName(spend.leaf))
            ShrincsReceipt.compactNumber(spend, counter)?.let {
                signature += ShrincsStatRow("Compact signature", "$it of 65")
            }
            spend.leafDepth?.let { depth ->
                val side = if (spend.leafIndex == 0L) "left" else "right"
                signature += ShrincsStatRow("Its leaf", "$depth ${if (depth == 1) "level" else "levels"} down, $side")
            }
        }
        wallet?.signing?.let { signature += ShrincsStatRow("Compact ones left", shrincsCompactLeft(it)) }
        val note = if (details.spends.all { it.kind == "stateful" }) {
            "A compact signature uses one of the key's 65 one-time slots. This phone counts them, and writes the " +
                "count down before it signs, so no slot is used twice."
        } else {
            "A stateless signature needs no count, so it is always safe, but it is about ten times the size. " +
                "Words restored from a backup sign this way, since another phone may have used their slots."
        }
        result += ShrincsStatGroup(if (many) "The signatures" else "The signature", signature, note)

        val ordinary = ShrincsReceipt.taprootSize(inputs = details.spends.size, outputs = details.outputs)
        result += ShrincsStatGroup(
            "Footprint",
            listOf(
                ShrincsStatRow("This payment", "${grouped(details.vsize)} vB"),
                ShrincsStatRow("As a Taproot payment", "About ${grouped(ordinary.toLong())} vB"),
                ShrincsStatRow("Ratio", ShrincsReceipt.times(details.vsize, ordinary)),
            ),
            note = "Beside an ordinary Taproot payment with the same inputs and outputs. The fee grows with the size.",
        )
    } else {
        wallet?.signing?.let { signing ->
            result += ShrincsStatGroup(
                "Spending it",
                listOf(
                    ShrincsStatRow("Next signature", if (signing.kind == ShrincsSigning.Kind.Stateful) "Compact (stateful)" else "Stateless"),
                    ShrincsStatRow("Size", "${grouped(signing.nextSignatureBytes.toLong())} bytes"),
                    ShrincsStatRow("Compact ones left", shrincsCompactLeft(signing)),
                ),
            )
        }
    }

    if (reading != null) {
        val read = mutableListOf<ShrincsStatRow>()
        if (reading.spends.isEmpty()) {
            read += ShrincsStatRow("Spends", "None from a P2MR address")
        } else {
            reading.spends.forEachIndexed { index, spend ->
                read += ShrincsStatRow(if (reading.spends.size > 1) "Input ${index + 1}" else "Spent through", spend, isCode = true)
            }
        }
        if (reading.keyTypes.isNotEmpty()) {
            read += ShrincsStatRow("Keys", reading.keyTypes.joinToString(", "), isCode = true)
        }
        read += ShrincsStatRow("P2MR outputs", grouped(reading.p2mrOutputs.toLong()))
        read += ShrincsStatRow("Read with", "get_transaction", isCode = true)
        read += ShrincsStatRow("Address", ShrincsnetBroadcaster.ENDPOINT, isCode = true)
        result += ShrincsStatGroup("SHRINCSnet's reading", read)
    }
    return result
}

/** "64 of 65", "None", or "None for restored words". */
internal fun shrincsCompactLeft(signing: ShrincsSigning): String = when (signing.kind) {
    ShrincsSigning.Kind.Stateful -> "${signing.statefulLeft} of 65"
    ShrincsSigning.Kind.Exhausted -> "None"
    ShrincsSigning.Kind.Stateless -> "None for restored words"
}

private val prettyJson = Json {
    prettyPrint = true
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    prettyPrintIndent = "  "
}

/** The payment's SHRINCS details and SHRINCSnet's reading, keys sorted, as the iPhone copies them. */
internal fun shrincsnetDetailsJson(
    transaction: WalletTransaction,
    details: ShrincsTransactionDetails,
    reading: ShrincsnetReading?,
): String {
    val entries = buildJsonObject {
        put("txid", transaction.id)
        (reading?.height ?: transaction.confirmedHeight)?.let { put("height", it) }
        put("vsize", details.vsize)
        put("outputs", details.outputs)
        put(
            "spends",
            buildJsonArray {
                details.spends.forEach { spend ->
                    add(
                        buildJsonObject {
                            put("leaf", spend.leaf)
                            put("signatureBytes", spend.signatureBytes)
                            put("kind", spend.kind)
                            spend.leafDepth?.let { put("leafDepth", it) }
                            spend.leafIndex?.let { put("leafIndex", it) }
                        },
                    )
                }
            },
        )
        put("counters", JsonArray(details.counters.map { JsonPrimitive(it) }))
        put("paysShrincsAddress", details.paysShrincsAddress)
        if (reading != null) {
            put(
                "shrincsnet",
                buildJsonObject {
                    reading.height?.let { put("height", it) }
                    put("spends", JsonArray(reading.spends.map { JsonPrimitive(it) }))
                    put("keyTypes", JsonArray(reading.keyTypes.map { JsonPrimitive(it) }))
                    put("p2mrOutputs", reading.p2mrOutputs)
                },
            )
        }
    }
    return prettyJson.encodeToString(JsonElement.serializer(), sortedKeys(entries))
}

private fun sortedKeys(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> JsonObject(element.entries.sortedBy { it.key }.associate { it.key to sortedKeys(it.value) })
    is JsonArray -> JsonArray(element.map(::sortedKeys))
    else -> element
}
