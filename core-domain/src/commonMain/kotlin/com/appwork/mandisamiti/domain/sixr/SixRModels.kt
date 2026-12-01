package com.appwork.mandisamiti.domain.sixr

import com.appwork.mandisamiti.domain.model.BuyCropLot
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.slip.ReceiptLotParser
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json

val SIXR_TIME_ZONE: TimeZone = TimeZone.of("Asia/Kolkata")

enum class SixRStatus { DRAFT, SENT, ISSUED }

data class SixRRecord(
    val id: String,
    val shopId: String,
    val buyEntryId: String,
    val lotId: String,
    val farmerId: String,
    val status: SixRStatus = SixRStatus.DRAFT,
    val tradeMandi: String = "",
    val sellerDetails: String = "",
    val sellerMobile: String = "",
    val district: String = "",
    val cropName: String = "",
    val cropCode: String = "",
    val varietyCode: String = "",
    val varietyName: String = "",
    val gradeCode: String = "",
    val weightGrams: Long = 0L,
    val ratePaisaPerQuintal: Long = 0L,
    val mandiFeePaisa: Long = 0L,
    val cessPaisa: Long = 0L,
    val serialNumber: String? = null,
    val sentAt: Long? = null,
    val issuedAt: Long? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val revision: Long = 1L,
    val isDeleted: Boolean = false,
    /** Further serials filed for the same lot. Not empty means the portal holds more than one voucher. */
    val otherSerials: List<String> = emptyList(),
)

/** One row per lot, so two phones cannot create two rows for the same lot. */
fun sixRId(buyEntryId: String, lotId: String): String = "$buyEntryId:$lotId"

/** True when the lot was edited after this 6R was filed. */
fun SixRRecord.differsFrom(lot: BuyCropLot): Boolean =
    status == SixRStatus.ISSUED &&
        (weightGrams != lot.totalWeightGrams || ratePaisaPerQuintal != lot.ratePaisaPerQuintal)

object SixRLots {
    /** Lots of a buy entry. An older entry without lot data counts as one lot whose id is the entry id. */
    fun of(entry: BuyEntry): List<BuyCropLot> {
        val parsed = ReceiptLotParser.buyLots(entry.remarks, entry.grossPaisa)
        return parsed.ifEmpty {
            listOf(
                BuyCropLot(
                    id = entry.id,
                    cropName = entry.commodityId,
                    totalWeightGrams = entry.totalWeightGrams,
                    ratePaisaPerQuintal = entry.ratePaisaPerQuintal,
                    grossPaisa = entry.grossPaisa,
                )
            )
        }
    }
}

data class PendingSixRItem(val entry: BuyEntry, val lot: BuyCropLot, val record: SixRRecord?)

object PendingSixR {
    /**
     * Lots still without an issued 6R. [date] filters by purchase date (IST).
     * Only entries in [requiredEntryIds] appear before filing; SENT lots are listed on every date,
     * even when the purchase was voided later.
     */
    fun compute(
        entries: List<BuyEntry>,
        records: List<SixRRecord>,
        date: LocalDate,
        requiredEntryIds: Set<String> = emptySet(),
    ): List<PendingSixRItem> {
        val byId = records.filterNot { it.isDeleted }.associateBy { it.id }
        return entries.flatMap { entry ->
            SixRLots.of(entry).mapNotNull { lot ->
                val record = byId[sixRId(entry.id, lot.id)]
                val onDate = Instant.fromEpochMilliseconds(entry.entryDate)
                    .toLocalDateTime(SIXR_TIME_ZONE).date == date
                val show = when (record?.status) {
                    SixRStatus.ISSUED -> false
                    SixRStatus.SENT -> true
                    else -> onDate && !entry.isVoid && !entry.isKhaate && entry.id in requiredEntryIds
                }
                if (show) PendingSixRItem(entry, lot, record) else null
            }
        }
    }
}
