package com.swedishfrenchpress.felt.App

import android.app.Application
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.DebugLaunch

open class FeltApplication : Application() {
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableContainer = MutableStateFlow<AppContainer?>(null)
    val container: StateFlow<AppContainer?> = mutableContainer.asStateFlow()

    private val mutableDebugCatalog = MutableStateFlow<String?>(null)

    /**
     * Debug builds only: the page of made-up screens the launch command asked
     * for, shown in the app's place. See `VaultCatalogPage`.
     */
    val debugCatalog: StateFlow<String?> = mutableDebugCatalog.asStateFlow()

    fun showDebugCatalog(page: String?) {
        mutableDebugCatalog.value = page
    }

    @Volatile
    private var pendingDeepLink: String? = null

    @Volatile
    private var pendingDebugLaunch: DebugLaunch? = null

    override fun onCreate() {
        super.onCreate()
        if (!createContainerAutomatically) return
        // AppContainer loads DataStore-backed settings and the cached wallet
        // state. Construct it away from the main thread so
        // Application.onCreate can return immediately and Android can draw
        // the first frame.
        startupScope.launch {
            RemovedVaultData.clear(this@FeltApplication)
            val container = createContainer()
            publishContainer(container)
            container.vaultMoveNotifier.start()
        }
    }

    protected open val createContainerAutomatically: Boolean = true

    protected open fun createContainer(): AppContainer = AppContainer(this)

    @Synchronized
    fun handleDeepLink(url: String?) {
        if (url.isNullOrBlank()) return
        val current = mutableContainer.value
        if (current != null) {
            current.navigationManager.handleDeepLink(url)
        } else {
            pendingDeepLink = url
        }
    }

    /**
     * Debug builds only: the state the launch command asked for. A running
     * wallet takes it at once; otherwise it waits for the wallet to start.
     */
    @Synchronized
    fun handleDebugLaunch(launch: DebugLaunch?) {
        if (launch == null) return
        val current = mutableContainer.value
        if (current == null) {
            pendingDebugLaunch = launch
        } else if (current.walletManager.state.value.isInitialized) {
            current.walletManager.launch { current.walletManager.applyDebugLaunch(launch) }
        } else {
            current.queueDebugLaunch(launch)
        }
    }

    @Synchronized
    protected fun publishContainer(container: AppContainer) {
        pendingDeepLink?.let(container.navigationManager::handleDeepLink)
        pendingDeepLink = null
        pendingDebugLaunch?.let(container::queueDebugLaunch)
        pendingDebugLaunch = null
        mutableContainer.value = container
        followProcess(container)
    }

    /**
     * Tells the container when felt leaves the screen. The process's
     * lifecycle, not an activity's or a screen's: a sheet in its own window,
     * a pushed page or another tab never counts as leaving, and the app's
     * activity being rebuilt does not either.
     */
    private fun followProcess(container: AppContainer) {
        ContextCompat.getMainExecutor(this).execute {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                object : DefaultLifecycleObserver {
                    override fun onStop(owner: LifecycleOwner) = container.onAppEnteredBackground()
                },
            )
        }
    }
}
