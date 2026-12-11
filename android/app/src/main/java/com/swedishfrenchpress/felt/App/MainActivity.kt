package com.swedishfrenchpress.felt.App

import android.content.Intent
import com.swedishfrenchpress.felt.ui.debug.CatalogDataStore
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import com.swedishfrenchpress.felt.BuildConfig
import com.swedishfrenchpress.felt.Core.AppIconSwitcher
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.DebugLaunch
import com.swedishfrenchpress.felt.Core.SampleActivity
import com.swedishfrenchpress.felt.ui.shell.CashuApp

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Replaces the default circular launcher-icon splash with a solid canvas
        // that matches the Compose LoadingScreen (light/dark via values-night).
        installSplashScreen()
        super.onCreate(savedInstanceState)
        AppIconSwitcher.ensureOneEnabled(this)
        enableEdgeToEdge()
        // A consumed launch link must not navigate again when Android recreates
        // the activity (rotation, theme change, or process state restoration).
        // New links delivered to the running activity are handled below.
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val app = application as FeltApplication
            CashuApp(
                containerFlow = app.container,
                debugCatalog = app.debugCatalog,
                onCloseDebugCatalog = { app.showDebugCatalog(null) },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val application = application as FeltApplication
        if (BuildConfig.DEBUG) noteCatalogData(intent)
        if (BuildConfig.DEBUG) application.handleDebugLaunch(intent?.debugLaunch())
        if (BuildConfig.DEBUG) application.showDebugCatalog(intent?.debugCatalog())
        if (intent?.action == Intent.ACTION_VIEW) application.handleDeepLink(intent.dataString)
    }

    /**
     * Made-up data, or a catalog page: the picker at the bottom of the screen
     * flips between the data sets while looking (iOS `CATALOG_DATA`).
     */
    private fun noteCatalogData(intent: Intent?) {
        val sample = SampleActivity.fromId(intent?.getStringExtra(EXTRA_SAMPLE_ACTIVITY))
        if (sample == null && intent?.debugCatalog() == null) return
        CatalogDataStore.active = true
        if (sample != null) CatalogDataStore.data = sample
    }

    /**
     * Debug builds read a known state from the launch command, for example:
     * `am start -n <package>/.App.MainActivity --es felt.network signet`.
     * Null when the intent carries none of the extras.
     */
    private fun Intent.debugLaunch(): DebugLaunch? {
        val launch = DebugLaunch(
            network = BitcoinNetwork.fromId(getStringExtra(EXTRA_NETWORK)),
            serverUrl = getStringExtra(EXTRA_SERVER_URL)?.trim()?.takeIf { it.isNotEmpty() },
            mnemonic = getStringExtra(EXTRA_MNEMONIC)?.trim()?.takeIf { it.isNotEmpty() },
            reset = getBooleanExtra(EXTRA_RESET, false),
            sample = SampleActivity.fromId(getStringExtra(EXTRA_SAMPLE_ACTIVITY)),
        )
        return launch.takeIf { it != DebugLaunch() }
    }

    /** The vault catalog page the launch command asked for, if any. See [EXTRA_CATALOG]. */
    private fun Intent.debugCatalog(): String? = getStringExtra(EXTRA_CATALOG)?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        /** `bitcoin`, `signet` or `regtest`. */
        const val EXTRA_NETWORK = "felt.network"

        /** An Esplora URL for that network, or `default`. */
        const val EXTRA_SERVER_URL = "felt.serverUrl"

        /** Twelve words: restores this seed and skips onboarding. */
        const val EXTRA_MNEMONIC = "felt.mnemonic"

        /** `true` deletes the wallet on the device before anything else. */
        const val EXTRA_RESET = "felt.reset"

        /**
         * `demo`, `worst`, `empty`, `one` or `huge`: a made-up balance and
         * history over the wallet, until the app is stopped.
         */
        const val EXTRA_SAMPLE_ACTIVITY = "felt.sampleActivity"

        /**
         * A page of the vault's screens with made-up states, shown in the
         * app's place: `vault-row`, `vault-intro`, `vault-protected` and the
         * others in `VaultCatalogPage`.
         */
        const val EXTRA_CATALOG = "felt.catalog"
    }
}
