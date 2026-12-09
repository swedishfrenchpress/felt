package com.swedishfrenchpress.felt.ui.journeys

import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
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
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.test.FullOnly
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.vault.ShrincsTags
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The quantum vault on the real Liquid Testnet (iOS
 * `ShrincsLiveRefreshUITests`): a deposit that lands while the app is in the
 * background shows on the vault's screen as soon as the app is back, with no
 * pull to refresh.
 *
 * It needs the network (Blockstream's Esplora and the Liquid Testnet faucet)
 * and a throwaway seed, so it is skipped unless the seed is given, with its
 * words joined by dashes. Each run asks the faucet for test L-BTC, so give it
 * a fresh seed:
 *
 *     ./gradlew :app:connectedDebugAndroidTest \
 *       -Pandroid.testInstrumentationRunnerArguments.class=…ShrincsLiveRefreshJourneyTest \
 *       -Pandroid.testInstrumentationRunnerArguments.feltLiquidSeed=word-word-…
 */
@FullOnly
@RunWith(AndroidJUnit4::class)
class ShrincsLiveRefreshJourneyTest {
    @get:Rule(order = 0)
    val compose = createEmptyComposeRule()

    @get:Rule(order = 1)
    val failureArtifacts = UiFailureArtifactsRule(compose) { scenario?.close() }

    private val robot by lazy { WalletJourneyRobot(compose) }
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var container: AppContainer

    private fun launchOnTestnet() {
        val seed = InstrumentationRegistry.getArguments().getString("feltLiquidSeed")?.replace('-', ' ')?.trim()
        assumeTrue("Needs a throwaway seed for Liquid Testnet", !seed.isNullOrEmpty())

        val application = ApplicationProvider.getApplicationContext<UiTestApplication>()
        // The real wallet, the real vault and the app's own foreground hooks.
        container = AppContainer(application, AppContainerDependencies())
        runBlocking {
            container.walletManager.initialize()
            container.walletManager.applyDebugLaunch(
                DebugLaunch(network = BitcoinNetwork.fromId("signet"), mnemonic = seed),
            )
        }
        application.installContainer(container)
        scenario = ActivityScenario.launch(
            Intent(application, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        robot.awaitTag(UiTestTags.WalletScreen, timeoutMillis = 60_000)
    }

    private val vault get() = container.shrincsVault.snapshot.value.state

    private fun waitFor(what: String, timeoutMillis: Long, condition: () -> Boolean) {
        runCatching { compose.waitUntil(timeoutMillis) { condition() } }
            .onFailure { throw AssertionError("Timed out waiting: $what", it) }
    }

    @Test
    fun aDepositThatLandsWhileAwayShowsOnReturn() {
        launchOnTestnet()
        robot.tapTag(UiTestTags.WalletVaultRow)
            .tapTag("vault-rail-shrincs")
            .awaitTag(ShrincsTags.SCREEN, timeoutMillis = 30_000)
        waitFor("an empty vault with an address", 60_000) {
            vault.address.isNotEmpty() && vault.stage == ShrincsVaultState.Stage.Empty
        }
        val address = vault.address

        // Away from the app while the deposit lands.
        scenario!!.moveToState(Lifecycle.State.CREATED)
        requestFaucet(address)
        // Long enough for the payment to reach Esplora's mempool.
        Thread.sleep(30_000)
        assertTrue("Nothing should be looked at in the background", vault.stage == ShrincsVaultState.Stage.Empty)

        // Back: the vault takes the deposit without a pull to refresh.
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        waitFor("the deposit in the vault", 30_000) { vault.stage == ShrincsVaultState.Stage.Protected }
        robot.awaitTag(ShrincsTags.SIGN, timeoutMillis = 10_000)
    }

    private fun requestFaucet(address: String) {
        val url = URL("https://liquidtestnet.com/faucet?address=${URLEncoder.encode(address, "UTF-8")}&action=lbtc")
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 30_000
        connection.readTimeout = 60_000
        try {
            val status = connection.responseCode
            assertTrue("The faucet answered $status", status in 200..299)
        } finally {
            connection.disconnect()
        }
    }
}
