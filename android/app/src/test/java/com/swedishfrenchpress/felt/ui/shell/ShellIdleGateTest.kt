package com.swedishfrenchpress.felt.ui.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellIdleGateTest {
    @Test
    fun idleWhenEverySurfaceIsClearAndRuntimeReady() {
        assertTrue(
            shellIsIdleForInterrupt(
                isRuntimeReady = true,
                flowActive = false,
                scannerVisible = false,
                locked = false,
            ),
        )
    }

    @Test
    fun anyBusySurfaceDefersInterrupts() {
        assertFalse(
            shellIsIdleForInterrupt(isRuntimeReady = false, flowActive = false, scannerVisible = false, locked = false),
        )
        assertFalse(
            shellIsIdleForInterrupt(isRuntimeReady = true, flowActive = true, scannerVisible = false, locked = false),
        )
        assertFalse(
            shellIsIdleForInterrupt(isRuntimeReady = true, flowActive = false, scannerVisible = true, locked = false),
        )
        assertFalse(
            shellIsIdleForInterrupt(isRuntimeReady = true, flowActive = false, scannerVisible = false, locked = true),
        )
    }
}
