package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Trezor.TrezorDerivedEntropy
import com.swedishfrenchpress.felt.Core.Trezor.TrezorError
import com.swedishfrenchpress.felt.Core.Trezor.TrezorPromptStep
import com.swedishfrenchpress.felt.Core.Trezor.TrezorVaultKeyProvider
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import com.swedishfrenchpress.felt.testing.MemorySecureStorage
import com.swedishfrenchpress.felt.testing.MemorySettings
import com.swedishfrenchpress.felt.testing.MemoryVaultStore
import com.swedishfrenchpress.felt.testing.MemoryWalletCache
import com.swedishfrenchpress.felt.vaultkit.Vault
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import com.swedishfrenchpress.felt.vaultkit.VaultNetwork
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end tests for Trezor-locked quantum vaults on Android:
 * watch-only storage (zero secrets at rest), full fund -> confirm -> Trezor
 * unlock -> spend -> confirm -> next index, and wrong-Trezor rejection.
 */
class TrezorVaultManagerTest {
    private val engine = FakeWalletEngine()
    private val storage = MemorySecureStorage()
    private val settings = SettingsManager(MemorySettings())
    private val store = MemoryVaultStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val wallet = WalletManager(
        secureStorage = storage,
        walletStore = MemoryWalletCache(),
        settingsManager = settings,
        engine = engine,
        syncsAutomatically = false,
        nowMillis = { NOW },
        scope = scope,
    )

    @After
    fun tearDown() = scope.cancel()

    private class FakeTrezorProvider(
        var seedTag: String = "safe-3-seed",
        var deviceName: String = "Trezor Safe 3",
    ) : TrezorVaultKeyProvider {
        var calls = 0
        var lastWipedEntropy: ByteArray? = null

        /** The vault numbers the Trezor was asked for, in order. */
        val numbersAsked = mutableListOf<Int>()

        /** Every 32 bytes handed out, to see each one wiped. */
        val handedOut = mutableListOf<ByteArray>()

        /** Runs when the Trezor is asked for a number, before it shows anything. */
        var whenAsked: ((Int) -> Unit)? = null

        /** The number at which the request is declined on the device. */
        var declinesAt: Int? = null

        override suspend fun deriveVaultEntropy(
            network: BitcoinNetwork,
            index: Int,
            onStep: (TrezorPromptStep) -> Unit,
        ): TrezorDerivedEntropy {
            calls += 1
            numbersAsked += index
            whenAsked?.invoke(index)
            onStep(TrezorPromptStep.ConfirmOnDevice(deviceName, "felt Quantum Vault #$index"))
            if (index == declinesAt) throw TrezorError.Cancelled
            val bytes = entropy(seedTag, network, index)
            lastWipedEntropy = bytes
            handedOut += bytes
            return TrezorDerivedEntropy(entropy = bytes, deviceName = deviceName)
        }

        val wipedEverything: Boolean
            get() = handedOut.all { bytes -> bytes.all { it == 0.toByte() } }

        companion object {
            fun entropy(seedTag: String, network: BitcoinNetwork, index: Int): ByteArray =
                MessageDigest.getInstance("SHA-256")
                    .digest("$seedTag/${network.id}/$index".toByteArray(Charsets.UTF_8))
        }
    }

    /** The address the fake Trezor's vault of [number] has at [level]. */
    private fun vaultAddress(number: Int, level: VaultLevel = VaultLevel.LEVEL_64): String =
        Vault(FakeTrezorProvider.entropy("safe-3-seed", BitcoinNetwork.Bitcoin, number), level, VaultNetwork.BITCOIN).address

    private fun trezorVaults(
        trezor: FakeTrezorProvider,
        records: MemoryVaultStore = store,
        level: VaultLevel = VaultLevel.LEVEL_64,
    ): VaultManager = VaultManager(
        wallet = wallet,
        store = records,
        level = level,
        scope = scope,
        workContext = Dispatchers.Unconfined,
        nowMillis = { NOW },
        trezorKeyProvider = trezor,
        // The sheet's finished moment is not waited for here.
        trezorDoneBeatMillis = 0L,
    ).also {
        it.start()
        it.selectKeySource(VaultKeySource.Trezor)
    }

    private suspend fun fundedWallet(sats: Long = 200_000L) {
        engine.feeRates = FeeRates(
            mapOf(
                FeeSpeed.Fast to 500L, // 2 sat/vB
                FeeSpeed.Normal to 250L,
                FeeSpeed.Slow to 250L,
            ),
        )
        wallet.initialize()
        wallet.initializeNewWalletForOnboarding(WORDS)
        wallet.completeOnboarding()
        engine.receive(sats, confirmed = true)
        wallet.sync()
    }

    private suspend fun sendTo(address: String, sats: Long): String {
        val rates = checkNotNull(wallet.feeRates())
        val prepared = (wallet.prepareSend(SendDraft(address, SendAmount.Exact(sats)), rates)
            .getValue(FeeSpeed.Normal) as SendPreparation.Ready).prepared
        return (wallet.send(prepared) as SendOutcome.Sent).txid
    }

    @Test
    fun prepareFundUnlockAndSpendTrezorVault() = runBlocking {
        fundedWallet()
        val trezor = FakeTrezorProvider()
        val vm = VaultManager(
            wallet = wallet,
            store = store,
            level = VaultLevel.LEVEL_64,
            scope = scope,
            workContext = Dispatchers.Unconfined,
            nowMillis = { NOW },
            trezorKeyProvider = trezor,
            // The sheet's finished moment is not waited for here.
            trezorDoneBeatMillis = 0L,
        ).also { it.start() }

        // Select Trezor key source on empty vault: way becomes ConnectTrezor.
        vm.selectKeySource(VaultKeySource.Trezor)
        val beforeConnect = vm.state.value
        assertEquals(VaultKeySource.Trezor, beforeConnect.selectedKeySource)
        assertNull(beforeConnect.address)
        assertEquals(
            VaultWay.ConnectTrezor,
            VaultWay.of(wallet.state.value.balance, wallet.state.value.transactions, beforeConnect),
        )

        // Connect Trezor to derive watch-only address; entropy is wiped immediately.
        var preparedAddress: String? = null
        vm.prepareTrezorVault { preparedAddress = it }
        assertNotNull(preparedAddress)
        assertEquals(1, trezor.calls)
        assertTrue(trezor.lastWipedEntropy!!.all { it == 0.toByte() })
        assertNull(vm.state.value.trezorSheet)
        assertEquals(preparedAddress, vm.state.value.addressForMovingIn)

        // Verify stored record has ONLY public watch-only fields (never secrets).
        val expectedEntropy = MessageDigest.getInstance("SHA-256")
            .digest("safe-3-seed/bitcoin/0".toByteArray(Charsets.UTF_8))
        val expectedVault = Vault(expectedEntropy, VaultLevel.LEVEL_64, VaultNetwork.BITCOIN)
        assertEquals(expectedVault.address, preparedAddress)

        // Fund and confirm: VaultManager tracks watch-only without asking Trezor again.
        val fundingTxid = sendTo(preparedAddress!!, 50_000L)
        wallet.sync()
        assertEquals(VaultStatus.Stage.MovingIn, vm.state.value.status?.stage)
        assertEquals(VaultKeySource.Trezor, vm.state.value.status?.keySource)
        assertEquals("Trezor Safe 3", vm.state.value.status?.trezorDeviceName)
        assertEquals(1, trezor.calls)

        engine.confirm(fundingTxid)
        wallet.sync()
        assertEquals(VaultStatus.Stage.Protected, vm.state.value.status?.stage)
        assertEquals(1, trezor.calls)

        // Unlock with Trezor: re-derives entropy, searches, broadcasts, wipes entropy.
        vm.moveBack()
        val movingOut = withTimeout(15_000L) {
            vm.state.first { it.status?.stage == VaultStatus.Stage.MovingOut && it.status?.spendId != null }
        }
        assertEquals(2, trezor.calls)
        assertTrue(trezor.lastWipedEntropy!!.all { it == 0.toByte() })
        val spendId = checkNotNull(movingOut.status?.spendId)

        // Confirm spend -> finish -> advances to trezorIndex 1, marks old address used.
        engine.confirm(spendId)
        wallet.sync()
        withTimeout(5_000L) {
            vm.state.first { it.status?.stage == VaultStatus.Stage.MovedOut }
        }
        vm.finish()
        val next = withTimeout(5_000L) {
            vm.state.first { it.status == null && it.isKnownEmpty }
        }
        assertTrue(preparedAddress in next.usedAddresses)

        // Preparing the next Trezor vault yields a fresh address (trezorIndex = 1).
        var secondAddress: String? = null
        vm.prepareTrezorVault { secondAddress = it }
        assertNotNull(secondAddress)
        assertNotEquals(preparedAddress, secondAddress)
    }

    @Test
    fun wrongTrezorOrPassphraseIsRejectedBeforeSearch() = runBlocking {
        fundedWallet()
        val trezor = FakeTrezorProvider(seedTag = "real-trezor-seed")
        val vm = VaultManager(
            wallet = wallet,
            store = store,
            level = VaultLevel.LEVEL_64,
            scope = scope,
            workContext = Dispatchers.Unconfined,
            nowMillis = { NOW },
            trezorKeyProvider = trezor,
            // The sheet's finished moment is not waited for here.
            trezorDoneBeatMillis = 0L,
        ).also { it.start() }

        vm.selectKeySource(VaultKeySource.Trezor)
        var address: String? = null
        vm.prepareTrezorVault { address = it }
        val txid = sendTo(address!!, 50_000L)
        engine.confirm(txid)
        wallet.sync()
        assertEquals(VaultStatus.Stage.Protected, vm.state.value.status?.stage)

        // Swap to a different Trezor seed / wrong passphrase and try to unlock.
        trezor.seedTag = "different-passphrase-seed"
        vm.moveBack()

        val sheet = vm.state.value.trezorSheet
        assertNotNull(sheet)
        assertEquals(TrezorError.WrongDevice.message, sheet?.error)
        // Vault remains safely Protected, nothing searched or sent.
        assertEquals(VaultStatus.Stage.Protected, vm.state.value.status?.stage)
        assertTrue(trezor.lastWipedEntropy!!.all { it == 0.toByte() })
    }

    // region A vault somebody used before
    //
    // The Trezor gives the same vault for the same number on every phone, and
    // only this phone's record counts the numbers. A new install starts at 0.

    @Test
    fun anUnusedVaultAsksTheTrezorOnce() = runBlocking {
        fundedWallet()
        val trezor = FakeTrezorProvider()
        val vm = trezorVaults(trezor)

        var ready: String? = null
        vm.prepareTrezorVault { ready = it }

        assertEquals(listOf(0), trezor.numbersAsked)
        assertEquals(vaultAddress(0), ready)
        // The server was asked about that vault, and no other.
        assertEquals(listOf(vaultAddress(0)), engine.addressesAskedAbout)
        assertEquals(0, store.record?.trezorIndex)
        assertEquals(vaultAddress(0), store.record?.trezorAddress)
        assertNull(vm.state.value.trezorSheet)
        assertTrue(trezor.wipedEverything)
    }

    @Test
    fun aVaultSomebodyPaidBeforeIsPassedOverForTheNext() = runBlocking {
        fundedWallet()
        // Paid from another phone, or another wallet: this one's history does not show it.
        engine.addressesPaidElsewhere += vaultAddress(0)
        val trezor = FakeTrezorProvider()
        val vm = trezorVaults(trezor)

        // What the sheet and the record say while the Trezor is asked for each number.
        val skippedWhenAsked = mutableListOf<Int?>()
        val numberKeptWhenAsked = mutableListOf<Int?>()
        trezor.whenAsked = {
            skippedWhenAsked += vm.state.value.trezorSheet?.skippedUsedVault
            numberKeptWhenAsked += store.record?.trezorIndex
        }
        var ready: String? = null
        vm.prepareTrezorVault { ready = it }

        assertEquals(listOf(0, 1), trezor.numbersAsked)
        // The sheet said vault 0 was used while the Trezor was asked for vault 1,
        // and by then the record had already moved past it.
        assertEquals(listOf(null, 0), skippedWhenAsked)
        assertEquals(1, numberKeptWhenAsked[1])
        assertEquals(vaultAddress(1), ready)
        assertEquals(1, store.record?.trezorIndex)
        assertEquals(vaultAddress(1), store.record?.trezorAddress)
        // The used vault's address was never kept, and is not the one offered.
        assertTrue(store.writes.none { it.trezorAddress == vaultAddress(0) })
        assertEquals(vaultAddress(1), vm.state.value.addressForMovingIn)
        assertNull(vm.state.value.trezorSheet)
        assertTrue(trezor.wipedEverything)
    }

    @Test
    fun givingUpAfterAUsedVaultDoesNotGoBackToIt() = runBlocking {
        fundedWallet()
        engine.addressesPaidElsewhere += vaultAddress(0)
        val trezor = FakeTrezorProvider().apply { declinesAt = 1 }
        val vm = trezorVaults(trezor)

        var ready: String? = null
        vm.prepareTrezorVault { ready = it }

        // Declined on the Trezor at vault 1: nothing is offered, and vault 0 stays passed over.
        assertNull(ready)
        assertNull(vm.state.value.trezorSheet)
        assertEquals(1, store.record?.trezorIndex)
        assertNull(store.record?.trezorAddress)

        trezor.declinesAt = null
        vm.prepareTrezorVault { ready = it }
        assertEquals(listOf(0, 1, 1), trezor.numbersAsked)
        assertEquals(vaultAddress(1), ready)
    }

    @Test
    fun whileTheServerCannotSayNothingIsKeptOrOffered() = runBlocking {
        fundedWallet()
        val trezor = FakeTrezorProvider()
        val vm = trezorVaults(trezor)
        val writesBefore = store.writes.size

        engine.serverReachable = false
        var ready: String? = null
        vm.prepareTrezorVault { ready = it }

        assertNull(ready)
        assertEquals(writesBefore, store.writes.size)
        assertNull(store.record?.trezorAddress)
        assertEquals(0, store.record?.trezorIndex)
        assertNull(vm.state.value.addressForMovingIn)
        val sheet = vm.state.value.trezorSheet
        assertEquals(VaultManager.TREZOR_USE_UNKNOWN, sheet?.error)
        assertNull(sheet?.skippedUsedVault)
        assertEquals(false, sheet?.isCheckingUse)
        assertTrue(trezor.wipedEverything)

        // The server answers again: Try again asks the Trezor for the same vault.
        engine.serverReachable = true
        vm.retryTrezor()
        assertEquals(listOf(0, 0), trezor.numbersAsked)
        assertEquals(vaultAddress(0), ready)
        assertEquals(vaultAddress(0), store.record?.trezorAddress)
        assertNull(vm.state.value.trezorSheet)
    }

    @Test
    fun oneAttemptStopsAfterTwentyUsedVaultsAndGoesOnFromThere() = runBlocking {
        fundedWallet()
        val used = VaultManager.MAX_USED_TREZOR_VAULTS
        engine.addressesPaidElsewhere += (0 until used).map { vaultAddress(it) }
        val trezor = FakeTrezorProvider()
        val vm = trezorVaults(trezor)

        var ready: String? = null
        vm.prepareTrezorVault { ready = it }

        assertNull(ready)
        assertEquals((0 until used).toList(), trezor.numbersAsked)
        assertEquals(VaultManager.TREZOR_TOO_MANY_USED, vm.state.value.trezorSheet?.error)
        assertEquals(used, store.record?.trezorIndex)
        assertNull(store.record?.trezorAddress)

        vm.retryTrezor()
        assertEquals(used, trezor.numbersAsked.last())
        assertEquals(vaultAddress(used), ready)
    }

    @Test
    fun aNumberUsedAtAnotherLevelIsPassedOver() = runBlocking {
        fundedWallet()
        // The same number gives the same secrets at every level: used at 80, it is used at 72 too.
        engine.addressesPaidElsewhere += vaultAddress(0, VaultLevel.LEVEL_80)
        val trezor = FakeTrezorProvider()
        val vm = trezorVaults(trezor, level = VaultManager.LEVEL)
        assertEquals(VaultLevel.LEVEL_72, vm.state.value.selectedLevel)

        var ready: String? = null
        vm.prepareTrezorVault { ready = it }

        assertEquals(listOf(0, 1), trezor.numbersAsked)
        assertEquals(vaultAddress(1, VaultLevel.LEVEL_72), ready)
        assertEquals(1, store.record?.trezorIndex)
        assertTrue(trezor.wipedEverything)
    }

    @Test
    fun aVaultTheWalletStillHoldsIsShownInsteadOfPassedOver() = runBlocking {
        fundedWallet()
        val trezor = FakeTrezorProvider()
        var first: String? = null
        trezorVaults(trezor).prepareTrezorVault { first = it }
        val funding = sendTo(first!!, 50_000L)
        engine.confirm(funding)
        wallet.sync()

        // The app installed again: the same wallet and Trezor, and no record of the vault.
        val records = MemoryVaultStore()
        val reinstalled = trezorVaults(trezor, records)
        assertNull(reinstalled.state.value.status)
        var ready: String? = null
        reinstalled.prepareTrezorVault { ready = it }

        // The wallet's own history shows vault 0 holding its payment. It is
        // found again, not paid a second time, and not left behind for vault 1.
        assertNull(ready)
        assertEquals(listOf(0, 0), trezor.numbersAsked)
        assertEquals(0, records.record?.trezorIndex)
        assertEquals(first, records.record?.trezorAddress)
        assertEquals(VaultStatus.Stage.Protected, reinstalled.state.value.status?.stage)
        assertEquals(VaultKeySource.Trezor, reinstalled.state.value.status?.keySource)
        assertNull(reinstalled.state.value.addressForMovingIn)
        assertNull(reinstalled.state.value.trezorSheet)
    }

    // endregion

    companion object {
        private const val NOW = 1_765_000_000_000L
        private const val WORDS =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    }
}
