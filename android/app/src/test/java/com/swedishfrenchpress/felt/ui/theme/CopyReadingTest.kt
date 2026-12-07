package com.swedishfrenchpress.felt.ui.theme

import com.swedishfrenchpress.felt.Core.Bitcoin.AddressGrouping
import com.swedishfrenchpress.felt.ui.theme.CashuMotion.CopyReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The copy reading's timing: one pass through the Receive tab's code and
 * address, shared by the drawing and the ticks. A port of iOS
 * `CopyReadingTests`.
 */
class CopyReadingTest {
    private val groups = AddressGrouping.groups("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu").size

    @Test
    fun eachCellStaysUnderTheInterfaceBudget() {
        assertTrue("One group's rise and settle is interface motion: under 300 ms", CopyReading.CELL_LENGTH < 0.3)
    }

    @Test
    fun groupsStartThirtyMillisecondsApart() {
        assertEquals(0.03, CopyReading.STRIDE, 0.0001)
    }

    @Test
    fun aNativeSegWitAddressIsReadInUnderSixTenthsOfASecond() {
        assertEquals(11, groups)
        assertEquals(0.58, CopyReading.duration(groups), 0.0001)
    }

    @Test
    fun aCellIsAtRestBeforeAndAfterItsTurn() {
        assertEquals(0.0, CopyReading.lift(-0.1), 0.0)
        assertEquals(0.0, CopyReading.lift(0.0), 0.0)
        assertEquals(0.0, CopyReading.lift(1.0), 0.0)
        assertEquals(0.0, CopyReading.lift(1.2), 0.0)
    }

    @Test
    fun aCellPeaksAtTheEndOfItsRise() {
        assertEquals(1.0, CopyReading.lift(CopyReading.RISE), 0.0001)
    }

    @Test
    fun theRiseStartsFast() {
        // A strong ease-out: a tenth of the way into the rise, the cell is
        // already well on its way, so it moves as its tick lands.
        assertTrue(CopyReading.lift(CopyReading.RISE * 0.1) > 0.3)
    }

    @Test
    fun theSettleIsGentlerThanTheRise() {
        val halfwayUp = CopyReading.lift(CopyReading.RISE * 0.5)
        val halfwayDown = CopyReading.lift(CopyReading.RISE + (1 - CopyReading.RISE) * 0.5)
        assertTrue(halfwayUp > halfwayDown)
    }

    @Test
    fun thereIsOneTickPerGroupAsEachGroupStarts() {
        val ticks = CopyReading.tickTimes(groups)
        assertEquals(groups, ticks.size)
        assertEquals(0.0, ticks.first(), 0.0)
        ticks.forEachIndexed { index, tick ->
            assertEquals(index * CopyReading.STRIDE, tick, 0.0001)
            assertEquals(
                "A group is still at rest the instant its tick plays",
                0.0,
                CopyReading.groupLift(tick, index),
                0.0001,
            )
            assertTrue("and moving straight after", CopyReading.groupLift(tick + 0.01, index) > 0)
        }
    }

    @Test
    fun theCodeIsReadTopToBottomAlongsideTheAddress() {
        val rows = 33
        val lastGroupStart = CopyReading.STRIDE * (groups - 1)
        // The top row starts with the first group, the bottom row with the last.
        assertTrue(CopyReading.rowLift(0.01, 0, rows, groups) > 0)
        assertEquals(0.0, CopyReading.rowLift(0.01, rows - 1, rows, groups), 0.0)
        assertTrue(CopyReading.rowLift(lastGroupStart + 0.01, rows - 1, rows, groups) > 0)
    }

    @Test
    fun everythingIsAtRestOnceTheReadingEnds() {
        val end = CopyReading.duration(groups)
        for (group in 0 until groups) {
            assertEquals(0.0, CopyReading.groupLift(end, group), 0.0001)
        }
        for (row in 0 until 33) {
            assertEquals(0.0, CopyReading.rowLift(end, row, 33, groups), 0.0001)
        }
    }
}
