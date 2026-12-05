package com.swedishfrenchpress.felt.Core.CDK

import com.swedishfrenchpress.felt.Core.toDomainUnit
import com.swedishfrenchpress.felt.Models.ReceiveTokenPreview
import com.swedishfrenchpress.felt.Models.TokenInfo
import org.cashudevkit.TokenData

internal fun TokenData.toReceiveTokenPreview(): ReceiveTokenPreview {
    val fee = requireNotNull(redeemFee) { "The mint's receive fee is not available. Try again." }.value
    require(fee <= Long.MAX_VALUE.toULong() && value.value <= Long.MAX_VALUE.toULong()) {
        "The mint returned an invalid receive amount or fee."
    }
    return ReceiveTokenPreview(
        info = TokenInfo(value.value.toLong(), mintUrl.url, unit.toDomainUnit(), memo, proofs.size),
        fee = fee.toLong(),
    )
}
