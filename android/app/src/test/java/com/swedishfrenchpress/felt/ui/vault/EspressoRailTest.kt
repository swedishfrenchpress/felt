package com.swedishfrenchpress.felt.ui.vault

import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.IcuDatePatternsRule
import com.swedishfrenchpress.felt.Core.Vault.EspressoCheck
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.EspressoIndex
import com.swedishfrenchpress.felt.Core.Vault.EspressoOutcome
import java.text.NumberFormat
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val SPEND = "4b1f09c2e7a35d6810f2c4b9a7e06d13c58b2f7a9e41d0c63b85f27e19ad04c7"
private const val FUNDING = "c81d3a5f02b9e47c6d10a83f5e27b94c1d06f8a2e53b7c90d41e6a28f7b3c05e"

/** When the list was written, and the clock the rail is read at: two hours later, the same day in UTC. */
private const val UPDATED_MILLIS = 1_796_590_735_000L
private const val NOW_MILLIS = UPDATED_MILLIS + 2 * 60 * 60 * 1000L

/**
 * Espresso's check as three steps on a rail, under the block card (iOS
 * `EspressoCheckSection`): In a Bitcoin block, On Espresso's list and Spend
 * checked, stamped with the spend's block time and when their list had it.
 */
class EspressoRailTest {
    @get:Rule
    val icu = IcuDatePatternsRule()

    private val dates = DateDisplay(locale = Locale.US, uses24HourClock = true, zone = ZoneOffset.UTC)

    private fun check(relay: Boolean = true): EspressoCheck {
        val json = """
        {"version":1,"chain":"main","updated":1796590735,"start_height":978243,
         "tip":{"height":979065,"hash":"00"},
         "entries":[
          {"id":"x","txid":"$FUNDING","kind":"funding","n":0,"height":978925,"time":1796570412,"value":50000,
           "spent_by":{"txid":"$SPEND","input":0,"height":978931},"derived":true,"details":{},
           "checks":{"script_hash":true},"ok":true},
          {"id":"y","txid":"$SPEND","kind":"spend","n":0,"level":72,"height":978931,"time":1796574120,
           "value":50000,"funding":{"txid":"$FUNDING","vout":0,"height":978925},
           "checks":{"script_hash":true,"relay":$relay,"model":true,"consensus":true,"rebuilt":true,"arrangements":true,"t_lengths":true},
           "ok":true,"details":{}}
         ],"mempool":[]}
        """
        val outcome = EspressoIndex.decode(json.toByteArray()).outcome(SPEND, FUNDING, 978_931)
        return (outcome as EspressoOutcome.Listed).check
    }

    private fun steps(state: EspressoChecks.State, ticked: Int = 7, isLooking: Boolean = false) =
        espressoSteps(state, ticked, isLooking, onLookAgain = {}, nowMillis = NOW_MILLIS, dates = dates)

    @Test
    fun theThreeStepsAreTheSpendsBlockTheListAndTheChecks() {
        val steps = steps(EspressoChecks.State.Checked(check()))
        assertEquals(listOf("In a Bitcoin block", "On Espresso's list", "Spend checked"), steps.map { it.title })
        assertEquals(listOf(RailMark.Done, RailMark.Done, RailMark.Done), steps.map { it.mark })
        assertEquals("Block ${NumberFormat.getIntegerInstance().format(978_931)}", steps[0].line)
        assertEquals("Found on their list", steps[1].line)
        assertEquals("7 of 7 checks passed", steps[2].line)
        // Espresso's own steps carry their mark; the block is Bitcoin's.
        assertEquals(listOf(null, RailCredit.Espresso, RailCredit.Espresso), steps.map { it.credit })
    }

    @Test
    fun eachStepIsStampedWithItsTime() {
        val steps = steps(EspressoChecks.State.Checked(check()))
        // The spend's block time, and when Espresso's list had it; the checks carry none.
        assertEquals("16:22:00", steps[0].stamp)
        assertEquals("20:58:55", steps[1].stamp)
        assertEquals("", steps[2].stamp)
    }

    @Test
    fun beforeItsBlockOnlyTheFirstStepRuns() {
        val steps = steps(EspressoChecks.State.WaitingForBlock)
        assertEquals(listOf(RailMark.Running, RailMark.Future, RailMark.Future), steps.map { it.mark })
        assertEquals("Waiting for its block. Espresso checks only spends in a block.", steps[0].line)
        assertNull(steps[1].line)
        assertEquals(listOf("", "", ""), steps.map { it.stamp })
    }

    @Test
    fun notOnTheListYetOffersLookAgain() {
        val state = EspressoChecks.State.NotListed(lookedAtMillis = NOW_MILLIS - 60_000L, scannedPast = false, unreachable = false)
        val list = steps(state, isLooking = true)[1]
        assertEquals(RailMark.Running, list.mark)
        assertEquals("Not on it yet. They rebuild it about once a block, looked 1 minute ago", list.line)
        assertEquals("Look again", list.action?.title)
        assertEquals(true, list.action?.isBusy)

        val past = steps(EspressoChecks.State.NotListed(NOW_MILLIS, scannedPast = true, unreachable = false))[1]
        assertEquals(RailMark.Failed, past.mark)
        val unreachable = steps(EspressoChecks.State.NotListed(NOW_MILLIS, scannedPast = false, unreachable = true))[1]
        assertEquals("Couldn't reach Espresso's list", unreachable.line)
        assertNotNull(unreachable.action)
    }

    @Test
    fun theChecksTickInThenSayHowTheyWent() {
        val ticking = steps(EspressoChecks.State.Checked(check()), ticked = 3)[2]
        assertEquals(RailMark.Running, ticking.mark)
        assertEquals(7 to 3, ticking.ticks)
        val failed = steps(EspressoChecks.State.Checked(check(relay = false)))[2]
        assertEquals(RailMark.Failed, failed.mark)
        assertEquals("1 of 7 checks did not pass", failed.line)
    }

    @Test
    fun theFoldedLineSaysTheVerdict() {
        assertEquals("Passed all 7 checks", espressoSettledLine(check()))
        assertEquals("1 of 7 checks did not pass", espressoSettledLine(check(relay = false)))
    }

    @Test
    fun theWordsUseNoSeparatorsOrArrows() {
        val states = listOf(
            EspressoChecks.State.WaitingForBlock,
            EspressoChecks.State.Looking,
            EspressoChecks.State.NotListed(NOW_MILLIS, scannedPast = true, unreachable = false),
            EspressoChecks.State.Checked(check()),
        )
        for (state in states) {
            for (step in steps(state)) {
                val text = listOfNotNull(step.title, step.line, step.spoken).joinToString(" ")
                assertFalse(text, text.any { it in "·•→←↗" })
            }
        }
    }
}
