package com.swedishfrenchpress.felt.Core.Bitcoin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wallet on SHRINCSnet, with the Rust core itself (iOS
 * `ShrincsWalletTests`): the words always bring back the same address, only
 * words made in this app keep a counter, the counters go with the wallet,
 * and a payment that cannot be built says the server is not there. Every
 * server is a local port nothing answers on.
 */
@RunWith(AndroidJUnit4::class)
class ShrincsWalletInstrumentedTest {
    private val directory = File(
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "shrincs-wallet-${UUID.randomUUID()}",
    )
    private val state = File(directory, "shrincs-state")

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    private fun engine() = BdkWalletEngine(
        directory = File(directory, "felt-wallet"),
        shrincsStateDirectory = state,
    )

    /**
     * The words always bring back the same address, the iPhone's. Checked on
     * SHRINCSnet, where this address received and spent coins on 2026-12-15.
     */
    @Test
    fun theWordsMakeTheIPhonesAddress() = runBlocking {
        val described = ShrincsKeys.account(MNEMONIC, state).describe()
        assertEquals(ADDRESS, described.address)
    }

    /** On SHRINCSnet the wallet's one address is the SHRINCS address, on Receive as everywhere else. */
    @Test
    fun shrincsnetReceivesToTheShrincsAddress() = runBlocking {
        val engine = engine()
        val opened = engine.open(MNEMONIC, BitcoinNetwork.Shrincsnet, "http://127.0.0.1:1")
        assertTrue("a wallet never looked at owes a scan", opened.createdStore)
        val snapshot = engine.snapshot()
        assertEquals(ADDRESS, snapshot.receiveAddress.address)
        assertFalse(snapshot.canRevealReceiveAddress)
        assertEquals(null, engine.revealNextReceiveAddress())
        assertEquals(ADDRESS, snapshot.shrincs?.address)
        engine.close()
    }

    /**
     * New words have signed nowhere, so their key keeps a counter here.
     * Restored words may have signed elsewhere, so theirs signs statelessly.
     * A wallet's counters go with it, so words restored later sign the
     * stateless way too.
     */
    @Test
    fun onlyWordsMadeHereKeepACounterAndItGoesWithTheWallet() = runBlocking {
        val engine = engine()
        assertEquals(ShrincsSigning.Kind.Stateless, ShrincsKeys.account(MNEMONIC, state).describe().signing.kind)

        engine.registerFreshSeed(MNEMONIC)
        val fresh = ShrincsKeys.account(MNEMONIC, state).describe().signing
        assertEquals(ShrincsSigning.Kind.Stateful, fresh.kind)
        assertEquals(65L, fresh.statefulLeft)

        val other = ShrincsKeys.account(OTHER_MNEMONIC, state).describe().signing
        assertEquals(ShrincsSigning.Kind.Stateless, other.kind)
        assertEquals(5_777, other.nextSignatureBytes)

        engine.deleteStoredWallets()
        assertFalse(state.exists())
        assertEquals(ShrincsSigning.Kind.Stateless, ShrincsKeys.account(MNEMONIC, state).describe().signing.kind)
    }

    /**
     * On SHRINCSnet a payment is built from a look at the chain. With no
     * server, every speed says so, which Review offers Try Again for.
     */
    @Test
    fun aPaymentThatCannotBeBuiltSaysTheServerIsNotThere() = runBlocking {
        val engine = engine()
        engine.open(MNEMONIC, BitcoinNetwork.Shrincsnet, "http://127.0.0.1:1")
        val rates = FeeRates(mapOf(FeeSpeed.Fast to 750L, FeeSpeed.Normal to 500L, FeeSpeed.Slow to 250L))
        val results = engine.prepareSend(SendDraft(ADDRESS, SendAmount.Exact(1_000)), rates)
        assertEquals(FeeSpeed.entries.toSet(), results.keys)
        results.values.forEach { assertEquals(SendPreparation.Failed(SendProblem.ServerUnreachable), it) }
        // An address for another network never reaches the server.
        val wrong = engine.prepareSend(SendDraft("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", SendAmount.Max), rates)
        wrong.values.forEach { assertEquals(SendPreparation.Failed(SendProblem.WrongNetwork), it) }
        engine.close()
    }

    private companion object {
        const val MNEMONIC = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        const val OTHER_MNEMONIC = "legal winner thank year wave sausage worth useful legal winner thank yellow"
        const val ADDRESS = "tb1zwqxwmd4mdh8mzercf5zgz9krrmvm6xapdlp3lufxnk9txfez2wsqqkv4ss"
    }
}
