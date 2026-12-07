package com.swedishfrenchpress.felt.ui.send

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequest
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount

/** Which face the Send sheet opens on. */
internal enum class SendSheetStep { SendTo, Review }

/**
 * A payment being put together. The shell holds it, because its pieces live
 * in three places: the amount on the Send tab, the address in the sheet, and
 * either of them arriving from the scanner or a `bitcoin:` link.
 */
@Stable
internal class SendFlowState {
    /** The keypad's raw entry, in bitcoin or fiat as the tab is showing it. */
    var amountRaw by mutableStateOf("")

    /** Max was used and the amount has not been edited since. */
    var usesMax by mutableStateOf(false)

    /** A checked address for this wallet's network; shown in the pinned To row. */
    var recipient by mutableStateOf<String?>(null)

    /** An amount a request asked for, waiting for the keypad to take it up. */
    var requestedAmountSats by mutableStateOf<Long?>(null)

    /**
     * "Enter an amount" was tapped on the empty state, so the keypad shows
     * although there is nothing to spend. Leaving the tab with nothing typed
     * lets go of it.
     */
    var entersAmount by mutableStateOf(false)

    /** What the open sheet is reviewing; null while the sheet is closed. */
    var review by mutableStateOf<SendAmount?>(null)

    /** A scanned, pasted or linked request: its address, and its amount when it has one. */
    fun accept(request: BitcoinRequest) {
        recipient = request.address
        request.amountSats?.let { amount ->
            requestedAmountSats = amount
            usesMax = false
        }
    }

    /** After a payment is sent: an empty tab for the next one. */
    fun clear() {
        amountRaw = ""
        usesMax = false
        recipient = null
        requestedAmountSats = null
        review = null
        entersAmount = false
    }
}
