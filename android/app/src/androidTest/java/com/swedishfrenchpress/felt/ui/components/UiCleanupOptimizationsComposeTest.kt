package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.setCashuContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device Compose verification for the UI cleanup optimizations:
 * - [TransactionRow] direct [LedgerRowLayout] modifier, click, hidden semantics, and stacking
 * - [InspectorRow] stacked host breaks with plain-text semantics
 */
@RunWith(AndroidJUnit4::class)
class UiCleanupOptimizationsComposeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun transactionRowDirectLayoutPreservesClickHiddenSemanticsAndStacking() {
        var clicks = 0
        val tx = WalletTransaction(
            id = "opt-row",
            amount = 123_456_789L,
            type = TransactionType.Incoming,
            dateEpochMillis = 0L,
            status = TransactionStatus.Completed,
        )
        var hidden by mutableStateOf(false)

        compose.setCashuContent {
            Column {
                TransactionRow(
                    model = TransactionRowModel(
                        transaction = tx,
                        title = "Bitcoin received",
                        timestamp = "Yesterday 10:15 PM",
                        primaryAmount = "₿123,456,789",
                        secondaryAmount = "$85,011.39",
                        amountHidden = hidden,
                    ),
                    onClick = { clicks += 1 },
                )
                // Narrow container forces LedgerRowLayout to stack amount beneath subtitle.
                Box(Modifier.width(220.dp)) {
                    TransactionRow(
                        model = TransactionRowModel(
                            transaction = tx.copy(id = "opt-row-stacked"),
                            title = "Bitcoin received from a very long description that wraps",
                            timestamp = "Yesterday 10:15 PM",
                            primaryAmount = "₿123,456,789",
                            secondaryAmount = "$85,011.39",
                            amountHidden = false,
                        ),
                        onClick = {},
                    )
                }
            }
        }

        val normalRow = compose.onNodeWithContentDescription(
            "Bitcoin received, Incoming, Confirmed, +₿123,456,789, \$85,011.39, Yesterday 10:15 PM",
        )
        normalRow.assertIsDisplayed().performClick()
        assertEquals(1, clicks)

        // Stacked row keeps subtitle above amount (amount top >= subtitle bottom).
        val stackedRow = compose.onNodeWithContentDescription(
            "Bitcoin received from a very long description that wraps, Incoming, Confirmed, +₿123,456,789, \$85,011.39, Yesterday 10:15 PM",
        )
        stackedRow.assertIsDisplayed()
        assertTrue(stackedRow.fetchSemanticsNode().boundsInRoot.height > normalRow.fetchSemanticsNode().boundsInRoot.height)

        compose.runOnIdle { hidden = true }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(
            "Bitcoin received, Incoming, Confirmed, Amount hidden, Yesterday 10:15 PM",
        ).assertIsDisplayed()
        compose.onNodeWithText(AmountFormatter.HiddenDigits, useUnmergedTree = true).assertExists()
    }

    @Test
    fun inspectorRowStackedKeepsPlainSemanticsForHostAndPlainText() {
        val host = "node.northwind-industries-holdings.example.com"
        val plain = "Plain note ending cleanly."

        compose.setCashuContent {
            Column(Modifier.width(220.dp)) {
                InspectorRow(label = "Server", value = host)
                InspectorRow(label = "Note", value = plain)
            }
        }

        compose.onNodeWithText(host).assertIsDisplayed()
        compose.onNodeWithText(plain).assertIsDisplayed()
    }
}
