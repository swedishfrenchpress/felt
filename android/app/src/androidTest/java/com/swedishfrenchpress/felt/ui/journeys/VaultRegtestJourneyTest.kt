package com.swedishfrenchpress.felt.ui.journeys

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swedishfrenchpress.felt.App.AppContainer
import com.swedishfrenchpress.felt.App.AppContainerDependencies
import com.swedishfrenchpress.felt.App.MainActivity
import com.swedishfrenchpress.felt.App.UiTestApplication
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.DebugLaunch
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultRecord
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.Vault.VaultStore
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.test.FullOnly
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.ui.navigation.Routes
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real vault on the local regtest network (`dev/regtest`): bitcoin moves
 * from the wallet into a vault, waits for a block, and is moved back by a
 * spend this app searches for and sends itself. The same journey as the
 * iPhone app's `VaultRegtestJourneyUITests`.
 *
 * It needs a seed with confirmed coins there, and someone mining a block now
 * and then while it runs, so it is skipped unless the seed is given, with
 * its words joined by dashes:
 *
 *     ./gradlew :app:connectedDebugAndroidTest \
 *       -Pandroid.testInstrumentationRunnerArguments.class=…VaultRegtestJourneyTest \
 *       -Pandroid.testInstrumentationRunnerArguments.feltRegtestSeed=word-word-…
 *
 * `showsTheAddressToFund` writes the wallet's address to the log, to pay it
 * first. The two transactions are written there too (tag `VaultJourney`), to
 * check the spend with `dev/pqsb/read-spend.py`.
 */
@FullOnly
@RunWith(AndroidJUnit4::class)
class VaultRegtestJourneyTest {
    @get:Rule(order = 0)
    val compose = createEmptyComposeRule()

    @get:Rule(order = 1)
    val failureArtifacts = UiFailureArtifactsRule(compose) { scenario?.close() }

    private val robot by lazy { WalletJourneyRobot(compose) }
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var container: AppContainer

    private fun launchOnRegtest() {
        val arguments = InstrumentationRegistry.getArguments()
        val seed = arguments.getString("feltRegtestSeed")?.replace('-', ' ')?.trim()
        assumeTrue("Needs a seed on the local regtest network", !seed.isNullOrEmpty())
        arguments.getString("feltRegtestServer")?.let { server = it }

        val application = ApplicationProvider.getApplicationContext<UiTestApplication>()
        // The real wallet engine, the real stores and the app's own sync schedule.
        container = AppContainer(application, AppContainerDependencies())
        runBlocking {
            container.walletManager.initialize()
            container.walletManager.applyDebugLaunch(
                DebugLaunch(network = BitcoinNetwork.fromId("regtest"), serverUrl = server, mnemonic = seed),
            )
        }
        application.installContainer(container)
        scenario = ActivityScenario.launch(
            Intent(application, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        robot.awaitTag(UiTestTags.WalletScreen, timeoutMillis = 60_000)
    }

    private var server = "http://10.0.2.2:3000"

    /** A test that took the phone off the network puts it back, whatever happened. */
    @After
    fun backOnline() {
        shell("cmd connectivity airplane-mode disable")
        System.clearProperty(KERNEL_PROPERTY)
    }

    private fun shell(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
    }

    /**
     * Some node shows [text]. The vault's name is on the Send tab and on the
     * review over it at once, so the robot's one-node check does not fit.
     */
    private fun awaitShown(text: String) = waitFor("\"$text\" on screen", 30_000) {
        compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitFor(what: String, timeoutMillis: Long, condition: () -> Boolean) {
        runCatching { compose.waitUntil(timeoutMillis) { condition() } }
            .onFailure { throw AssertionError("Timed out waiting: $what", it) }
    }

    @Test
    fun showsTheAddressToFund() {
        launchOnRegtest()
        waitFor("an address", 60_000) { container.walletManager.state.value.receiveAddress != null }
        Log.i(TAG, "FELT_ADDRESS=${container.walletManager.state.value.receiveAddress?.address}")
    }

    @Test
    fun bitcoinMovesIntoTheVaultAndBack() {
        launchOnRegtest()
        val wallet = container.walletManager
        val vault = container.vaultManager

        // The vault's row is there from the start; the coins arrive with the first sync.
        robot.awaitTag(UiTestTags.WalletVaultRow, timeoutMillis = 60_000)
        waitFor("confirmed coins", 120_000) { wallet.state.value.balance >= 30_000L }
        val before = wallet.state.value.balance
        robot.tapTag(UiTestTags.WalletVaultRow)

        // Moving in is an ordinary payment to the vault's address.
        robot.tapTag(UiTestTags.VaultMoveIn)
            .awaitTag(UiTestTags.SendScreen)
            .also { awaitShown("Quantum vault") }
            .tapKeys("20000")
            .tapTag(UiTestTags.SendContinue)
            .awaitEnabledTag(UiTestTags.SendPaymentSubmit, timeoutMillis = 30_000)
            .also { awaitShown("Quantum vault") }
            .tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Bitcoin sent", timeoutMillis = 60_000)
            .tapText("Done")

        // Back on the vault: nothing is left for the person to do, the bitcoin
        // on its way in, and nothing can be moved back yet.
        robot.awaitText("Moving in", timeoutMillis = 30_000)
            .awaitText("on its way into the vault", substring = true)
            .assertTagDoesNotExist(UiTestTags.VaultMoveOut)
        val funding = checkNotNull(vault.state.value.status?.payment?.id) { "The payment in should be shown" }
        assertEquals(20_000L, vault.state.value.status?.amount)
        Log.i(TAG, "FUND_TXID=$funding")

        // A block later it is locked in. The finish stays until the screen
        // is left; opened again, the vault shows itself.
        robot.awaitText("locked in the vault", substring = true, timeoutMillis = 300_000)
            .awaitText("Move complete")
            .tapTag(UiTestTags.VaultDone)
            .awaitTag(UiTestTags.WalletScreen)
            .tapTag(UiTestTags.WalletVaultRow)
            .awaitTag(UiTestTags.VaultMoveOut)

        // The phone finds the vault's spend and sends it.
        val started = System.nanoTime()
        robot.tapTag(UiTestTags.VaultMoveOut)
            .awaitTag(UiTestTags.VaultDone, timeoutMillis = 300_000)
            .assertTagDoesNotExist(UiTestTags.VaultNotice)
        Log.i(TAG, "SEARCH_AND_SEND_SECONDS=${(System.nanoTime() - started) / 1e9}")
        waitFor("the spend in the wallet's records", 60_000) { vault.state.value.status?.spendId != null }
        val spend = checkNotNull(vault.state.value.status?.spendId)
        Log.i(TAG, "SPEND_TXID=$spend")
        assertEquals(VaultStatus.Stage.MovingOut, vault.state.value.status?.stage)

        // A block later it is back in the wallet.
        robot.awaitText("back in your wallet", substring = true, timeoutMillis = 300_000)
        val status = checkNotNull(vault.state.value.status)
        assertEquals(VaultStatus.Stage.MovedOut, status.stage)
        val back = wallet.state.value.transactions.firstOrNull { it.id == spend }
        assertNotNull("The spend is the wallet's own payment in", back)
        assertEquals(TransactionStatus.Completed, back?.status)
        assertEquals(status.received, back?.amount)
        Log.i(TAG, "RECEIVED=${status.received} FEE=${status.fee} BALANCE_BEFORE=$before AFTER=${wallet.state.value.balance}")
        robot.tapTag(UiTestTags.VaultDone).awaitTag(UiTestTags.WalletScreen)

        // The vault is empty again, and the next one takes the next payment.
        waitFor("an empty vault", 30_000) {
            vault.state.value.status == null && vault.state.value.addressForMovingIn != null
        }
        assertTrue(vault.state.value.address != status.address)
        robot.tapTab(Routes.HOME)
        awaitShown("Empty")
    }

    /**
     * A spend sent while the phone has no network may never have left it, so
     * it is not shown as on its way: the bitcoin shows as in the vault, with
     * a notice. The spend found is kept, and sent again as it is.
     *
     * The search runs on the slower Kotlin kernel here, so there is time to
     * take the phone off the network after the fee is decided and before the
     * spend is sent.
     */
    @Test
    fun aSpendSentWithoutANetworkIsNotShownOnItsWayAndIsSentAgainAsItIs() {
        System.setProperty(KERNEL_PROPERTY, "kotlin")
        launchOnRegtest()
        val wallet = container.walletManager
        val vault = container.vaultManager

        waitFor("confirmed coins", 120_000) { wallet.state.value.balance >= 30_000L }
        robot.tapTag(UiTestTags.WalletVaultRow)
            .tapTag(UiTestTags.VaultMoveIn)
            .also { awaitShown("Quantum vault") }
            .tapKeys("15000")
            .tapTag(UiTestTags.SendContinue)
            .awaitEnabledTag(UiTestTags.SendPaymentSubmit, timeoutMillis = 30_000)
            .tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Bitcoin sent", timeoutMillis = 60_000)
            .tapText("Done")
            .awaitText("locked in the vault", substring = true, timeoutMillis = 300_000)
            .tapTag(UiTestTags.VaultDone)
            .awaitTag(UiTestTags.WalletScreen)
            .tapTag(UiTestTags.WalletVaultRow)
            .awaitTag(UiTestTags.VaultMoveOut)

        // The fee and the address are decided with the network; the search
        // starts; then the phone goes off the network.
        robot.tapTag(UiTestTags.VaultMoveOut).awaitTag(UiTestTags.VaultCancel, timeoutMillis = 30_000)
        assertTrue(vault.state.value.status?.stage is VaultStatus.Stage.Opening)
        shell("cmd connectivity airplane-mode enable")
        Log.i(TAG, "OFFLINE airplane mode on during the search")
        val shown = CopyOnWriteArrayList<VaultStatus.Stage?>()
        val watching = CoroutineScope(Dispatchers.Default).launch {
            vault.state.collect { shown += it.status?.stage }
        }

        // Found and kept, sent into nothing: not on its way, still in the vault.
        robot.awaitTag(UiTestTags.VaultNotice, timeoutMillis = 600_000)
            .awaitText(VaultManager.NOT_KNOWN_SENT)
            .awaitTag(UiTestTags.VaultMoveOut)
            .assertTagDoesNotExist(UiTestTags.VaultDone)
        watching.cancel()
        assertEquals(VaultStatus.Stage.Protected, vault.state.value.status?.stage)
        assertTrue("never shown on its way while offline: $shown", VaultStatus.Stage.MovingOut !in shown)
        Log.i(TAG, "OFFLINE stages shown: ${shown.map { it?.javaClass?.simpleName }.distinct()}")
        assertNull(vault.state.value.status?.spendId)
        val kept = checkNotNull(record().spendHex) { "The found spend is kept before it is sent" }
        Log.i(TAG, "OFFLINE kept spend of ${kept.length / 2} bytes")
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?.let { Log.i(TAG, "OFFLINE screen ${it.width}x${it.height}") }

        // Back on the network, the same bytes go out, with no new search.
        shell("cmd connectivity airplane-mode disable")
        waitFor("the network", 60_000) { runCatching { get("$server/blocks/tip/height") }.isSuccess }
        robot.tapTag(UiTestTags.VaultMoveOut)
            .awaitTag(UiTestTags.VaultDone, timeoutMillis = 120_000)
            .assertTagDoesNotExist(UiTestTags.VaultNotice)
        waitFor("the spend in the wallet's records", 120_000) { vault.state.value.status?.spendId != null }
        val spend = checkNotNull(vault.state.value.status?.spendId)
        Log.i(TAG, "OFFLINE_SPEND_TXID=$spend")
        assertEquals("The spend sent is the one kept", kept, get("$server/tx/$spend/hex").trim())
        assertEquals(kept, record().spendHex)

        robot.awaitText("back in your wallet", substring = true, timeoutMillis = 300_000)
        robot.tapTag(UiTestTags.VaultDone).awaitTag(UiTestTags.WalletScreen)
    }

    /** The vault's record as it is on disk. */
    private fun record(): VaultRecord {
        val words = checkNotNull(container.walletManager.backupMnemonic())
        val key = "vault.v1.regtest.${VaultManager.walletTag(words)}"
        val store = VaultStore(ApplicationProvider.getApplicationContext())
        return checkNotNull(store.load(key)?.let(VaultRecord::decode)) { "No record at $key" }
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        try {
            check(connection.responseCode == 200) { "HTTP ${connection.responseCode} for $url" }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TAG = "VaultJourney"

        /** The engine's switch that keeps the search on its Kotlin kernel. */
        const val KERNEL_PROPERTY = "vaultkit.kernel"
    }
}
