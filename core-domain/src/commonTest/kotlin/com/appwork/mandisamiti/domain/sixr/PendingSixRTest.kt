package com.appwork.mandisamiti.domain.sixr

import com.appwork.mandisamiti.domain.model.BuyEntry
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PendingSixRTest {

    // 2026-11-15T10:00:00Z -> 2026-11-15 15:30 IST
    private val entryTimestamp = Instant.parse("2026-11-15T10:00:00Z").toEpochMilliseconds()
    private val entryDate = Instant.fromEpochMilliseconds(entryTimestamp).toLocalDateTime(SIXR_TIME_ZONE).date
    private val otherDate = LocalDate(2026, 11, 16)

    private fun entry(
        id: String,
        isVoid: Boolean = false,
        isKhaate: Boolean = false,
        dateMs: Long = entryTimestamp,
    ) = BuyEntry(
        id = id,
        shopId = "shop-1",
        farmerId = "farmer-1",
        commodityId = "गेहूं",
        entryDate = dateMs,
        bagsCount = 10L,
        weightPerBagGrams = 50_000L,
        extraWeightGrams = 0L,
        totalWeightGrams = 500_000L,
        ratePaisaPerQuintal = 240_000L,
        commissionBps = 70L,
        labourPerBagPaisa = 1_000L,
        advancePaidPaisa = 0L,
        grossPaisa = 1_200_000L,
        commissionPaisa = 0L,
        labourPaisa = 10_000L,
        netPayablePaisa = 1_190_000L,
        createdAt = dateMs,
        updatedAt = dateMs,
        isVoid = isVoid,
        isKhaate = isKhaate,
    )

    private fun record(
        entryId: String,
        status: SixRStatus,
    ) = SixRRecord(
        id = sixRId(entryId, entryId),
        shopId = "shop-1",
        buyEntryId = entryId,
        lotId = entryId,
        farmerId = "farmer-1",
        status = status,
    )

    @Test
    fun unmarkedNonVoidNonKhaateEntriesAreNotInPending() {
        val entries = listOf(
            entry("e-no-record"),
            entry("e-draft"),
        )
        val records = listOf(
            record("e-draft", SixRStatus.DRAFT),
        )

        val pending = PendingSixR.compute(entries, records, entryDate, requiredEntryIds = emptySet())
        assertTrue(pending.isEmpty())
    }

    @Test
    fun markedEntriesAreInPendingOnMatchingDateUnlessVoidKhaateOrIssued() {
        val entries = listOf(
            entry("e-marked-no-record"),
            entry("e-marked-draft"),
            entry("e-marked-issued"),
            entry("e-marked-void", isVoid = true),
            entry("e-marked-khaate", isKhaate = true),
            entry("e-unmarked"),
        )
        val records = listOf(
            record("e-marked-draft", SixRStatus.DRAFT),
            record("e-marked-issued", SixRStatus.ISSUED),
        )
        val required = setOf(
            "e-marked-no-record",
            "e-marked-draft",
            "e-marked-issued",
            "e-marked-void",
            "e-marked-khaate",
        )

        val pendingOnDate = PendingSixR.compute(entries, records, entryDate, requiredEntryIds = required)
        assertEquals(listOf("e-marked-no-record", "e-marked-draft"), pendingOnDate.map { it.entry.id })

        val pendingOnOtherDate = PendingSixR.compute(entries, records, otherDate, requiredEntryIds = required)
        assertTrue(pendingOnOtherDate.isEmpty())
    }

    @Test
    fun sentEntriesStayInPendingRegardlessOfRequiredSetOrDateOrVoid() {
        val entries = listOf(
            entry("e-sent-unmarked"),
            entry("e-sent-void", isVoid = true),
        )
        val records = listOf(
            record("e-sent-unmarked", SixRStatus.SENT),
            record("e-sent-void", SixRStatus.SENT),
        )

        val pending = PendingSixR.compute(entries, records, otherDate, requiredEntryIds = emptySet())
        assertEquals(listOf("e-sent-unmarked", "e-sent-void"), pending.map { it.entry.id })
    }
}
