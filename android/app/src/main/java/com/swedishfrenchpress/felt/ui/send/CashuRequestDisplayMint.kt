package com.swedishfrenchpress.felt.ui.send

import com.swedishfrenchpress.felt.Core.CashuPaymentRequestRoute
import com.swedishfrenchpress.felt.Core.CashuPaymentRequestSummary
import com.swedishfrenchpress.felt.Core.normalizedMintUrlForSelection
import com.swedishfrenchpress.felt.Core.selectMintForCashuPaymentRequest
import com.swedishfrenchpress.felt.Models.MintInfo

/** Select the mint shown by Send, including before an amount has been entered. */
internal fun cashuRequestDisplayMint(
    route: CashuPaymentRequestRoute?,
    request: CashuPaymentRequestSummary?,
    mints: List<MintInfo>,
    selectedMintUrl: String?,
    activeMintUrl: String?,
    fallbackMint: MintInfo?,
): MintInfo? = when (route) {
    is CashuPaymentRequestRoute.PayWithEcash -> route.mint
    is CashuPaymentRequestRoute.AcquireThenPay -> route.targetMintUrl?.let { target ->
        mints.firstOrNull { normalizedMintUrlForSelection(it.url) == normalizedMintUrlForSelection(target) }
    }
    CashuPaymentRequestRoute.MissingAmount -> request?.let {
        selectMintForCashuPaymentRequest(it, mints, selectedMintUrl, activeMintUrl, amountSats = null)
    }
    else -> fallbackMint
}
