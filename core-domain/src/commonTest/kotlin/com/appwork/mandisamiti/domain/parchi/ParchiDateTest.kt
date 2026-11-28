package com.appwork.mandisamiti.domain.parchi

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ParchiDateTest {
    private val ist = TimeZone.of("Asia/Kolkata")
    private val today = LocalDate(2026, 11, 28)

    @Test
    fun todayAndThirtyDaysBackAreAllowed() {
        assertTrue(ParchiDate.isAllowed(today, today))
        assertTrue(ParchiDate.isAllowed(LocalDate(2026, 10, 29), today)) // today minus 30
    }

    @Test
    fun thirtyOneDaysBackAndTomorrowAreRejected() {
        assertFalse(ParchiDate.isAllowed(LocalDate(2026, 10, 28), today)) // today minus 31
        assertFalse(ParchiDate.isAllowed(LocalDate(2026, 11, 29), today)) // tomorrow
    }

    @Test
    fun todayFollowsLocalMidnightNotUtc() {
        // 23:59:59 IST on 28 Nov is 18:29:59 UTC: still 28 Nov locally.
        assertEquals(today, ParchiDate.today(Instant.parse("2026-11-28T18:29:59Z"), ist))
        // 00:00:01 IST on 29 Nov is 18:30:01 UTC on 28 Nov: already 29 Nov locally.
        assertEquals(LocalDate(2026, 11, 29), ParchiDate.today(Instant.parse("2026-11-28T18:30:01Z"), ist))
    }

    @Test
    fun parchiTimestampKeepsPickedDayAndCurrentTimeOfDay() {
        val noonIst = Instant.parse("2026-11-28T06:30:00Z") // 12:00 IST
        val p = ParchiDate.parchiTimestamp(LocalDate(2026, 11, 20), noonIst, ist)
        assertEquals(Instant.parse("2026-11-20T06:30:00Z").toEpochMilliseconds(), p)
    }

    @Test
    fun parchiTimestampNearMidnightStaysOnPickedDay() {
        val justBeforeMidnight = Instant.parse("2026-11-28T18:29:59Z") // 23:59:59 IST
        val p = ParchiDate.parchiTimestamp(LocalDate(2026, 11, 20), justBeforeMidnight, ist)
        assertEquals(LocalDate(2026, 11, 20), ParchiDate.dayOf(p, ist))
    }

    @Test
    fun cashTimestampIsParchiTimeForParchiChipAndNowForToday() {
        val now = Instant.parse("2026-11-28T05:30:00Z")
        val old = LocalDate(2026, 11, 20)
        assertEquals(
            ParchiDate.parchiTimestamp(old, now, ist),
            ParchiDate.cashTimestamp(CashDay.PARCHI_DATE, old, now, ist),
        )
        assertEquals(now.toEpochMilliseconds(), ParchiDate.cashTimestamp(CashDay.TODAY, old, now, ist))
    }
}
