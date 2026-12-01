package com.appwork.mandisamiti.domain.sixr

import com.appwork.mandisamiti.domain.model.BuyCropLot
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.ShopProfile
import kotlinx.datetime.LocalDate

const val DEFAULT_TRADE_MANDI = "Mathura Mandi"

data class Form6Draft(
    val buyEntryId: String,
    val lotId: String,
    val farmerId: String,
    val tradeMandi: String,
    val dateOfIssue: LocalDate,
    val sellerDetails: String,
    val sellerMobile: String,
    val district: String,
    val cropName: String,
    val cropCode: String,
    val varietyCode: String,
    val varietyName: String,
    val gradeCode: String,
    val weightGrams: Long,
    val ratePaisaPerQuintal: Long,
)

enum class SixRField { TRADE_MANDI, DATE, SELLER, MOBILE, DISTRICT, CROP, VARIETY, GRADE, WEIGHT, RATE }

/** What the user typed or picked on the 6R sheet. null means "not touched". */
data class SheetChoices(
    val tradeMandi: String? = null,
    val sellerDetails: String? = null,
    val sellerMobile: String? = null,
    val district: String? = null,
    val cropCode: String? = null,
    val varietyCode: String? = null,
    val varietyName: String? = null,
    val gradeCode: String? = null,
)

data class LastChoices(
    val cropCode: String = "",
    val varietyCode: String = "",
    val varietyName: String = "",
    val gradeCode: String = "",
    val district: String = "",
) {
    companion object {
        fun cropKey(name: String): String = name.trim().lowercase().replace(Regex("\\s+"), " ")

        /** Newest row for the crop name fills crop, variety, grade. Newest row for the farmer fills district. */
        fun from(records: List<SixRRecord>, cropName: String, farmerId: String): LastChoices {
            val newest = records.filterNot { it.isDeleted }.sortedByDescending { it.updatedAt }
            val crop = newest.firstOrNull { cropKey(it.cropName) == cropKey(cropName) && it.cropCode.isNotBlank() }
            val district = newest.firstOrNull { it.farmerId == farmerId && it.district.isNotBlank() }?.district
            return LastChoices(
                cropCode = crop?.cropCode.orEmpty(),
                varietyCode = crop?.varietyCode.orEmpty(),
                varietyName = crop?.varietyName.orEmpty(),
                gradeCode = crop?.gradeCode.orEmpty(),
                district = district.orEmpty(),
            )
        }
    }
}

data class DraftResult(val draft: Form6Draft, val missing: Set<SixRField>, val reused: Set<SixRField>)

object Form6DraftBuilder {
    fun mobileDigits(raw: String): String {
        val digits = raw.filter { it in '0'..'9' }
        return when {
            digits.length == 12 && digits.startsWith("91") -> digits.drop(2)
            digits.length == 11 && digits.startsWith("0") -> digits.drop(1)
            else -> digits
        }
    }

    /** [hasSavedVarieties]: with no saved variety list the fill pauses at the live list, so variety is not missing. */
    fun build(
        lot: BuyCropLot,
        entry: BuyEntry,
        farmer: Party?,
        shop: ShopProfile?,
        last: LastChoices,
        choices: SheetChoices,
        today: LocalDate,
        hasSavedVarieties: Boolean,
    ): DraftResult {
        val district = (choices.district ?: last.district).trim()
        val name = (farmer?.name ?: entry.farmerId).trim()
        val seller = (choices.sellerDetails
            ?: listOf(name, farmer?.village.orEmpty(), district).map { it.trim() }
                .filter { it.isNotEmpty() }.joinToString(", ")).trim()
        val phone = farmer?.phone?.takeIf { it.isNotBlank() } ?: entry.vehicleNumber.orEmpty()
        val cropCode = choices.cropCode ?: last.cropCode
        // A different crop code than last time invalidates the reused variety.
        val sameCrop = cropCode == last.cropCode
        val draft = Form6Draft(
            buyEntryId = entry.id,
            lotId = lot.id,
            farmerId = entry.farmerId,
            tradeMandi = (choices.tradeMandi ?: shop?.mandiName.orEmpty()).trim().ifEmpty { DEFAULT_TRADE_MANDI },
            dateOfIssue = today,
            sellerDetails = seller,
            sellerMobile = mobileDigits(choices.sellerMobile ?: phone),
            district = district,
            cropName = lot.cropName,
            cropCode = cropCode,
            varietyCode = choices.varietyCode ?: if (sameCrop) last.varietyCode else "",
            varietyName = choices.varietyName ?: if (sameCrop) last.varietyName else "",
            gradeCode = choices.gradeCode ?: last.gradeCode,
            weightGrams = lot.totalWeightGrams,
            ratePaisaPerQuintal = lot.ratePaisaPerQuintal,
        )
        val missing = buildSet {
            if (draft.sellerDetails.isEmpty()) add(SixRField.SELLER)
            if (draft.sellerMobile.isEmpty()) add(SixRField.MOBILE)
            if (draft.district.isEmpty()) add(SixRField.DISTRICT)
            if (draft.cropCode.isEmpty()) add(SixRField.CROP)
            if (draft.varietyCode.isEmpty() && hasSavedVarieties) add(SixRField.VARIETY)
            if (draft.gradeCode.isEmpty()) add(SixRField.GRADE)
        }
        val reused = buildSet {
            if (choices.varietyCode == null && draft.varietyCode.isNotEmpty()) add(SixRField.VARIETY)
            if (choices.gradeCode == null && draft.gradeCode.isNotEmpty()) add(SixRField.GRADE)
            if (choices.district == null && draft.district.isNotEmpty()) add(SixRField.DISTRICT)
        }
        return DraftResult(draft, missing, reused)
    }
}
