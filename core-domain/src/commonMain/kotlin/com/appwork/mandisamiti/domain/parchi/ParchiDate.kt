package com.appwork.mandisamiti.domain.parchi

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.Instant
import kotlinx.datetime.atTime
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

enum class CashDay { PARCHI_DATE, TODAY }

object ParchiDate {
    const val MAX_BACKDATE_DAYS: Int = 30

    /** Local calendar date for [now] in [timeZone]. */
    fun today(now: Instant, timeZone: TimeZone): LocalDate =
        now.toLocalDateTime(timeZone).date

    /** Local calendar date of an epoch-millis timestamp in [timeZone]. */
    fun dayOf(epochMs: Long, timeZone: TimeZone): LocalDate =
        Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(timeZone).date

    /** Allowed: today and up to 30 days before it. Future dates are rejected. */
    fun isAllowed(date: LocalDate, today: LocalDate): Boolean =
        date <= today && date >= today.minus(DatePeriod(days = MAX_BACKDATE_DAYS))

    /** P: the picked local date combined with the current local time of day. */
    fun parchiTimestamp(date: LocalDate, now: Instant, timeZone: TimeZone): Long {
        val timeOfDay = now.toLocalDateTime(timeZone).time
        return date.atTime(timeOfDay).toInstant(timeZone).toEpochMilliseconds()
    }

    /** C: P when the parchi-date chip is chosen, the current time when आज is chosen. */
    fun cashTimestamp(
        chosen: CashDay,
        parchiDate: LocalDate,
        now: Instant,
        timeZone: TimeZone,
    ): Long = when (chosen) {
        CashDay.PARCHI_DATE -> parchiTimestamp(parchiDate, now, timeZone)
        CashDay.TODAY -> now.toEpochMilliseconds()
    }
}
