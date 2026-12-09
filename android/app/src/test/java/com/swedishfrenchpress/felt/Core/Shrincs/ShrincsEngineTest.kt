package com.swedishfrenchpress.felt.Core.Shrincs

import org.junit.Assert.assertEquals
import org.junit.Test

class ShrincsEngineTest {
    /**
     * The same words make the same vault on the iPhone and on Android: this is
     * what CryptoKit's HKDF gives on the iPhone for the BIP-39 test words.
     */
    @Test
    fun theSeedIsTheOneTheIPhoneDerives() {
        val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        val seed = ShrincsEngine.deriveSeed(words.toByteArray(Charsets.UTF_8))
        assertEquals(
            "58516cab58decca7fcf964a869d12fbbbcf86bf95ed4647abfe3a644a75fe782fe8be4a4907cccd18169add266fc392c",
            seed.joinToString("") { "%02x".format(it) },
        )
    }

    @Test
    fun aSecondAccountMakesAnotherSeed() {
        val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".toByteArray()
        assert(!ShrincsEngine.deriveSeed(words, 0).contentEquals(ShrincsEngine.deriveSeed(words, 1)))
    }

    @Test
    fun theFallbackNeverReadsAsALeaf() {
        val state = ShrincsVaultState.testnetSample
        assertEquals(ShrincsPath.Stateful(1), state.activePath)
        assertEquals(ShrincsPath.StatelessFallback, state.copy(stateLost = true).activePath)
        assertEquals(ShrincsPath.StatelessFallback, state.copy(nextLeaf = 191).activePath)
    }
}
