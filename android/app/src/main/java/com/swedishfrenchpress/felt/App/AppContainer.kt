package com.swedishfrenchpress.felt.App

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.material3.SnackbarHostState
import java.security.MessageDigest
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.Core.CashuRequestListener
import com.swedishfrenchpress.felt.Core.CashuRequestStore
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.MintDiscoveryManager
import com.swedishfrenchpress.felt.Core.NPCService
import com.swedishfrenchpress.felt.Core.Navigation.NavigationManager
import com.swedishfrenchpress.felt.Core.NostrMintBackupService
import com.swedishfrenchpress.felt.Core.NostrService
import com.swedishfrenchpress.felt.Core.NwcManager
import com.swedishfrenchpress.felt.Core.NfcReceive.NfcReceiveCoordinator
import com.swedishfrenchpress.felt.Core.Platform.AndroidConnectivityObserver
import com.swedishfrenchpress.felt.Core.Platform.WalletDatabasePathManager
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.PrimaryP2PKKey
import com.swedishfrenchpress.felt.Core.SentryService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.Protocols.StorageKeys

class AppContainer(
    context: Context,
    dependencies: AppContainerDependencies = AppContainerDependencies(),
) {
    private val appContext = context.applicationContext
    val runtimePolicy = dependencies.runtimePolicy
    val secureStorage = dependencies.secureStorage(appContext)
    val walletStore = dependencies.walletStore(appContext)
    val cashuRequestStore = CashuRequestStore(walletStore)
    val settingsStore = dependencies.settingsStore(appContext)
    val settingsManager = SettingsManager(settingsStore, secureStorage)
    val appLockManager = dependencies.appLockManager(appContext, settingsManager)
    val sentryService = SentryService(appContext, settingsStore)
    val nostrService = NostrService(secureStorage, settingsStore)
    val navigationManager = NavigationManager()
    val snackbarHostState = SnackbarHostState()
    val connectivityObserver = AndroidConnectivityObserver(appContext)
    val walletDatabasePathManager = WalletDatabasePathManager(appContext)
    val cdkGateway = dependencies.walletGateway()
    val nwcManager = NwcManager(
        settingsStore = settingsStore,
        secureStorage = secureStorage,
        gateway = cdkGateway,
        seedProvider = {
            secureStorage.loadString(StorageKeys.secureWalletMnemonic)?.let { mnemonic ->
                MessageDigest.getInstance("SHA-512").digest(mnemonic.toByteArray(Charsets.UTF_8))
            }
        },
        relayProvider = { settingsManager.state.value.nostrRelays },
    )
    val npcService = dependencies.npcService(appContext, settingsManager)
    val nostrMintBackupService = NostrMintBackupService(settingsManager, settingsStore, cdkGateway)
    val walletManager = WalletManager(
        secureStorage = secureStorage,
        walletStore = walletStore,
        cashuRequestStore = cashuRequestStore,
        settingsManager = settingsManager,
        nostrService = nostrService,
        npcService = npcService,
        nwcManager = nwcManager,
        nostrMintBackupService = nostrMintBackupService,
        databasePathManager = walletDatabasePathManager,
        gateway = cdkGateway,
        runStartupMaintenance = runtimePolicy.runStartupMaintenance,
        startNwc = runtimePolicy.startNwc,
        pollQuotesInForeground = runtimePolicy.pollQuotesInForeground,
        externalServicesEnabled = runtimePolicy.startExternalListeners,
        allowCleartextLocalTestMints = runtimePolicy.allowCleartextLocalTestMints,
    )
    val priceService = dependencies.priceService(settingsStore)
    val mintDiscoveryManager = MintDiscoveryManager(settingsManager)
    val cashuRequestListener = CashuRequestListener(
        nostrService = nostrService,
        settingsManager = settingsManager,
        walletManager = walletManager,
        cashuRequestStore = cashuRequestStore,
        walletStore = walletStore,
    )
    val nfcReceiveCoordinator = NfcReceiveCoordinator(
        context = appContext,
        walletManager = walletManager,
        requestStore = cashuRequestStore,
    )

    init {
        walletManager.cashuRequestListener = cashuRequestListener
        npcService.quoteClaimHandler = walletManager
        settingsManager.sentryService = sentryService
        settingsManager.claimEligibleHeldPayments =
            cashuRequestListener::claimEligibleHeldPaymentsAsync
        // Seed-derived primary P2PK key (iOS primaryP2PKPublicKey/PrivateKeyHex):
        // included in the signing set so ecash locked to the wallet's own key
        // (e.g. NPC locked quotes, locked receive requests) is redeemable.
        settingsManager.primaryP2PKKeyProvider = provider@{
            val privateKeyHex = nostrService.seedDerivedPrivateKeyHex() ?: return@provider null
            val publicKeyHex = nostrService.seedDerivedPublicKeyHex()
                .takeIf { it.length == 64 } ?: return@provider null
            PrimaryP2PKKey(publicKey = "02$publicKeyHex", privateKeyHex = privateKeyHex)
        }
        readPhoneClockFormat()
    }

    /**
     * Whether the phone shows a 24-hour clock, for every time the app writes.
     * Read on launch and on every return to the foreground, since it may have
     * been switched in Settings meanwhile.
     */
    fun readPhoneClockFormat() {
        DateDisplay.systemUses24HourClock = DateFormat.is24HourFormat(appContext)
    }
}
