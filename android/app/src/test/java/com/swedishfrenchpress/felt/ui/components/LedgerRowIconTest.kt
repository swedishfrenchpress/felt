package com.swedishfrenchpress.felt.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the unified ledger and vault row icon glyph mapping (twin of iOS
 * `VaultRowTests.testLedgerRowIconSymbolsDistinguishQuietAndLiveProtectedStates`).
 */
class LedgerRowIconTest {
    @Test
    fun `quiet rows use outlined arrows and padlocks`() {
        assertEquals(Icons.Outlined.ArrowDownward, LedgerRowIconGlyph.Incoming.icon(inverted = false))
        assertEquals(Icons.Outlined.ArrowUpward, LedgerRowIconGlyph.Outgoing.icon(inverted = false))
        assertEquals(QuietLockIcon, LedgerRowIconGlyph.Locked.icon(inverted = false))
        assertEquals(QuietLockOpenIcon, LedgerRowIconGlyph.Unlocked.icon(inverted = false))
    }

    @Test
    fun `live protected vault uses filled lock on inverted ink`() {
        assertEquals(Icons.Filled.Lock, LedgerRowIconGlyph.Locked.icon(inverted = true))
        assertEquals(Icons.Filled.LockOpen, LedgerRowIconGlyph.Unlocked.icon(inverted = true))
        assertEquals(Icons.Outlined.ArrowDownward, LedgerRowIconGlyph.Incoming.icon(inverted = true))
        assertEquals(Icons.Outlined.ArrowUpward, LedgerRowIconGlyph.Outgoing.icon(inverted = true))
    }

    @Test
    fun `isLock classifies padlocks separately from directional arrows`() {
        assertTrue(LedgerRowIconGlyph.Locked.isLock)
        assertTrue(LedgerRowIconGlyph.Unlocked.isLock)
        assertFalse(LedgerRowIconGlyph.Incoming.isLock)
        assertFalse(LedgerRowIconGlyph.Outgoing.isLock)
    }
}
