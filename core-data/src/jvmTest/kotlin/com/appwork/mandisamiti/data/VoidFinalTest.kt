package com.appwork.mandisamiti.data

import com.appwork.mandisamiti.data.repository.OfflineFirstDealRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstPartyRepository
import com.appwork.mandisamiti.data.sync.SyncEngine
import com.appwork.mandisamiti.data.sync.model.DealSyncDto
import com.appwork.mandisamiti.data.sync.model.SyncPullResponseDto
import com.appwork.mandisamiti.database.createTestDatabase
import com.appwork.mandisamiti.domain.model.Deal
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.PartyType
import com.appwork.mandisamiti.domain.model.VoidReason
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private fun voidFinalFarmer() = Party(
    id = "farmer-1", shopId = "shop-1", name = "रामवीर सिंह", village = "राया",
    partyType = PartyType.FARMER, createdAt = 1000L, updatedAt = 1000L
)

private fun voidFinalDeal() = Deal(
    id = "deal-1", shopId = "shop-1", farmerId = "farmer-1", buyerId = null, commodityId = "comm-1", dealDate = 1000L,
    bagsCount = 10, grossWeightGrams = 500000L, netWeightGrams = 500000L, ratePaisaPerUnit = 227550L,
    grossAmountPaisa = 1137750L, netFarmerPayablePaisa = 1100000L, netBuyerReceivablePaisa = 1150000L,
    createdAt = 1000L, updatedAt = 1000L
)

class VoidFinalTest {

    @Test
    fun editDealRefusesVoidRow() = runTest {
        val db = createTestDatabase()
        val fake = FakeSyncApiClient()
        val engine = SyncEngine(db, fake)
        db.appDatabaseQueries.insertShopProfile("shop-1", "दुकान", "मालिक", "मंडी", null, "9000000001", "", 1.5, 1L, 0L, 0L, 1L, null, null, null)
        OfflineFirstPartyRepository(db).saveParty(voidFinalFarmer())
        val repo = OfflineFirstDealRepository(db)
        repo.saveDeal(voidFinalDeal())
        assertEquals(true, engine.pushPendingChanges().isSuccess)
        repo.voidDeal("deal-1", VoidReason.WRONG_ENTRY)

        val before = db.appDatabaseQueries.getDealById("deal-1").executeAsOne()
        assertFailsWith<IllegalArgumentException> { repo.editDeal(voidFinalDeal().copy(bagsCount = 99)) }
        val after = db.appDatabaseQueries.getDealById("deal-1").executeAsOne()

        assertEquals(before.revision, after.revision)
        assertEquals(before.sync_status, after.sync_status)
        assertEquals(10L, after.bags_count)
    }

    @Test
    fun pullOfVoidRowAppliesOverLocalActiveRow() = runTest {
        val db = createTestDatabase()
        val fake = FakeSyncApiClient()
        val engine = SyncEngine(db, fake)
        db.appDatabaseQueries.insertShopProfile("shop-1", "दुकान", "मालिक", "मंडी", null, "9000000001", "", 1.5, 1L, 0L, 0L, 1L, null, null, null)
        OfflineFirstPartyRepository(db).saveParty(voidFinalFarmer())
        OfflineFirstDealRepository(db).saveDeal(voidFinalDeal())
        assertEquals(true, engine.pushPendingChanges().isSuccess)
        assertEquals(false, db.appDatabaseQueries.getDealById("deal-1").executeAsOne().is_void == 1L)

        fake.pullResponses += Result.success(
            SyncPullResponseDto(
                next_seq = 7,
                deals = listOf(
                    DealSyncDto(
                        id = "deal-1", farmer_id = "farmer-1", commodity = "comm-1", bags_count = 10,
                        deal_date = 1000L, revision = 2, is_void = 1, void_reason = "WRONG_ENTRY",
                        created_at = 1000L, updated_at = 2000L,
                    )
                ),
            )
        )
        assertEquals(true, engine.pullRemoteChanges("shop-1").isSuccess)

        assertEquals(true, db.appDatabaseQueries.getDealById("deal-1").executeAsOne().is_void == 1L)
    }
}
