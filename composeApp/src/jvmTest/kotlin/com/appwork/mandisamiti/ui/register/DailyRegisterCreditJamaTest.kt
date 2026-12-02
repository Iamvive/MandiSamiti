package com.appwork.mandisamiti.ui.register

import com.appwork.mandisamiti.data.repository.OfflineFirstCashTransactionRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstPartyRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstShopProfileRepository
import com.appwork.mandisamiti.database.createTestDatabase
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.CashTransaction
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.PartyType
import com.appwork.mandisamiti.domain.model.PaymentMode
import com.appwork.mandisamiti.domain.model.ShopProfile
import com.appwork.mandisamiti.domain.model.TransactionType
import com.appwork.mandisamiti.domain.model.VoidReason
import com.appwork.mandisamiti.domain.repository.BuyRepository
import com.appwork.mandisamiti.platform.SoundboxTtsManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class DailyRegisterCreditJamaTest {

    @Test
    fun bookEntryCreditJamaAppearsInRegisterWithoutInflatingPhysicalDrawerCash() = runTest {
        val database = createTestDatabase()
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        val shopRepo = OfflineFirstShopProfileRepository(database, ioDispatcher = ioDispatcher)
        val partyRepo = OfflineFirstPartyRepository(database, ioDispatcher = ioDispatcher)
        val cashRepo = OfflineFirstCashTransactionRepository(database, ioDispatcher = ioDispatcher)
        val now = Instant.parse("2026-11-15T10:00:00Z")
        val clock = object : Clock { override fun now() = now }

        val shopId = "shop-credit"
        val partyId = "farmer-monty"

        shopRepo.saveShopProfile(
            ShopProfile(
                id = shopId,
                shopName = "Omveer Singh & Brothers",
                ownerName = "Omveer Singh",
                mandiName = "Hathras",
                phoneNumber = "9876543210",
                pinHash = "1234",
                createdAt = 1000L,
                updatedAt = 1000L
            )
        )

        partyRepo.saveParty(
            Party(
                id = partyId,
                shopId = shopId,
                name = "Monty",
                village = "Hathras",
                partyType = PartyType.FARMER,
                createdAt = 1000L,
                updatedAt = 1000L
            )
        )

        val txDate = now.toEpochMilliseconds()

        // 1. Physical Cash Out (initial payment on slip): ₹25,000 cash paid from drawer
        cashRepo.recordTransaction(
            CashTransaction(
                id = "tx-cash-pay",
                shopId = shopId,
                partyId = partyId,
                transactionType = TransactionType.UDHAR_GIVEN,
                amountPaisa = 2_500_000L, // ₹25,000
                paymentMode = PaymentMode.CASH,
                transactionDate = txDate,
                remarks = "खरीद भुगतान: पर्ची #1",
                createdAt = txDate,
                updatedAt = txDate,
                sourceEntryType = "BUY",
                sourceEntryId = "buy-slip-1"
            )
        )

        // 2. Non-Cash Credit Jama (unpaid balance on slip): ₹24,000 BOOK_ENTRY
        cashRepo.recordTransaction(
            CashTransaction(
                id = "tx-credit-jama",
                shopId = shopId,
                partyId = partyId,
                transactionType = TransactionType.JAMA_RECEIVED,
                amountPaisa = 2_400_000L, // ₹24,000
                paymentMode = PaymentMode.BOOK_ENTRY,
                transactionDate = txDate,
                remarks = "Monty • खरीद पर्ची #1 बाकी जमा (क्रेडिट)",
                createdAt = txDate,
                updatedAt = txDate,
                sourceEntryType = "BUY_CREDIT",
                sourceEntryId = "buy-slip-1"
            )
        )

        val buySlip = BuyEntry(
            id = "buy-slip-1",
            shopId = shopId,
            farmerId = partyId,
            commodityId = "wheat",
            entryDate = txDate,
            bagsCount = 10,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            totalWeightGrams = 500_000L,
            ratePaisaPerQuintal = 980_000L,
            commissionBps = 0L,
            labourPerBagPaisa = 0L,
            advancePaidPaisa = 0L,
            grossPaisa = 4_900_000L,
            commissionPaisa = 0L,
            labourPaisa = 0L,
            netPayablePaisa = 4_900_000L,
            paidPaisa = 2_500_000L,
            createdAt = txDate,
            updatedAt = txDate,
        )
        val buyRepo = object : BuyRepository {
            private val flow = MutableStateFlow(listOf(buySlip))
            override fun getBuyEntriesStream(shopId: String): Flow<List<BuyEntry>> = flow
            override suspend fun getBuyEntryById(id: String) = flow.value.firstOrNull { it.id == id }
            override suspend fun saveBuyEntry(entry: BuyEntry) { flow.value = flow.value + entry }
            override suspend fun editBuyEntry(entry: BuyEntry) = Unit
            override suspend fun voidBuyEntry(id: String, reason: VoidReason) = Unit
        }

        val viewModel = DailyRegisterViewModel(
            shopId = shopId,
            cashRepository = cashRepo,
            partyRepository = partyRepo,
            shopProfileRepository = shopRepo,
            ttsManager = SoundboxTtsManager(),
            buyRepository = buyRepo,
            viewModelScope = backgroundScope,
            clock = clock,
            timeZone = TimeZone.of("Asia/Kolkata")
        )

        val state = viewModel.uiState.first { it.todayTransactions.size >= 2 && it.mohariBuyAsalPaisa == 4_900_000L }

        // Mohri + Jama -> Galla checks:
        assertEquals(0L, state.todayCashInPaisa, "Physical cash in must be 0")
        assertEquals(0L, state.todayCashOutPaisa, "Same-day BUY cash row is part of Mohari, not separate in Cash Out")
        assertEquals(4_900_000L, state.mohariBuyAsalPaisa, "Mohari buy (Asal) is ₹49,000")
        assertEquals(4_900_000L, state.totalNaamePaisa, "Total Naame includes Mohari (₹49,000)")
        assertEquals(2_400_000L, state.todayCreditInPaisa, "Credit Jama must be ₹24,000")
        assertEquals(2_400_000L, state.totalJamaSidePaisa, "Total Jama side includes Credit Jama (₹24,000)")
        assertEquals(-2_500_000L, state.inHandCashDrawerPaisa, "Galla = Jama (24,000) - Mohari (49,000) = -₹25,000")
        assertEquals(state.totalJamaSidePaisa, state.totalNameSidePaisa, "Jama side and Naame + Closing Galla must balance")

        // Same-day BUY cash payment (even partial) is marked isMohari so it does not appear as a separate parchi row in Wahi Khata:
        val txById = state.todayTransactions.associateBy { it.transaction.id }
        assertEquals(PaymentMode.CASH, txById["tx-cash-pay"]?.transaction?.paymentMode)
        assertEquals(true, txById["tx-cash-pay"]?.isMohari)
        assertEquals(PaymentMode.BOOK_ENTRY, txById["tx-credit-jama"]?.transaction?.paymentMode)
        assertEquals(false, txById["tx-credit-jama"]?.isMohari)
    }
}
