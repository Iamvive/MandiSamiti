package com.appwork.mandisamiti.data

import com.appwork.mandisamiti.data.repository.OfflineFirstBuyRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstLendRepository
import com.appwork.mandisamiti.database.createTestDatabase
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.LendDirection
import com.appwork.mandisamiti.domain.model.LendEntry
import com.appwork.mandisamiti.domain.model.LendSettlement
import com.appwork.mandisamiti.domain.model.LendType
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.PartyType
import com.appwork.mandisamiti.domain.model.PaymentMode
import com.appwork.mandisamiti.domain.usecase.LoanCutBlockedByLaterRepaymentException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BuyLoanCutParchiDateTest {
    private val parchi = Instant.parse("2026-11-20T06:30:00Z").toEpochMilliseconds() // 20 Nov 12:00 IST
    private val nov1 = Instant.parse("2026-11-01T06:30:00Z").toEpochMilliseconds()
    private val nov25 = Instant.parse("2026-11-25T06:30:00Z").toEpochMilliseconds()

    private val party = Party(
        id = "p1", shopId = "shop", name = "TEST रमेश", phone = "9876543210",
        village = "TEST गाँव", partyType = PartyType.FARMER, createdAt = 1, updatedAt = 1,
    )

    private fun givenLoan(id: String, entryDate: Long, amountPaisa: Long) = LendEntry(
        id = id, shopId = "shop", partyId = "p1", lendType = LendType.MONEY,
        direction = LendDirection.GIVEN, entryDate = entryDate, amountPaisa = amountPaisa,
        createdAt = entryDate, updatedAt = entryDate,
    )

    private fun slip(paidPaisa: Long) = BuyEntry(
        id = "b1", shopId = "shop", farmerId = "p1", commodityId = "गेहूं", entryDate = parchi,
        bagsCount = 10, weightPerBagGrams = 50_000, extraWeightGrams = 0, totalWeightGrams = 500_000,
        ratePaisaPerQuintal = 200_000, commissionBps = 70, labourPerBagPaisa = 1_000, advancePaidPaisa = 0L,
        grossPaisa = 1_000_000, commissionPaisa = 7_000, labourPaisa = 10_000, netPayablePaisa = 983_000,
        paidPaisa = paidPaisa, createdAt = parchi, updatedAt = parchi,
    )

    @Test
    fun laterRepaymentBlocksCutAndWritesNothing() = runTest {
        val db = createTestDatabase()
        val lendRepo = OfflineFirstLendRepository(db)
        lendRepo.saveLendEntry(givenLoan("l1", nov1, 500_000L))
        // A repayment on 25 Nov, after the parchi day of 20 Nov.
        lendRepo.settle(
            LendSettlement(
                id = "s-late", shopId = "shop", lendId = "l1", settledAt = nov25, amountPaisa = 10_000L,
                createdAt = nov25, updatedAt = nov25, principalPaisa = 10_000L, interestPaisa = 0L,
            ),
            emptyList(),
        )
        val buyRepo = OfflineFirstBuyRepository(db)

        assertFailsWith<LoanCutBlockedByLaterRepaymentException> {
            buyRepo.saveBuyCheckout(
                entry = slip(paidPaisa = 100_000L), party = party, payments = emptyList(),
                loanCutPaisa = 100_000L, parchiDateMillis = parchi,
            )
        }
        assertNull(buyRepo.getBuyEntryById("b1"))
        assertEquals(1, lendRepo.getSettlements("l1").size)
    }

    @Test
    fun cutSettlementAndBookRowsAreDatedToParchiDay() = runTest {
        val db = createTestDatabase()
        val lendRepo = OfflineFirstLendRepository(db)
        lendRepo.saveLendEntry(givenLoan("l1", nov1, 500_000L))
        val buyRepo = OfflineFirstBuyRepository(db)

        buyRepo.saveBuyCheckout(
            entry = slip(paidPaisa = 50_000L), party = party, payments = emptyList(),
            loanCutPaisa = 50_000L, parchiDateMillis = parchi,
        )

        assertNotNull(buyRepo.getBuyEntryById("b1"))
        val settlements = lendRepo.getSettlements("l1")
        assertEquals(1, settlements.size)
        assertEquals(parchi, settlements.single().settledAt)

        val bookRows = db.appDatabaseQueries.getCashTransactionsByShop("shop").executeAsList()
            .filter { it.payment_mode == PaymentMode.BOOK_ENTRY.name }
        assertEquals(true, bookRows.isNotEmpty())
        assertEquals(true, bookRows.all { it.transaction_date == parchi })
    }

    @Test
    fun loanDatedAfterParchiDayIsNotCut() = runTest {
        val db = createTestDatabase()
        val lendRepo = OfflineFirstLendRepository(db)
        lendRepo.saveLendEntry(givenLoan("l1", nov1, 300_000L))
        lendRepo.saveLendEntry(givenLoan("l2", nov25, 300_000L)) // taken after the parchi day
        val buyRepo = OfflineFirstBuyRepository(db)

        buyRepo.saveBuyCheckout(
            entry = slip(paidPaisa = 100_000L), party = party, payments = emptyList(),
            loanCutPaisa = 100_000L, parchiDateMillis = parchi,
        )

        assertEquals(1, lendRepo.getSettlements("l1").size)
        assertEquals(0, lendRepo.getSettlements("l2").size)
    }
}
