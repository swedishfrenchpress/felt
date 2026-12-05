package com.swedishfrenchpress.felt.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class WalletFlowHandoffCoordinatorTest {
    @Test
    fun destinationDispatchesOnlyAfterSheetDismissalCompletes() {
        val events = mutableListOf<Any>()
        val coordinator = WalletFlowHandoffCoordinator()

        coordinator.request(FlowHandoffDestination.Scanner) {
            events += "close-sheet"
        }
        assertEquals(listOf<Any>("close-sheet"), events)

        coordinator.completeDismissal { events += it }
        assertEquals(listOf("close-sheet", FlowHandoffDestination.Scanner), events)
    }

    @Test
    fun completedHandoffIsConsumedExactlyOnce() {
        val dispatched = mutableListOf<FlowHandoffDestination>()
        val coordinator = WalletFlowHandoffCoordinator()
        coordinator.request(FlowHandoffDestination.History) {}

        repeat(2) {
            coordinator.completeDismissal { dispatched += it }
        }

        assertEquals(listOf(FlowHandoffDestination.History), dispatched)
    }

    @Test
    fun secondRequestBeforeDismissalReplacesTheFirst() {
        val dispatched = mutableListOf<FlowHandoffDestination>()
        val coordinator = WalletFlowHandoffCoordinator()
        coordinator.request(FlowHandoffDestination.Scanner) {}
        coordinator.request(FlowHandoffDestination.Wallet) {}

        coordinator.completeDismissal { dispatched += it }

        assertEquals(listOf(FlowHandoffDestination.Wallet), dispatched)
    }

    @Test
    fun plainDismissalDispatchesNothing() {
        val dispatched = mutableListOf<FlowHandoffDestination>()
        WalletFlowHandoffCoordinator().completeDismissal { dispatched += it }
        assertEquals(emptyList<FlowHandoffDestination>(), dispatched)
    }
}
