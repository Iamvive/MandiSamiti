package com.appwork.mandisamiti.domain

import com.appwork.mandisamiti.domain.cash.CashDrawer
import com.appwork.mandisamiti.domain.cash.DayWindow
import com.appwork.mandisamiti.domain.model.CashTransaction
import com.appwork.mandisamiti.domain.model.PaymentMode
import com.appwork.mandisamiti.domain.model.TransactionType
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

class CashDrawerTest {
    private val ist = TimeZone.of("Asia/Kolkata")

    private fun tx(type: TransactionType, rupees: Long, at: Long, mode: PaymentMode = PaymentMode.CASH, void: Boolean = false) =
        CashTransaction(
            id = "tx-$at-$rupees", shopId = "shop-1", partyId = "p", transactionType = type,
            amountPaisa = rupees * 100, paymentMode = mode, transactionDate = at,
            createdAt = at, updatedAt = at, isVoid = void
        )

    @Test
    fun dayWindowFollowsIndianMidnightNotUtc() {
        // 00:10 IST on 8 Oct = 18:40 UTC on 7 Oct
        val window = CashDrawer.dayWindow(Instant.parse("2026-10-07T18:40:00Z"), ist)
        assertEquals(Instant.parse("2026-10-07T18:30:00Z").toEpochMilliseconds(), window.startMs)
        assertEquals(Instant.parse("2026-10-08T18:30:00Z").toEpochMilliseconds(), window.endMs)
    }

    @Test
    fun summaryCountsOnlyTodaysLiveCashAndCarriesYesterdayForward() {
        val window = DayWindow(startMs = 1_000, endMs = 2_000)
        val summary = CashDrawer.summarize(
            listOf(
                tx(TransactionType.JAMA_RECEIVED, 10_000, at = 500),                      // yesterday -> opening
                tx(TransactionType.UDHAR_GIVEN, 2_000, at = 600),                         // yesterday -> opening
                tx(TransactionType.JAMA_RECEIVED, 20_000, at = 1_100),                    // today in
                tx(TransactionType.UDHAR_GIVEN, 5_000, at = 1_200),                       // today out
                tx(TransactionType.JAMA_RECEIVED, 3_000, at = 1_300, mode = PaymentMode.UPI), // not drawer cash
                tx(TransactionType.JAMA_RECEIVED, 1_000, at = 1_400, void = true),        // voided
                tx(TransactionType.INTEREST_ADDED, 500, at = 1_500),                      // book entry, no cash moves
                tx(TransactionType.JAMA_RECEIVED, 9_999, at = 2_100)                      // tomorrow
            ),
            window
        )
        assertEquals(800_000L, summary.openingPaisa)
        assertEquals(2_000_000L, summary.cashInPaisa)
        assertEquals(500_000L, summary.cashOutPaisa)
        assertEquals(2_300_000L, summary.closingPaisa)
    }

    @Test
    fun balanceIgnoresBookEntriesDeletedRowsAndNonCash() {
        val balance = CashDrawer.balancePaisa(
            listOf(
                tx(TransactionType.JAMA_RECEIVED, 10_000, at = 1),
                tx(TransactionType.UDHAR_GIVEN, 2_000, at = 2),
                tx(TransactionType.INTEREST_ADDED, 500, at = 3),   // book entry, moves no cash
                tx(TransactionType.DISCOUNT_GIVEN, 300, at = 4),   // book entry, moves no cash
                tx(TransactionType.JAMA_RECEIVED, 700, at = 5, mode = PaymentMode.UPI),
                tx(TransactionType.JAMA_RECEIVED, 900, at = 6, void = true),
                tx(TransactionType.JAMA_RECEIVED, 100, at = 7).copy(isDeleted = true)
            )
        )
        assertEquals(800_000L, balance)
    }

    @Test
    fun sameDayFullPaidBuyDoesNotDeductFromCashDrawer() {
        val window = DayWindow(startMs = 1_000, endMs = 2_000)
        val fullPaidBuy = com.appwork.mandisamiti.domain.model.BuyEntry(
            id = "buy-1", shopId = "shop-1", farmerId = "f-1", commodityId = "c-1",
            entryDate = 1_200L, bagsCount = 10, weightPerBagGrams = 50_000L, extraWeightGrams = 0L,
            totalWeightGrams = 500_000L, ratePaisaPerQuintal = 200_000L, commissionBps = 0L,
            labourPerBagPaisa = 0L, advancePaidPaisa = 0L, grossPaisa = 100_000L, commissionPaisa = 0L,
            labourPaisa = 0L, netPayablePaisa = 100_000L, paidPaisa = 100_000L, createdAt = 1_200L,
            updatedAt = 1_200L
        )
        val buyCashTx = tx(TransactionType.UDHAR_GIVEN, 1_000, at = 1_200).copy(
            sourceEntryType = "BUY",
            sourceEntryId = "buy-1"
        )
        val summary = CashDrawer.summarize(
            transactions = listOf(
                tx(TransactionType.JAMA_RECEIVED, 5_000, at = 1_100),
                buyCashTx
            ),
            window = window,
            buys = listOf(fullPaidBuy)
        )
        // Cash in is 500_000L; Mohari buy (100_000L) is in mohariBuyPaisa and subtracted from closingPaisa,
        // while the same-day BUY cash row is excluded from cashOutPaisa so it is not double-counted.
        assertEquals(500_000L, summary.cashInPaisa)
        assertEquals(0L, summary.cashOutPaisa)
        assertEquals(100_000L, summary.mohariBuyPaisa)
        assertEquals(400_000L, summary.closingPaisa)

        // All-time balance also reflects Mohari buy deduction
        val balance = CashDrawer.balancePaisa(listOf(buyCashTx), listOf(fullPaidBuy))
        assertEquals(-100_000L, balance)
    }

    @Test
    fun sameDayPartialPaidBuyDeductsFromCashDrawer() {
        val window = DayWindow(startMs = 1_000, endMs = 2_000)
        val partialBuy = com.appwork.mandisamiti.domain.model.BuyEntry(
            id = "buy-2", shopId = "shop-1", farmerId = "f-1", commodityId = "c-1",
            entryDate = 1_200L, bagsCount = 10, weightPerBagGrams = 50_000L, extraWeightGrams = 0L,
            totalWeightGrams = 500_000L, ratePaisaPerQuintal = 200_000L, commissionBps = 0L,
            labourPerBagPaisa = 0L, advancePaidPaisa = 0L, grossPaisa = 100_000L, commissionPaisa = 0L,
            labourPaisa = 0L, netPayablePaisa = 100_000L, paidPaisa = 40_000L, createdAt = 1_200L,
            updatedAt = 1_200L
        )
        val partialCashTx = tx(TransactionType.UDHAR_GIVEN, 400, at = 1_200).copy(
            sourceEntryType = "BUY",
            sourceEntryId = "buy-2"
        )
        val summary = CashDrawer.summarize(
            transactions = listOf(
                tx(TransactionType.JAMA_RECEIVED, 5_000, at = 1_100),
                partialCashTx
            ),
            window = window,
            buys = listOf(partialBuy)
        )
        // Partial BUY cash payment is part of Mohari (not separate in cashOutPaisa); Mohari buy (100_000L) deducts from Galla.
        assertEquals(500_000L, summary.cashInPaisa)
        assertEquals(0L, summary.cashOutPaisa)
        assertEquals(100_000L, summary.mohariBuyPaisa)
        assertEquals(400_000L, summary.closingPaisa)
    }

    @Test
    fun previousDayBuyPaidTodayDeductsFromCashDrawer() {
        val dayMs = 86_400_000L
        val yesterdayMs = 1_000_000L
        val todayMs = yesterdayMs + dayMs
        val window = DayWindow(startMs = todayMs - 1000L, endMs = todayMs + dayMs)
        val oldBuy = com.appwork.mandisamiti.domain.model.BuyEntry(
            id = "buy-old", shopId = "shop-1", farmerId = "f-1", commodityId = "c-1",
            entryDate = yesterdayMs, // yesterday
            bagsCount = 10, weightPerBagGrams = 50_000L, extraWeightGrams = 0L,
            totalWeightGrams = 500_000L, ratePaisaPerQuintal = 200_000L, commissionBps = 0L,
            labourPerBagPaisa = 0L, advancePaidPaisa = 0L, grossPaisa = 100_000L, commissionPaisa = 0L,
            labourPaisa = 0L, netPayablePaisa = 100_000L, paidPaisa = 100_000L, createdAt = yesterdayMs,
            updatedAt = todayMs
        )
        val yesterdayCreditJama = tx(TransactionType.JAMA_RECEIVED, 1_000, at = yesterdayMs, mode = PaymentMode.BOOK_ENTRY).copy(
            sourceEntryType = "BUY_CREDIT",
            sourceEntryId = "buy-old"
        )
        val settleTodayTx = tx(TransactionType.UDHAR_GIVEN, 1_000, at = todayMs).copy(
            sourceEntryType = "BUY",
            sourceEntryId = "buy-old"
        )
        val summary = CashDrawer.summarize(
            transactions = listOf(
                yesterdayCreditJama,
                tx(TransactionType.JAMA_RECEIVED, 5_000, at = todayMs),
                settleTodayTx
            ),
            window = window,
            buys = listOf(oldBuy)
        )
        // Yesterday: +100_000L credit Jama - 100_000L Mohari = 0 opening; settling old slip today deducts 100_000L from Galla.
        assertEquals(0L, summary.openingPaisa)
        assertEquals(500_000L, summary.cashInPaisa)
        assertEquals(100_000L, summary.cashOutPaisa)
        assertEquals(400_000L, summary.closingPaisa)
    }

    @Test
    fun bookEntryTransactionsDoNotTouchOpeningOrDailyCash() {
        val window = DayWindow(startMs = 1_000L, endMs = 2_000L)
        val summary = CashDrawer.summarize(
            transactions = listOf(
                tx(TransactionType.JAMA_RECEIVED, 5_000, at = 500L), // yesterday cash -> opening 500_000
                tx(TransactionType.UDHAR_GIVEN, 20_000, at = 400L, mode = PaymentMode.BOOK_ENTRY), // book entry udhar -> ignored
                tx(TransactionType.JAMA_RECEIVED, 15_000, at = 450L, mode = PaymentMode.BOOK_ENTRY), // prior credit jama -> adds to opening (1_500_000)
                tx(TransactionType.UDHAR_GIVEN, 10_000, at = 1_200L, mode = PaymentMode.BOOK_ENTRY), // today book entry udhar -> ignored
                tx(TransactionType.JAMA_RECEIVED, 1_000, at = 1_300L), // today cash in -> 100_000
            ),
            window = window
        )
        assertEquals(2_000_000L, summary.openingPaisa)
        assertEquals(100_000L, summary.cashInPaisa)
        assertEquals(0L, summary.cashOutPaisa)
        assertEquals(2_100_000L, summary.closingPaisa)

        val balance = CashDrawer.balancePaisa(
            listOf(
                tx(TransactionType.JAMA_RECEIVED, 5_000, at = 500L),
                tx(TransactionType.UDHAR_GIVEN, 20_000, at = 400L, mode = PaymentMode.BOOK_ENTRY),
                tx(TransactionType.UDHAR_GIVEN, 10_000, at = 1_200L, mode = PaymentMode.BOOK_ENTRY),
            )
        )
        assertEquals(500_000L, balance)
    }

    private fun sell(
        id: String,
        entryDate: Long,
        totalReceivablePaisa: Long,
        receivedPaisa: Long,
        isVoid: Boolean = false,
        isKhaate: Boolean = false,
    ) = com.appwork.mandisamiti.domain.model.SellEntry(
        id = id,
        shopId = "shop-1",
        buyerId = "b-1",
        commodityId = "c-1",
        entryDate = entryDate,
        billMode = com.appwork.mandisamiti.domain.model.BillMode.NORMAL,
        partyKind = com.appwork.mandisamiti.domain.model.SellPartyKind.MERCHANT,
        bagsCount = 10,
        weightPerBagGrams = 50_000L,
        totalWeightGrams = 500_000L,
        ratePaisaPerQuintal = 200_000L,
        aratBps = 0L,
        tulakPaisa = 0L,
        grossPaisa = totalReceivablePaisa,
        aratPaisa = 0L,
        mandiShulkPaisa = 0L,
        totalReceivablePaisa = totalReceivablePaisa,
        receivedPaisa = receivedPaisa,
        balanceDuePaisa = (totalReceivablePaisa - receivedPaisa).coerceAtLeast(0L),
        createdAt = entryDate,
        updatedAt = entryDate,
        isVoid = isVoid,
        isKhaate = isKhaate,
    )

    @Test
    fun sameDayFullPaidSellDoesNotAddToCashDrawer() {
        val window = DayWindow(startMs = 1_000L, endMs = 2_000L)
        val fullPaidSell = sell(id = "sell-1", entryDate = 1_200L, totalReceivablePaisa = 100_000L, receivedPaisa = 100_000L)
        val sellCashTx = tx(TransactionType.JAMA_RECEIVED, 1_000, at = 1_200L).copy(
            sourceEntryType = "SELL",
            sourceEntryId = "sell-1"
        )
        val summary = CashDrawer.summarize(
            transactions = listOf(sellCashTx),
            window = window,
            sells = listOf(fullPaidSell)
        )
        assertEquals(0L, summary.cashInPaisa)
        assertEquals(0L, summary.cashOutPaisa)
        assertEquals(0L, summary.closingPaisa)
        assertEquals(0L, CashDrawer.balancePaisa(listOf(sellCashTx), sells = listOf(fullPaidSell)))
    }

    @Test
    fun sameDayPartialPaidSellAddsToCashDrawer() {
        val window = DayWindow(startMs = 1_000L, endMs = 2_000L)
        val partialSell = sell(id = "sell-2", entryDate = 1_200L, totalReceivablePaisa = 100_000L, receivedPaisa = 40_000L)
        val sellCashTx = tx(TransactionType.JAMA_RECEIVED, 400, at = 1_200L).copy(
            sourceEntryType = "SELL",
            sourceEntryId = "sell-2"
        )
        val summary = CashDrawer.summarize(
            transactions = listOf(sellCashTx),
            window = window,
            sells = listOf(partialSell)
        )
        assertEquals(40_000L, summary.cashInPaisa)
        assertEquals(40_000L, summary.closingPaisa)
    }

    @Test
    fun previousDaySellPaidTodayAddsToCashDrawer() {
        val dayMs = 86_400_000L
        val yesterdayMs = 1_000_000L
        val todayMs = yesterdayMs + dayMs
        val window = DayWindow(startMs = todayMs - 1_000L, endMs = todayMs + dayMs)
        val oldSell = sell(id = "sell-old", entryDate = yesterdayMs, totalReceivablePaisa = 100_000L, receivedPaisa = 100_000L)
        val settleTodayTx = tx(TransactionType.JAMA_RECEIVED, 1_000, at = todayMs).copy(
            sourceEntryType = "SELL",
            sourceEntryId = "sell-old"
        )
        val summary = CashDrawer.summarize(
            transactions = listOf(settleTodayTx),
            window = window,
            sells = listOf(oldSell)
        )
        assertEquals(100_000L, summary.cashInPaisa)
        assertEquals(100_000L, summary.closingPaisa)
    }
}
