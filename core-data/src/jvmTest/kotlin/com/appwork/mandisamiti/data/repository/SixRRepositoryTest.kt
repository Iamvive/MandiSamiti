package com.appwork.mandisamiti.data.repository

import com.appwork.mandisamiti.database.DriverFactory
import com.appwork.mandisamiti.database.createDatabase
import com.appwork.mandisamiti.domain.sixr.Form6Draft
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class SixRRepositoryTest {

    @Test
    fun aSecondSerialForAnIssuedLotIsKeptAndQueuedForSync() = runTest {
        val database = createDatabase(DriverFactory())
        val repo = OfflineFirstSixRRepository(database)
        val id = repo.saveDraft(
            "shop-1",
            Form6Draft(
                "buy-1", "lot-1", "farmer-1", "", LocalDate(2026, 11, 30), "", "", "", "", "", "", "", "", 1L, 1L,
            ),
        ).id
        repo.markSent(id, 0L, 0L)
        repo.markIssued(id, "1001")
        repo.markIssued(id, "1002")
        repo.markIssued(id, "1002")
        repo.markIssued(id, "1001")

        val row = repo.byId(id)!!
        assertEquals("1001", row.serialNumber)
        assertEquals(listOf("1002"), row.otherSerials)
        assertEquals("1002", database.appDatabaseQueries.getPendingSyncSixR().executeAsList().single().other_serials)
    }
}
