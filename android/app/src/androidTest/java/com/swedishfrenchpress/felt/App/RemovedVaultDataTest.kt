package com.swedishfrenchpress.felt.App

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemovedVaultDataTest {
    @Test
    fun clearsOnlyTheRemovedVaultsKeys() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("shrincs", Context.MODE_PRIVATE)
            .edit()
            .putInt("shrincs.nextLeaf.mainnet.abc", 12)
            .commit()
        context.getSharedPreferences("vault-moves", Context.MODE_PRIVATE)
            .edit()
            .putString("moves", "[]")
            .commit()
        context.getSharedPreferences("felt.vault", Context.MODE_PRIVATE)
            .edit()
            .putString("vault.selectedRail", "pqsb")
            .putBoolean("vault.nerdMode", true)
            .commit()

        RemovedVaultData.clear(context)

        assertFalse(
            context.getSharedPreferences("shrincs", Context.MODE_PRIVATE)
                .contains("shrincs.nextLeaf.mainnet.abc"),
        )
        assertFalse(
            context.getSharedPreferences("vault-moves", Context.MODE_PRIVATE)
                .contains("moves"),
        )
        val vaultPrefs = context.getSharedPreferences("felt.vault", Context.MODE_PRIVATE)
        assertNull(vaultPrefs.getString("vault.selectedRail", null))
        assertTrue(vaultPrefs.getBoolean("vault.nerdMode", false))
    }
}
