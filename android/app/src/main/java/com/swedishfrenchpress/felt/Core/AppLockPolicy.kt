package com.swedishfrenchpress.felt.Core

/** Time away shorter than this doesn't re-lock: five minutes, as on iOS. */
internal const val AppLockGracePeriodMillis = 5 * 60_000L

internal data class AppLockRuntime(
    val state: AppLockState,
    val backgroundedAtMillis: Long? = null,
    val pendingActiveCheck: Boolean = false,
)

internal object AppLockPolicy {
    /**
     * The lock as the app's process starts: locked whenever App Lock is on
     * and the phone can authenticate, whatever the wallet's state, as on iOS.
     * The setting outlives Delete Wallet, so onboarding, a restore's scan
     * picked up again or a sealed wallet not yet opened start locked too.
     */
    fun initial(isAvailable: Boolean, appLockEnabled: Boolean = false): AppLockRuntime {
        val state = AppLockState(isAvailable = isAvailable)
        return AppLockRuntime(state = if (appLockEnabled && isAvailable) state.locked() else state)
    }

    fun setEnabled(
        runtime: AppLockRuntime,
        enabled: Boolean,
        isAvailable: Boolean = runtime.state.isAvailable,
    ): AppLockRuntime =
        if (enabled) {
            runtime.copy(state = runtime.state.copy(isAvailable = isAvailable))
        } else {
            runtime.copy(
                state = runtime.state.copy(isAvailable = isAvailable).unlocked(),
                backgroundedAtMillis = null,
                pendingActiveCheck = false,
            )
        }

    fun appResignedActive(
        runtime: AppLockRuntime,
        appLockEnabled: Boolean,
        nowMillis: Long,
    ): AppLockRuntime {
        val current = runtime.state
        if (!appLockEnabled || current.isAuthenticating) return runtime
        return runtime.copy(
            state = current.copy(isObscured = true),
            backgroundedAtMillis = runtime.backgroundedAtMillis ?: nowMillis,
        )
    }

    /**
     * Called when the app process truly enters the background (ProcessLifecycleOwner ON_STOP).
     * Records the background timestamp and raises the cover even if a BiometricPrompt is in flight,
     * so backgrounding mid-prompt cannot bypass the 5-minute App Lock timeout.
     */
    fun appEnteredBackground(
        runtime: AppLockRuntime,
        appLockEnabled: Boolean,
        nowMillis: Long,
    ): AppLockRuntime {
        val current = runtime.state
        if (!appLockEnabled) return runtime
        return runtime.copy(
            state = current.copy(isObscured = true),
            backgroundedAtMillis = runtime.backgroundedAtMillis ?: nowMillis,
        )
    }

    fun appBecameActive(
        runtime: AppLockRuntime,
        appLockEnabled: Boolean,
        nowMillis: Long,
        gracePeriodMillis: Long = AppLockGracePeriodMillis,
    ): AppLockRuntime {
        val current = runtime.state
        if (!appLockEnabled) return runtime
        if (current.isAuthenticating) {
            return runtime.copy(pendingActiveCheck = true)
        }
        if (current.isLocked) {
            return runtime.copy(state = current.copy(isObscured = true), pendingActiveCheck = false)
        }
        val shouldRelock = runtime.backgroundedAtMillis
            ?.let { elapsed -> nowMillis - elapsed < 0L || nowMillis - elapsed >= gracePeriodMillis } == true
        val state = if (shouldRelock) current.locked() else current.copy(isObscured = false)
        return runtime.copy(state = state, backgroundedAtMillis = null, pendingActiveCheck = false)
    }

    fun refreshAvailability(
        runtime: AppLockRuntime,
        appLockEnabled: Boolean,
        isAvailable: Boolean,
    ): AppLockRuntime {
        val availableState = runtime.state.copy(isAvailable = isAvailable)
        return runtime.copy(
            state = if (!isAvailable && appLockEnabled) availableState.unlocked() else availableState,
            backgroundedAtMillis = if (!isAvailable && appLockEnabled) null else runtime.backgroundedAtMillis,
        )
    }

    fun authenticating(runtime: AppLockRuntime, isAuthenticating: Boolean): AppLockRuntime =
        runtime.copy(state = runtime.state.copy(isAuthenticating = isAuthenticating))

    fun authenticated(runtime: AppLockRuntime): AppLockRuntime =
        runtime.copy(state = runtime.state.unlocked(), backgroundedAtMillis = null, pendingActiveCheck = false)

    private fun AppLockState.locked(): AppLockState =
        copy(isLocked = true, isObscured = true)

    private fun AppLockState.unlocked(): AppLockState =
        copy(isLocked = false, isObscured = false)
}
