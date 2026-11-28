package com.appwork.mandisamiti.ui.register

import com.appwork.mandisamiti.data.repository.OfflineFirstCashTransactionRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstPartyRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstSellRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstShopProfileRepository
import com.appwork.mandisamiti.database.createTestDatabase
import com.appwork.mandisamiti.domain.bahi.BahiEntryKind
import com.appwork.mandisamiti.domain.model.BillMode
import com.appwork.mandisamiti.domain.model.CashTransaction
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.PartyType
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.domain.model.SellPartyKind
import com.appwork.mandisamiti.domain.model.ShopProfile
import com.appwork.mandisamiti.domain.model.TransactionType
import com.appwork.mandisamiti.platform.SoundboxTtsManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class DailyRegisterSellAdvanceTest {

    // Reproduction for parchi-date Task 0: a Sell advance must appear once on the day page.
    @Test
    fun daySheet_sellAdvance_appearsOnce() = runTest {
        val database = createTestDatabase()
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        val shopId = "shop-1"
        val shopRepo = OfflineFirstShopProfileRepository(database, ioDispatcher = ioDispatcher)
        val partyRepo = OfflineFirstPartyRepository(database, ioDispatcher = ioDispatcher)
        val cashRepo = OfflineFirstCashTransactionRepository(database, ioDispatcher = ioDispatcher)
        val sellRepo = OfflineFirstSellRepository(database, ioDispatcher = ioDispatcher)

        shopRepo.saveShopProfile(
            ShopProfile(
                id = shopId, shopName = "श्री गणेश ट्रेडिंग", ownerName = "लाला जी",
                mandiName = "मथुरा मंडी", phoneNumber = "9837000000", pinHash = "1234",
                createdAt = 1L, updatedAt = 1L,
            )
        )
        partyRepo.saveParty(
            Party(
                id = "buyer-1", shopId = shopId, name = "सेठ जी", village = "मथुरा",
                partyType = PartyType.BUYER, createdAt = 1L, updatedAt = 1L,
            )
        )

        // Fixed "now": 2026-10-08 11:00 IST. The advance was taken today at 10:00 IST.
        val now = Instant.parse("2026-10-08T05:30:00Z")
        val clock = object : Clock { override fun now() = now }
        val advanceAt = Instant.parse("2026-10-08T04:30:00Z").toEpochMilliseconds()
        val advancePaisa = 50_000L // ₹500

        // A Sell parchi with a ₹500 advance, and the cash row written for that advance.
        sellRepo.saveSellEntry(
            SellEntry(
                id = "sell-1", shopId = shopId, buyerId = "buyer-1", commodityId = "wheat",
                entryDate = advanceAt, billMode = BillMode.NORMAL, partyKind = SellPartyKind.MERCHANT,
                bagsCount = 0L, weightPerBagGrams = 0L, totalWeightGrams = 0L,
                ratePaisaPerQuintal = 0L, aratBps = 0L, tulakPaisa = 0L, grossPaisa = 0L,
                aratPaisa = 0L, mandiShulkPaisa = 0L, totalReceivablePaisa = advancePaisa,
                receivedPaisa = advancePaisa, balanceDuePaisa = 0L,
                createdAt = advanceAt, updatedAt = advanceAt,
            )
        )
        cashRepo.recordTransaction(
            CashTransaction(
                id = "cash-1", shopId = shopId, partyId = "buyer-1",
                transactionType = TransactionType.JAMA_RECEIVED, amountPaisa = advancePaisa,
                transactionDate = advanceAt, createdAt = advanceAt, updatedAt = advanceAt,
            )
        )

        val viewModel = DailyRegisterViewModel(
            shopId = shopId, cashRepository = cashRepo, partyRepository = partyRepo,
            shopProfileRepository = shopRepo, ttsManager = SoundboxTtsManager(),
            buyRepository = null, sellRepository = sellRepo,
            viewModelScope = backgroundScope, clock = clock, timeZone = TimeZone.of("Asia/Kolkata"),
        )

        val state = viewModel.uiState.first { it.bahiDayPage != null }
        val page = state.bahiDayPage!!
        val buyerPaymentLines = (page.left + page.right).filter { it.kind == BahiEntryKind.BUYER_PAYMENT }

        assertEquals(1, buyerPaymentLines.size, "Sell advance should appear once; got ${buyerPaymentLines.map { it.id }}")
        assertEquals(advancePaisa, buyerPaymentLines.sumOf { it.amountPaisa })
    }
}
