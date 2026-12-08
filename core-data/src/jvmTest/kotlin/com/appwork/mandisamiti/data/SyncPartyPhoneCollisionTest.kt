package com.appwork.mandisamiti.data

import com.appwork.mandisamiti.data.repository.OfflineFirstPartyRepository
import com.appwork.mandisamiti.data.sync.SyncEngine
import com.appwork.mandisamiti.data.sync.model.*
import com.appwork.mandisamiti.database.createTestDatabase
import com.appwork.mandisamiti.domain.model.*
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncPartyPhoneCollisionTest {
    @Test
    fun serverPartyWithATakenPhoneIsSavedWithoutThePhone() = runTest {
        val db = createTestDatabase()
        db.appDatabaseQueries.insertShopProfile("shop-1", "दुकान", "मालिक", "मंडी", null, "9000000001", "", 1.5, 1L, 0L, 0L, 1L, null, null, null)
        OfflineFirstPartyRepository(db).saveParty(
            Party(id = "local", shopId = "shop-1", name = "TEST A", phone = "9876500001", partyType = PartyType.BUYER, createdAt = 1L, updatedAt = 1L)
        )
        val client = FakeSyncApiClient()
        client.pullResponses += Result.success(
            SyncPullResponseDto(
                after_seq = 0, next_seq = 1,
                parties = listOf(PartySyncDto(id = "server", name = "TEST B", phone = "9876500001", role = "BUYER", created_at = 1L, updated_at = 1L)),
            )
        )

        SyncEngine(database = db, apiClient = client).pullRemoteChanges("shop-1").getOrThrow()

        assertNull(db.appDatabaseQueries.getPartyByIdAny("server").executeAsOne().phone)
        assertEquals("9876500001", db.appDatabaseQueries.getPartyByIdAny("local").executeAsOne().phone)
    }
}
