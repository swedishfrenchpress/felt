package com.swedishfrenchpress.felt.Core.Navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds a `bitcoin:` link the system handed the app until the wallet shell is
 * ready to act on it. The link is kept as text: only the shell knows which
 * network the wallet is on, so only it can say whether the link is usable.
 */
class NavigationManager {
    private val mutablePendingDeepLink = MutableStateFlow<String?>(null)
    val pendingDeepLink: StateFlow<String?> = mutablePendingDeepLink.asStateFlow()

    fun handleDeepLink(uri: String?) {
        mutablePendingDeepLink.value = uri?.trim()?.takeIf(::isBitcoinLink)
    }

    fun consumeDeepLink() {
        mutablePendingDeepLink.value = null
    }

    companion object {
        fun isBitcoinLink(uri: String): Boolean = uri.trim().startsWith("bitcoin:", ignoreCase = true)
    }
}
