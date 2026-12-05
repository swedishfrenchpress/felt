package com.swedishfrenchpress.felt.Core.Navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationManagerTest {
    @Test
    fun aBitcoinLinkWaitsForTheShell() {
        val manager = NavigationManager()
        manager.handleDeepLink(" bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.001 ")
        assertEquals(
            "bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.001",
            manager.pendingDeepLink.value,
        )
        manager.consumeDeepLink()
        assertNull(manager.pendingDeepLink.value)
    }

    @Test
    fun theSchemeIsCaseInsensitive() {
        val manager = NavigationManager()
        manager.handleDeepLink("BITCOIN:BC1QCR8TE4KR609GCAWUTMRZA0J4XV80JY8Z306FYU")
        assertEquals("BITCOIN:BC1QCR8TE4KR609GCAWUTMRZA0J4XV80JY8Z306FYU", manager.pendingDeepLink.value)
    }

    @Test
    fun anyOtherLinkIsIgnored() {
        val manager = NavigationManager()
        listOf("cashu:cashuA-test-token", "lightning:lnbc1", "https://example.com", "", null).forEach {
            manager.handleDeepLink(it)
            assertNull(manager.pendingDeepLink.value)
        }
    }
}
