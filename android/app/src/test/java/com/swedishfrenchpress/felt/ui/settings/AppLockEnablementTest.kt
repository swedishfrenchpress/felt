package com.swedishfrenchpress.felt.ui.settings

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockEnablementTest {
    @Test
    fun successfulAuthenticationEnablesAppLockOnlyAfterChallengeCompletes() = runBlocking {
        val events = mutableListOf<String>()
        var enabled = false

        val authenticated = enableAppLockAfterAuthentication(
            authenticate = {
                events += "authenticated"
                true
            },
            setEnabled = {
                enabled = it
                events += "persisted"
            },
        )

        assertTrue(authenticated)
        assertTrue(enabled)
        assertEquals(listOf("authenticated", "persisted"), events)
    }

    @Test
    fun cancelledOrFailedAuthenticationLeavesAppLockDisabled() = runBlocking {
        var enabled = false

        val authenticated = enableAppLockAfterAuthentication(
            authenticate = { false },
            setEnabled = { enabled = it },
        )

        assertFalse(authenticated)
        assertFalse(enabled)
    }

    @Test
    fun disablingAppLockRequiresAuthentication() = runBlocking {
        var enabled = true
        assertFalse(
            disableAppLockAfterAuthentication(
                authenticate = { false },
                setDisabled = { enabled = false },
            ),
        )
        assertTrue(enabled)

        assertTrue(
            disableAppLockAfterAuthentication(
                authenticate = { true },
                setDisabled = { enabled = false },
            ),
        )
        assertFalse(enabled)
    }

    @Test
    fun disablingLockBeforeSendingRequiresAuthentication() = runBlocking {
        var lockBeforeSending = true
        assertFalse(
            disableLockBeforeSendingAfterAuthentication(
                authenticate = { false },
                setDisabled = { lockBeforeSending = false },
            ),
        )
        assertTrue(lockBeforeSending)

        assertTrue(
            disableLockBeforeSendingAfterAuthentication(
                authenticate = { true },
                setDisabled = { lockBeforeSending = false },
            ),
        )
        assertFalse(lockBeforeSending)
    }
}
