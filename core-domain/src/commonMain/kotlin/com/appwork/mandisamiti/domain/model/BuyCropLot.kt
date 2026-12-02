package com.appwork.mandisamiti.domain.model

import com.appwork.mandisamiti.domain.id.IdGenerator
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import kotlinx.serialization.Serializable

@Serializable
data class BuyCropLot(
    val id: String = IdGenerator.newId(),
    val cropName: String = "गेहूं",
    val bags: Long = 0L,
    val weightPerBagGrams: Long = 50_000L,
    val extraWeightGrams: Long = 0L,
    val totalWeightGrams: Long = 0L,
    val ratePaisaPerQuintal: Long = 0L,
    val grossPaisa: Long = 0L,
    /** Legacy lab slip lots (grams-based): kept for backwards compatibility with older saved slips. */
    val labValueGrams: Long = 0L,
    val baseValueGrams: Long = 0L,
    /** Lab parchi (percentage/ratio-based): effective rate = round((lab / base) * baseRate) in whole rupees. */
    val labValueBps: Long = 0L,
    val baseValueBps: Long = 0L,
    val baseRatePaisaPerQuintal: Long = 0L,
) {
    val isLabSlip: Boolean
        get() = (labValueBps > 0L && baseValueBps > 0L && baseRatePaisaPerQuintal > 0L) ||
            (labValueGrams > 0L && baseValueGrams > 0L)

    fun labDetailLine(isEnglish: Boolean): String? {
        if (labValueBps > 0L && baseValueBps > 0L && baseRatePaisaPerQuintal > 0L) {
            val labText = trimDecimal(MandiMathEngine.paisaToInputString(labValueBps))
            val baseText = trimDecimal(MandiMathEngine.paisaToInputString(baseValueBps))
            val baseRateText = MandiMathEngine.paisaToRupeesString(baseRatePaisaPerQuintal)
            val effRateText = MandiMathEngine.paisaToRupeesString(ratePaisaPerQuintal)
            return if (isEnglish) {
                "Lab: $labText / Base: $baseText · Base ₹$baseRateText/qtl → ₹$effRateText/qtl"
            } else {
                "लैब: $labText / बेस: $baseText · बेस भाव: ₹$baseRateText → ₹$effRateText/क्विं."
            }
        }
        return null
    }

    private fun trimDecimal(value: String): String =
        if ('.' in value) value.trimEnd('0').trimEnd('.') else value

    companion object {
        /**
         * Computes effective rate = round((lab / base) * baseRate) rounded half-up to the nearest whole rupee.
         * Example: (40.6 / 42) * 10000 = 9666.67 -> 9667 (966_700 paisa).
         */
        fun effectiveLabRatePaisa(
            labValueBps: Long,
            baseValueBps: Long,
            baseRatePaisaPerQuintal: Long,
        ): Long {
            if (labValueBps <= 0L || baseValueBps <= 0L || baseRatePaisaPerQuintal <= 0L) return 0L
            val numerator = labValueBps * baseRatePaisaPerQuintal
            val denominator = baseValueBps * 100L
            val roundedRupees = (numerator + denominator / 2L) / denominator
            return roundedRupees * 100L
        }

        fun create(
            cropName: String,
            bags: Long,
            weightPerBagGrams: Long,
            extraWeightGrams: Long,
            ratePaisaPerQuintal: Long,
            id: String = IdGenerator.newId(),
            labValueGrams: Long = 0L,
            baseValueGrams: Long = 0L,
            labValueBps: Long = 0L,
            baseValueBps: Long = 0L,
            baseRatePaisaPerQuintal: Long = 0L,
        ): BuyCropLot {
            val isRatioLab = labValueBps > 0L && baseValueBps > 0L && baseRatePaisaPerQuintal > 0L
            val isLegacyLab = !isRatioLab && labValueGrams > 0L && baseValueGrams > 0L
            val totalWeight = if (isLegacyLab) {
                labValueGrams * baseValueGrams / baseValueGrams
            } else {
                (bags * weightPerBagGrams) + extraWeightGrams
            }
            val effectiveRate = if (isRatioLab) {
                effectiveLabRatePaisa(labValueBps, baseValueBps, baseRatePaisaPerQuintal)
            } else {
                ratePaisaPerQuintal
            }
            val exactGross = MandiMathEngine.grossAmountPaisa(totalWeight, effectiveRate)
            val gross = (exactGross / 100L) * 100L // cut down to whole rupee per sheet rule 1
            return BuyCropLot(
                id = id,
                cropName = cropName.ifBlank { "गेहूं" },
                bags = bags,
                weightPerBagGrams = weightPerBagGrams,
                extraWeightGrams = extraWeightGrams,
                totalWeightGrams = totalWeight,
                ratePaisaPerQuintal = effectiveRate,
                grossPaisa = gross,
                labValueGrams = if (isLegacyLab) labValueGrams else 0L,
                baseValueGrams = if (isLegacyLab) baseValueGrams else 0L,
                labValueBps = if (isRatioLab) labValueBps else 0L,
                baseValueBps = if (isRatioLab) baseValueBps else 0L,
                baseRatePaisaPerQuintal = if (isRatioLab) baseRatePaisaPerQuintal else 0L,
            )
        }
    }
}
