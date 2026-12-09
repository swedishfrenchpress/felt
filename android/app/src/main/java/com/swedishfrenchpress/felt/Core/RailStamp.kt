package com.swedishfrenchpress.felt.Core

import java.time.Instant

/**
 * The clock times on a rail (iOS `RailStamp`): to the second, since its early
 * steps land seconds apart, with the date in front when it is not today.
 * Written in the phone's region and on the phone's clock, as [DateDisplay]
 * writes them.
 */
object RailStamp {
    /** When a step happened: when it landed, or since when it has run. */
    data class Moment(val epochMillis: Long, val since: Boolean)

    fun text(epochMillis: Long, withDate: Boolean, dates: DateDisplay = DateDisplay()): String =
        if (withDate) {
            "${dates.monthDay(epochMillis)}, ${dates.timeWithSeconds(epochMillis)}"
        } else {
            dates.timeWithSeconds(epochMillis)
        }

    /**
     * Stamps a rail's steps: the first one that has a time carries the date
     * too when it was not today, so the rest can be read from it. A step with
     * no moment gets an empty stamp.
     */
    fun stamps(
        moments: List<Moment?>,
        nowMillis: Long = System.currentTimeMillis(),
        dates: DateDisplay = DateDisplay(),
    ): List<String> {
        val first = moments.firstOrNull { it != null }
        val needsDate = first != null && !isSameDay(first.epochMillis, nowMillis, dates)
        var dated = false
        return moments.map { moment ->
            if (moment == null) return@map ""
            val withDate = needsDate && !dated
            dated = true
            val time = text(moment.epochMillis, withDate, dates)
            if (moment.since) "since $time" else time
        }
    }

    /** "done at 15:55", or "done 9 Dec at 15:55" another day. */
    fun doneAt(
        epochMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
        dates: DateDisplay = DateDisplay(),
    ): String {
        val time = dates.time(epochMillis)
        if (isSameDay(epochMillis, nowMillis, dates)) return "done at $time"
        return "done ${dates.monthDay(epochMillis)} at $time"
    }

    private fun isSameDay(a: Long, b: Long, dates: DateDisplay): Boolean =
        Instant.ofEpochMilli(a).atZone(dates.zone).toLocalDate() ==
            Instant.ofEpochMilli(b).atZone(dates.zone).toLocalDate()
}
