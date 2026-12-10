package com.swedishfrenchpress.felt.ui.vault

import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Liquid vault's picture: the same values as the iPhone's `ShrincsUnfoldTests`. */
class ShrincsUnfoldTest {
    private val g = ShrincsUnfold

    @Test
    fun theFirstLeavesSitInTheirOwnSlots() {
        for (leaf in 1..4) {
            val w = g.window(leaf)
            assertEquals(1, w.start)
            assertEquals(leaf - 1, w.liveSlot)
            assertFalse(w.hasAbove)
            assertTrue(w.hasBelow)
        }
    }

    @Test
    fun theWindowSlidesWithTheLiveLeafInTheFourthSlot() {
        for (leaf in listOf(5, 42, 120, 187)) {
            val w = g.window(leaf)
            assertEquals(leaf - 3, w.start)
            assertEquals(3, w.liveSlot)
        }
    }

    @Test
    fun noLeafIsLiveOnceAllAreSpent() {
        assertNull(g.window(191).liveSlot)
    }

    @Test
    fun theWindowNeverMovesMoreThanOneLeafAtATime() {
        for (leaf in 1..190) {
            val step = g.window(leaf + 1).start - g.window(leaf).start
            assertTrue("Leaf $leaf moved the comb by $step", step == 0 || step == 1)
        }
    }

    @Test
    fun theSampleIsAValidSignaturesDigits() {
        assertEquals(64, g.sampleChainSteps.size)
        assertEquals(g.CHAIN_STEPS_TOTAL, g.sampleChainSteps.sum())
        assertTrue(g.sampleChainSteps.all { it in 0..3 })
    }

    @Test
    fun theChainsStandInsideThePictureUnderTheComb() {
        for (i in 0 until g.CHAIN_COUNT) {
            val c = g.chain(i)
            assertTrue(c.x + g.CHAIN_SIDE / 2 <= g.WIDTH && c.y + g.CHAIN_SIDE / 2 <= g.HEIGHT)
            assertTrue(c.y > g.leaf((g.VISIBLE_LEAVES - 1).toFloat()).y)
        }
    }

    @Test
    fun theTreeAloneHoldsTheWholeTreeAndNoneOfTheChains() {
        assertTrue(g.TREE_HEIGHT < g.CHAIN_TOP)
        for (slot in 0 until g.VISIBLE_LEAVES) {
            assertTrue(g.leaf(slot.toFloat()).y + g.LIVE_LEAF_SIDE * 1.24f / 2 < g.TREE_HEIGHT)
        }
        for (cell in g.fallback) assertTrue(cell.center.y + g.FALLBACK_SIDE < g.TREE_HEIGHT)
    }

    @Test
    fun theFallbackIsTwoLayersOverFiveTrees() {
        assertEquals(25, g.fallback.size)
        assertEquals(15, g.fallback.count { it.part == ShrincsUnfold.FallbackPart.Trees })
        assertEquals(5, g.fallback.count { it.isTreeRoot })
    }

    @Test
    fun theBeatsComeInOrder() {
        for (leaf in listOf(1, 4, 120, 190)) {
            val t = g.timeline(leaf)
            val beats = listOf(t.foldStart, t.leafTurn, t.climbStart, t.climbEnd, t.pairStart, t.keyBloom, t.pairEnd, t.end)
            assertEquals(beats.sorted(), beats)
            assertTrue(t.rootTurn in t.climbStart..t.pairStart)
        }
    }

    @Test
    fun theUsualSpendMatchesItsKeyInAboutTwoSeconds() {
        val t = g.timeline(42)
        assertTrue(t.keyBloom in 1.5..2.3)
    }

    @Test
    fun reduceMotionTurnsEverythingAtOnce() {
        assertEquals(ShrincsUnfold.Timeline.atOnce, g.timeline(42, reduceMotion = true))
        assertEquals(ShrincsUnfold.Timeline.atOnce, g.fallbackTimeline(reduceMotion = true))
    }

    @Test
    fun theVaultHoldsUntilThePictureHasPlayed() {
        val path = ShrincsPath.Stateful(42)
        assertEquals(g.timeline(42).end + g.FOUND_HOLD, g.holdAfterFound(path, false), 1e-9)
        assertTrue(g.holdAfterFound(path, true) < g.holdAfterFound(path, false))
    }

    @Test
    fun aRunIsWalkedByDistance() {
        val run = g.statefulRun
        assertEquals(run.first(), g.point(run, 0.0))
        assertEquals(run.last(), g.point(run, 1.0))
    }

    @Test
    fun theCurvesStartAndEndAtRest() {
        assertEquals(0.0, g.quickOut(0.0), 1e-9)
        assertEquals(1.0, g.quickOut(1.0), 1e-9)
        assertEquals(0.0, g.glide(0.0), 1e-9)
        assertEquals(1.0, g.glide(1.0), 1e-9)
        assertEquals(0.0, g.lift(0.0), 1e-9)
        assertEquals(0.0, g.lift(1.0), 1e-9)
    }

    @Test
    fun theFlickerHoldsForOneIntervalThenChanges() {
        val a = g.flicker(100.0, 64, 12, false)
        assertEquals(12, a.size)
        assertEquals(a, g.flicker(100.0 + 0.01, 64, 12, false))
        assertTrue((1..20).any { g.flicker(100.0 + it * 0.09, 64, 12, false) != a })
    }

    @Test
    fun theFlickerNeverAsksForMoreCellsThanThereAre() {
        assertEquals(3, g.flicker(5.0, 3, 12, false).size)
        assertTrue(g.flicker(5.0, 0, 12, false).isEmpty())
    }

    // region Waiting for the network: the same as the iPhone's

    @Test
    fun theLightClimbsEveryFewSecondsWhileItWaits() {
        assertNull("Nothing climbs the moment it is sent", g.pulse(0.2, null))
        assertEquals(0.5, g.pulse(g.PULSE_FIRST + g.PULSE_CLIMB / 2, null)!!.along, 0.001)
        assertNull("It rests between climbs", g.pulse(g.PULSE_FIRST + g.PULSE_CLIMB + 0.1, null))
        assertTrue(g.pulse(g.PULSE_FIRST + g.PULSE_EVERY + 0.1, null) != null)
        assertEquals(g.PULSE_FIRST + g.PULSE_EVERY, g.nextPulse(1.0), 1e-9)
    }

    @Test
    fun liquidsLightNeverStartsHalfwayUpAClimb() {
        val midClimb = g.PULSE_FIRST + g.PULSE_EVERY + 0.7
        val start = g.litStart(midClimb)
        assertEquals(g.PULSE_FIRST + g.PULSE_EVERY + g.PULSE_CLIMB, start, 1e-9)
        // The climb under way still finishes before Liquid's starts.
        assertTrue(g.pulse(start - 0.1, start) != null)
        val resting = g.PULSE_FIRST + g.PULSE_CLIMB + 0.3
        assertEquals(resting, g.litStart(resting), 1e-9)
        // No new climb starts over Liquid's.
        assertNull(g.pulse(start + g.PULSE_EVERY, start))
    }

    @Test
    fun onceLiquidHasItTheLightClimbsSlowerAndPalerWhileSideSwapWorks() {
        val lit = 10.0
        // Liquid's own climb, then a rest the length of a slow beat.
        assertNull(g.pulse(lit + 1.0, lit))
        val later = g.pulse(lit + g.PULSE_EVERY_LATER + g.PULSE_CLIMB / 2, lit)!!
        assertTrue(later.later)
        assertEquals(0.5, later.along, 0.001)
        assertEquals(lit + g.PULSE_EVERY_LATER, g.nextPulse(lit + 0.5, lit), 1e-9)
        assertEquals(lit + 2 * g.PULSE_EVERY_LATER, g.nextPulse(lit + g.PULSE_EVERY_LATER + 0.5, lit), 1e-9)
    }

    @Test
    fun theLightsCurveIsTheStrongEaseInOut() {
        assertEquals(0.0, g.climbCurve(0.0), 1e-9)
        assertEquals(1.0, g.climbCurve(1.0), 1e-9)
        assertEquals(0.6, g.climbCurve(0.5), 0.02)
        assertTrue(g.climbCurve(0.2) < 0.08)
        assertTrue(g.climbCurve(0.8) > 0.92)
        val samples = (0..20).map { g.climbCurve(it / 20.0) }
        assertEquals("It never goes back down the path", samples.sorted(), samples)
    }

    @Test
    fun theSignedPathRunsFromTheLeafThroughItsRootToTheKey() {
        for (slot in 0 until g.VISIBLE_LEAVES) {
            val path = g.signedPath(slot, false)
            assertEquals(g.leaf(slot.toFloat()), path.first())
            assertEquals(g.key, path.last())
            assertTrue(g.statefulRoot in path)
            val root = g.rootShare(slot, false)
            assertTrue(root > 0 && root < 1)
        }
        assertEquals(g.fallbackRoot, g.signedPath(0, true).first())
    }

    // endregion
}
