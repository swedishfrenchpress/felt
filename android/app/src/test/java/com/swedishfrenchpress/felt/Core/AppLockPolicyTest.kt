package com.swedishfrenchpress.felt.Core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockPolicyTest {
    /**
     * iOS starts locked whenever App Lock is on and the phone can
     * authenticate. The lock knows nothing of the wallet, so this holds in
     * onboarding, during a restore's scan picked up again and before a
     * sealed wallet is opened, as much as on Home.
     */
    @Test
    fun aColdLaunchWithAppLockOnStartsLockedAndObscured() {
        val runtime = AppLockPolicy.initial(isAvailable = true, appLockEnabled = true)

        assertTrue(runtime.state.isLocked)
        assertTrue(runtime.state.isObscured)
        assertTrue(runtime.state.isAvailable)
        assertEquals(null, runtime.backgroundedAtMillis)
    }

    @Test
    fun aColdLaunchWithAppLockOffStartsUnlocked() {
        val runtime = AppLockPolicy.initial(isAvailable = true, appLockEnabled = false)

        assertFalse(runtime.state.isLocked)
        assertFalse(runtime.state.isObscured)
        assertTrue(runtime.state.isAvailable)
    }

    @Test
    fun aColdLaunchThatCannotAuthenticateStartsUnlockedEvenWithAppLockOn() {
        val runtime = AppLockPolicy.initial(isAvailable = false, appLockEnabled = true)

        assertFalse(runtime.state.isLocked)
        assertFalse(runtime.state.isObscured)
        assertFalse(runtime.state.isAvailable)
    }

    @Test
    fun aLockedColdLaunchStaysLockedThroughTheFirstForeground() {
        val launched = AppLockPolicy.initial(isAvailable = true, appLockEnabled = true)

        val active = AppLockPolicy.appBecameActive(
            runtime = launched,
            appLockEnabled = true,
            nowMillis = 1_000,
        )

        assertTrue(active.state.isLocked)
        assertTrue(active.state.isObscured)
    }

    @Test
    fun disablingAppLockUnlocksAndClearsBackgroundTime() {
        val locked = AppLockRuntime(
            state = AppLockState(isLocked = true, isObscured = true, isAvailable = true),
            backgroundedAtMillis = 10,
        )

        val runtime = AppLockPolicy.setEnabled(locked, enabled = false)

        assertFalse(runtime.state.isLocked)
        assertFalse(runtime.state.isObscured)
        assertEquals(null, runtime.backgroundedAtMillis)
    }

    @Test
    fun foregroundWithinGraceUnobscuresWithoutLocking() {
        val backgrounded = AppLockPolicy.appResignedActive(
            runtime = AppLockRuntime(state = AppLockState(isAvailable = true)),
            appLockEnabled = true,
            nowMillis = 1_000,
        )

        val runtime = AppLockPolicy.appBecameActive(
            runtime = backgrounded,
            appLockEnabled = true,
            nowMillis = 1_000 + AppLockGracePeriodMillis - 1,
        )

        assertFalse(runtime.state.isLocked)
        assertFalse(runtime.state.isObscured)
        assertEquals(null, runtime.backgroundedAtMillis)
    }

    @Test
    fun foregroundAfterGraceLocksAndStaysObscured() {
        val backgrounded = AppLockPolicy.appResignedActive(
            runtime = AppLockRuntime(state = AppLockState(isAvailable = true)),
            appLockEnabled = true,
            nowMillis = 1_000,
        )

        val runtime = AppLockPolicy.appBecameActive(
            runtime = backgrounded,
            appLockEnabled = true,
            nowMillis = 1_000 + AppLockGracePeriodMillis,
        )

        assertTrue(runtime.state.isLocked)
        assertTrue(runtime.state.isObscured)
        assertEquals(null, runtime.backgroundedAtMillis)
    }

    @Test
    fun backwardsClockJumpLocksFailClosed() {
        val backgrounded = AppLockPolicy.appResignedActive(
            runtime = AppLockRuntime(state = AppLockState(isAvailable = true)),
            appLockEnabled = true,
            nowMillis = 50_000,
        )

        val runtime = AppLockPolicy.appBecameActive(
            runtime = backgrounded,
            appLockEnabled = true,
            nowMillis = 49_000,
        )

        assertTrue(runtime.state.isLocked)
        assertTrue(runtime.state.isObscured)
        assertEquals(null, runtime.backgroundedAtMillis)
    }

    @Test
    fun unavailableRefreshUnlocksWhenSettingIsEnabled() {
        val locked = AppLockRuntime(
            state = AppLockState(isLocked = true, isObscured = true, isAvailable = true),
            backgroundedAtMillis = 1_000,
        )

        val runtime = AppLockPolicy.refreshAvailability(
            runtime = locked,
            appLockEnabled = true,
            isAvailable = false,
        )

        assertFalse(runtime.state.isLocked)
        assertFalse(runtime.state.isObscured)
        assertFalse(runtime.state.isAvailable)
        assertEquals(null, runtime.backgroundedAtMillis)
    }

    @Test
    fun authenticatingSuppressesLifecycleObscureAndRelock() {
        val authenticating = AppLockPolicy.authenticating(
            runtime = AppLockRuntime(state = AppLockState(isAvailable = true)),
            isAuthenticating = true,
        )

        val resigned = AppLockPolicy.appResignedActive(
            runtime = authenticating,
            appLockEnabled = true,
            nowMillis = 1_000,
        )
        val active = AppLockPolicy.appBecameActive(
            runtime = resigned,
            appLockEnabled = true,
            nowMillis = 1_000 + AppLockGracePeriodMillis,
        )

        assertTrue(active.state.isAuthenticating)
        assertFalse(active.state.isLocked)
        assertFalse(active.state.isObscured)
        assertEquals(null, active.backgroundedAtMillis)
    }

    @Test
    fun trueBackgroundingDuringAuthenticationStartsGraceClockAndLocksOnReturn() {
        val authenticating = AppLockPolicy.authenticating(
            runtime = AppLockRuntime(state = AppLockState(isAvailable = true)),
            isAuthenticating = true,
        )

        val backgrounded = AppLockPolicy.appEnteredBackground(
            runtime = authenticating,
            appLockEnabled = true,
            nowMillis = 1_000,
        )
        assertEquals(1_000L, backgrounded.backgroundedAtMillis)

        val activeWhileAuth = AppLockPolicy.appBecameActive(
            runtime = backgrounded,
            appLockEnabled = true,
            nowMillis = 1_000 + AppLockGracePeriodMillis,
        )
        assertTrue(activeWhileAuth.pendingActiveCheck)

        val finishedAuth = AppLockPolicy.authenticating(activeWhileAuth, isAuthenticating = false)
        val evaluated = AppLockPolicy.appBecameActive(
            runtime = finishedAuth,
            appLockEnabled = true,
            nowMillis = 1_000 + AppLockGracePeriodMillis,
        )
        assertTrue(evaluated.state.isLocked)
        assertTrue(evaluated.state.isObscured)
        assertFalse(evaluated.pendingActiveCheck)
    }
}
