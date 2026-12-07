package com.swedishfrenchpress.felt.test.fixtures

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.swedishfrenchpress.felt.App.AppContainer
import com.swedishfrenchpress.felt.App.AppContainerDependencies
import com.swedishfrenchpress.felt.App.MainActivity
import com.swedishfrenchpress.felt.App.UiRuntimePolicy
import com.swedishfrenchpress.felt.App.UiTestApplication
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.testing.FakeAddresses
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import kotlinx.coroutines.runBlocking

enum class FixtureMode {
    /** No wallet on the phone: the app opens on onboarding. */
    EmptyWallet,

    /** A wallet that has never been paid. */
    Seeded,

    /** A wallet with a balance, two confirmed payments and one pending one. */
    FundedWithHistory,
}

/** The transaction IDs of a [FixtureMode.FundedWithHistory] wallet. */
data class FixtureHistory(
    val receivedTxid: String,
    val sentTxid: String,
    val pendingTxid: String,
)

data class LaunchedFixture(
    val scenario: ActivityScenario<MainActivity>,
    val container: AppContainer,
    val engine: FakeWalletEngine,
    private val fundedHistory: FixtureHistory?,
) : AutoCloseable {
    val history: FixtureHistory
        get() = checkNotNull(fundedHistory) { "Only a funded fixture has a history." }


    /** Runs the sync the app would run on its own schedule. */
    fun sync() = runBlocking { container.walletManager.sync() }

    override fun close() {
        scenario.close()
    }
}

/**
 * Installs a fixture before MainActivity exists, then launches the production
 * activity and Compose tree. No fake screen is rendered at any point; only
 * the chain behind the wallet is in memory.
 */
object AppTestFixture {
    /** Somebody else's address on Bitcoin mainnet, for sends. */
    val RecipientAddress: String = FakeAddresses.receive(BitcoinNetwork.Bitcoin, 900)

    const val FundedBalance = 50_000L
    const val ReceivedAmount = 62_000L
    const val SentAmount = 11_500L
    const val SentFee = 500L
    const val PendingAmount = 2_100L

    fun launch(
        mode: FixtureMode,
        deepLink: String? = null,
        authenticate: (suspend (String) -> Boolean)? = null,
        configure: (FakeWalletEngine) -> Unit = {},
    ): LaunchedFixture {
        val application = ApplicationProvider.getApplicationContext<UiTestApplication>()
        val engine = FakeWalletEngine()
        configure(engine)
        val dependencies = AppContainerDependencies(
            runtimePolicy = UiRuntimePolicy.DeterministicTest,
            walletEngine = { engine },
            appLockManager = { context, settings ->
                AppLockManager(
                    context,
                    settings,
                    authenticationAvailable = if (authenticate != null) ({ true }) else null,
                    authenticationPrompt = authenticate,
                )
            },
            priceService = { store ->
                PriceService(
                    settingsStore = store,
                    priceFetcher = { currency -> if (currency == "EUR") 80_000.0 else 100_000.0 },
                    enableAutoRefresh = false,
                )
            },
        )
        val container = AppContainer(application, dependencies)
        // The journeys were written against amounts with the ₿ sign; the app
        // itself now opens in sat, as iOS does.
        container.settingsManager.setUseBitcoinSymbol(true)

        var history: FixtureHistory? = null
        runBlocking {
            container.walletManager.initialize()
            if (mode != FixtureMode.EmptyWallet) {
                container.walletManager.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
                container.walletManager.completeOnboarding()
            }
            if (mode == FixtureMode.FundedWithHistory) {
                history = engine.fund()
                container.walletManager.sync()
            }
        }
        application.installContainer(container)

        val intent = Intent(application, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!deepLink.isNullOrBlank()) {
                action = Intent.ACTION_VIEW
                data = Uri.parse(deepLink)
            }
        }
        val scenario = ActivityScenario.launch<MainActivity>(intent)
        return LaunchedFixture(
            scenario = scenario,
            container = container,
            engine = engine,
            fundedHistory = history,
        )
    }

    /**
     * 62,000 sats received and confirmed, 12,000 of them spent again (11,500
     * sent and a 500 sat fee), and 2,100 more on their way: a balance of
     * 50,000 with the pending payment not yet in it.
     */
    private fun FakeWalletEngine.fund() = FixtureHistory(
        receivedTxid = receive(ReceivedAmount, index = 0, confirmed = true),
        sentTxid = spend(amountSats = SentAmount, feeSats = SentFee, to = RecipientAddress),
        pendingTxid = receive(PendingAmount, index = 1),
    )
}
