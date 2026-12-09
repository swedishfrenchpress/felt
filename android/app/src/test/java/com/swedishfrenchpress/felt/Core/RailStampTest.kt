package com.swedishfrenchpress.felt.Core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** The clock times on a rail: the same cases as the iPhone's `ShrincsMoveTimelineTests`. */
class RailStampTest {
    @get:Rule
    val icu = IcuDatePatternsRule()

    private val zone = ZoneId.of("Europe/Stockholm")
    private val dates = DateDisplay(locale = Locale.UK, uses24HourClock = true, zone = zone)
    private val today = ZonedDateTime.of(2027, 1, 15, 15, 55, 12, 0, zone).toInstant().toEpochMilli()

    @Test
    fun theFirstStampCarriesTheDateWhenItWasNotToday() {
        val todays = RailStamp.stamps(
            listOf(RailStamp.Moment(today, since = false), null, RailStamp.Moment(today, since = true)),
            nowMillis = today,
            dates = dates,
        )
        assertEquals("", todays[1])
        assertEquals(RailStamp.text(today, withDate = false, dates = dates), todays[0])
        assertEquals("15:55:12", todays[0])
        assertTrue(todays[2].startsWith("since "))

        val lastWeek = today - 7 * 86_400_000L
        val old = RailStamp.stamps(
            listOf(null, RailStamp.Moment(lastWeek, since = false), RailStamp.Moment(lastWeek, since = false)),
            nowMillis = today,
            dates = dates,
        )
        assertEquals("", old[0])
        assertEquals(RailStamp.text(lastWeek, withDate = true, dates = dates), old[1])
        assertEquals("8 Jan, 15:55:12", old[1])
        assertEquals(RailStamp.text(lastWeek, withDate = false, dates = dates), old[2])
    }

    @Test
    fun doneAtCarriesTheDayOnlyWhenNotToday() {
        assertEquals("done at 15:55", RailStamp.doneAt(today, nowMillis = today + 60_000, dates = dates))
        assertEquals("done 15 Jan at 15:55", RailStamp.doneAt(today, nowMillis = today + 2 * 86_400_000L, dates = dates))
    }

    @Test
    fun anAmericanPhoneWritesItsOwnOrderAndClock() {
        val us = DateDisplay(locale = Locale.US, uses24HourClock = false, zone = zone)
        assertEquals("3:55:12 PM", RailStamp.text(today, withDate = false, dates = us))
        assertEquals("Jan 8, 3:55:12 PM", RailStamp.text(today - 7 * 86_400_000L, withDate = true, dates = us))
    }
}
