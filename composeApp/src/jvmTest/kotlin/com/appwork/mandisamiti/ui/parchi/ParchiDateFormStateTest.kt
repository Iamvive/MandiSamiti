package com.appwork.mandisamiti.ui.parchi

import com.appwork.mandisamiti.domain.model.BillMode
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.domain.model.SellPartyKind
import com.appwork.mandisamiti.domain.parchi.CashDay
import com.appwork.mandisamiti.domain.parchi.ParchiDate
import com.appwork.mandisamiti.ui.buy.BuyEntryFormState
import com.appwork.mandisamiti.ui.sell.SellEntryFormState
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParchiDateFormStateTest {
    private val ist = TimeZone.of("Asia/Kolkata")
    private val fixedNow = Instant.parse("2026-11-28T05:30:00Z") // 11:00 IST on 28 Nov
    private val clock = object : Clock { override fun now() = fixedNow }
    private val oldDay = LocalDate(2026, 11, 20)
    private val parchiMs = Instant.parse("2026-11-20T05:30:00Z").toEpochMilliseconds() // 20 Nov 11:00 IST

    // ---- Buy ----

    @Test
    fun buyOldDateWithAdvanceNeedsCashDayAndBlocksUntilChosen() {
        val form = BuyEntryFormState()
        form.advancePaid = "1000"
        form.setParchiDate(oldDay)

        assertTrue(form.needsCashDay(clock, ist))
        assertNotNull(form.cashDayError(clock, ist))

        form.chooseCashDay(CashDay.PARCHI_DATE)
        assertNull(form.cashDayError(clock, ist))
    }

    @Test
    fun buyTodayOrNoAdvanceNeedsNoCashDay() {
        val form = BuyEntryFormState()
        form.advancePaid = "1000"
        form.setParchiDate(null) // आज
        assertFalse(form.needsCashDay(clock, ist))

        form.setParchiDate(oldDay)
        form.advancePaid = ""
        assertFalse(form.needsCashDay(clock, ist))
    }

    @Test
    fun buyChangingDateClearsCashDayChoice() {
        val form = BuyEntryFormState()
        form.advancePaid = "1000"
        form.setParchiDate(oldDay)
        form.chooseCashDay(CashDay.PARCHI_DATE)

        form.setParchiDate(LocalDate(2026, 11, 22))
        assertNull(form.cashDay)
    }

    @Test
    fun buyCashRowDatedParchiOnlyForParchiChip() {
        val form = BuyEntryFormState()
        form.advancePaid = "1000"
        form.setParchiDate(oldDay)

        form.chooseCashDay(CashDay.PARCHI_DATE)
        assertEquals(parchiMs, form.cashRowTimestamp(clock, ist))

        form.chooseCashDay(CashDay.TODAY)
        assertEquals(fixedNow.toEpochMilliseconds(), form.cashRowTimestamp(clock, ist))
    }

    @Test
    fun buyNewEntryDateIsParchiTimestampAndEditKeepsOriginal() {
        val form = BuyEntryFormState()
        form.advancePaid = "1000"
        form.setParchiDate(oldDay)
        form.chooseCashDay(CashDay.TODAY)

        val created = form.toBuyEntry(shopId = "shop", clock = clock, timeZone = ist)
        assertEquals(parchiMs, created.entryDate)
        assertEquals(fixedNow.toEpochMilliseconds(), created.createdAt)

        val edited = form.toBuyEntry(shopId = "shop", existingId = created.id, existingEntry = created, clock = clock, timeZone = ist)
        assertEquals(created.entryDate, edited.entryDate)
    }

    // ---- Sell ----

    @Test
    fun sellOldDateWithReceivedNeedsCashDay() {
        val form = SellEntryFormState()
        form.advanceReceived = "500"
        form.setParchiDate(oldDay)

        assertTrue(form.needsCashDay(clock, ist))
        assertNotNull(form.cashDayError(clock, ist))
        form.chooseCashDay(CashDay.PARCHI_DATE)
        assertNull(form.cashDayError(clock, ist))
        assertEquals(parchiMs, form.cashRowTimestamp(clock, ist))
    }

    @Test
    fun sellKhaateNeverNeedsCashDay() {
        val form = SellEntryFormState()
        form.isKhaate = true
        form.advanceReceived = "500"
        form.setParchiDate(oldDay)
        assertFalse(form.needsCashDay(clock, ist))
    }

    @Test
    fun sellEditKeepsOriginalEntryDate() {
        val original = SellEntry(
            id = "sell-1", shopId = "shop", buyerId = "buyer-1", commodityId = "गेहूं",
            entryDate = parchiMs, billMode = BillMode.NORMAL, partyKind = SellPartyKind.CUSTOMER,
            bagsCount = 0L, weightPerBagGrams = 0L, totalWeightGrams = 0L,
            ratePaisaPerQuintal = 0L, aratBps = 0L, tulakPaisa = 0L, grossPaisa = 0L,
            aratPaisa = 0L, mandiShulkPaisa = 0L, totalReceivablePaisa = 0L,
            receivedPaisa = 0L, balanceDuePaisa = 0L, createdAt = parchiMs, updatedAt = parchiMs,
        )
        val form = SellEntryFormState()
        form.populateFrom(original)

        val edited = form.toSellEntry(existingId = "sell-1", shopId = "shop", clock = clock, timeZone = ist)
        assertEquals(parchiMs, edited.entryDate)
    }
}
