package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A round with the server is allowed a base wait plus a second for every
 * address asked about so far, so a large wallet that keeps moving is given
 * the time to ask about them all (iOS `ServerDeadlineTests`).
 */
class ServerDeadlineTest {
    @Test
    fun aRoundsWaitGrowsWithTheAddressesAskedAbout() {
        assertEquals(30_000L, BdkWalletEngine.allowanceMs(baseMs = 30_000L, scripts = 0))
        assertEquals(34_000L, BdkWalletEngine.allowanceMs(baseMs = 30_000L, scripts = 4))
        assertEquals(660_000L, BdkWalletEngine.allowanceMs(baseMs = 60_000L, scripts = 600))
    }
}
