package com.appwork.mandisamiti.domain.cash

import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.CashTransaction
import com.appwork.mandisamiti.domain.model.PaymentMode
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.domain.model.TransactionType
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

data class DayWindow(val startMs: Long, val endMs: Long)

data class DrawerSummary(
    val openingPaisa: Long,
    val cashInPaisa: Long,
    val cashOutPaisa: Long,
    val creditInPaisa: Long = 0L,
    val mohariBuyPaisa: Long = 0L,
) {
    val closingPaisa: Long
        get() = openingPaisa + cashInPaisa + creditInPaisa - cashOutPaisa - mohariBuyPaisa
}

/** The physical galla: live CASH entries plus Credit Jama minus Day-End Mohari buy. */
object CashDrawer {

    fun dayWindow(now: Instant, timeZone: TimeZone): DayWindow {
        val today = now.toLocalDateTime(timeZone).date
        return dayWindow(today, timeZone)
    }

    fun dayWindow(date: LocalDate, timeZone: TimeZone): DayWindow {
        return DayWindow(
            startMs = date.atStartOfDayIn(timeZone).toEpochMilliseconds(),
            endMs = date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(timeZone).toEpochMilliseconds()
        )
    }

    fun isSameDay(ms1: Long, ms2: Long, timeZone: TimeZone = TimeZone.currentSystemDefault()): Boolean {
        val date1 = Instant.fromEpochMilliseconds(ms1).toLocalDateTime(timeZone).date
        val date2 = Instant.fromEpochMilliseconds(ms2).toLocalDateTime(timeZone).date
        return date1 == date2
    }

    /**
     * In Mandi accounting, same-day buy slip cash payments (full or partial) are part of
     * Day-End Mohari (procurement settlement) and are not counted separately in Cash Out (Naame).
     */
    fun isMohariBuyTransaction(
        tx: CashTransaction,
        buysById: Map<String, BuyEntry>,
        timeZone: TimeZone = TimeZone.currentSystemDefault()
    ): Boolean {
        if (tx.sourceEntryType != "BUY" || tx.sourceEntryId == null) return false
        val buy = buysById[tx.sourceEntryId] ?: return false
        if (buy.isVoid || buy.isKhaate || buy.netPayablePaisa <= 0L) return false
        return isSameDay(buy.entryDate, tx.transactionDate, timeZone)
    }

    /**
     * In Mandi accounting, a sell slip created on the current date that is fully paid
     * is accounted for in Day-End Mohari and does not add physical currency to the
     * daily cash drawer (Galla Rokad).
     */
    fun isMohariSellTransaction(
        tx: CashTransaction,
        sellsById: Map<String, SellEntry>,
        timeZone: TimeZone = TimeZone.currentSystemDefault()
    ): Boolean {
        if (tx.sourceEntryType != "SELL" || tx.sourceEntryId == null) return false
        val sell = sellsById[tx.sourceEntryId] ?: return false
        if (sell.isVoid || sell.isKhaate || sell.totalReceivablePaisa <= 0L) return false
        if (sell.receivedPaisa < sell.totalReceivablePaisa) return false
        return isSameDay(sell.entryDate, tx.transactionDate, timeZone)
    }

    /** All-time drawer balance by the book: same rules as [summarize], no day window. */
    fun balancePaisa(
        transactions: List<CashTransaction>,
        buys: List<BuyEntry> = emptyList(),
        sells: List<SellEntry> = emptyList(),
        timeZone: TimeZone = TimeZone.currentSystemDefault()
    ): Long =
        summarize(transactions, DayWindow(startMs = Long.MAX_VALUE, endMs = Long.MAX_VALUE), buys, sells, timeZone).openingPaisa

    fun summarize(
        transactions: List<CashTransaction>,
        window: DayWindow,
        buys: List<BuyEntry> = emptyList(),
        sells: List<SellEntry> = emptyList(),
        timeZone: TimeZone = TimeZone.currentSystemDefault()
    ): DrawerSummary {
        val buysById = if (buys.isEmpty()) emptyMap() else buys.associateBy { it.id }
        val sellsById = if (sells.isEmpty()) emptyMap() else sells.associateBy { it.id }
        var opening = 0L
        var cashIn = 0L
        var cashOut = 0L
        var creditIn = 0L
        var mohariBuy = 0L
        transactions
            .filter { !it.isVoid && !it.isDeleted }
            .forEach { tx ->
                when (tx.paymentMode) {
                    PaymentMode.CASH -> {
                        if (buysById.isNotEmpty() && isMohariBuyTransaction(tx, buysById, timeZone)) return@forEach
                        if (sellsById.isNotEmpty() && isMohariSellTransaction(tx, sellsById, timeZone)) return@forEach
                        val signed = when (tx.transactionType) {
                            TransactionType.JAMA_RECEIVED, TransactionType.INTEREST_RECEIVED -> tx.amountPaisa
                            TransactionType.UDHAR_GIVEN -> -tx.amountPaisa
                            TransactionType.INTEREST_ADDED, TransactionType.DISCOUNT_GIVEN -> 0L
                        }
                        when {
                            tx.transactionDate < window.startMs -> opening += signed
                            tx.transactionDate < window.endMs -> if (signed >= 0) cashIn += signed else cashOut -= signed
                        }
                    }
                    PaymentMode.BOOK_ENTRY -> {
                        if (tx.transactionType == TransactionType.JAMA_RECEIVED) {
                            when {
                                tx.transactionDate < window.startMs -> opening += tx.amountPaisa
                                tx.transactionDate < window.endMs -> creditIn += tx.amountPaisa
                            }
                        }
                    }
                    else -> Unit
                }
            }
        buys
            .filter { !it.isVoid }
            .forEach { buy ->
                val asal = (buy.grossPaisa - buy.commissionPaisa - buy.labourPaisa).coerceAtLeast(0L)
                when {
                    buy.entryDate < window.startMs -> opening -= asal
                    buy.entryDate < window.endMs -> mohariBuy += asal
                }
            }
        return DrawerSummary(opening, cashIn, cashOut, creditIn, mohariBuy)
    }
}
