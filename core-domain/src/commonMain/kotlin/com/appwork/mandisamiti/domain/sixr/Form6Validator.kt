package com.appwork.mandisamiti.domain.sixr

import kotlinx.datetime.LocalDate

data class SixRIssue(val field: SixRField, val hi: String, val en: String)

object Form6Validator {
    const val MAX_WEIGHT_GRAMS = 40_000_000L // 400 quintal
    const val MIN_RATE_PAISA = 10L           // Rs 0.10

    fun validate(draft: Form6Draft, today: LocalDate, crop: CropCache?): List<SixRIssue> = buildList {
        fun issue(field: SixRField, hi: String, en: String) = add(SixRIssue(field, hi, en))
        if (draft.dateOfIssue != today) issue(SixRField.DATE, "तारीख आज की होनी चाहिए", "Date must be today")
        if (draft.tradeMandi.length !in 1..50) issue(SixRField.TRADE_MANDI, "विक्रय स्थल 50 अक्षर तक", "Sale site: up to 50 characters")
        if (draft.sellerDetails.length !in 1..150) issue(SixRField.SELLER, "विक्रेता विवरण 1 से 150 अक्षर", "Seller details: 1 to 150 characters")
        if (!Regex("[0-9]{10}").matches(draft.sellerMobile)) issue(SixRField.MOBILE, "मोबाइल 10 अंक का होना चाहिए", "Mobile must be 10 digits")
        if (draft.weightGrams <= 0 || draft.weightGrams > MAX_WEIGHT_GRAMS) {
            issue(SixRField.WEIGHT, "वजन 0 से 400 क्विंटल", "Weight: above 0, up to 400 quintal")
        }
        if (draft.ratePaisaPerQuintal < MIN_RATE_PAISA) {
            issue(SixRField.RATE, "भाव कम से कम ₹0.10", "Rate must be at least Rs 0.10")
        } else if (crop != null && (crop.minRatePaisa != 0L || crop.maxRatePaisa != 0L) &&
            draft.ratePaisaPerQuintal !in crop.minRatePaisa..crop.maxRatePaisa
        ) {
            val min = formatScaled(crop.minRatePaisa, 2)
            val max = formatScaled(crop.maxRatePaisa, 2)
            issue(SixRField.RATE, "भाव सीमा ₹$min से ₹$max", "Rate must be between Rs $min and Rs $max")
        }
    }
}
