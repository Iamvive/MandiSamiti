package com.appwork.mandisamiti.domain.sixr

import kotlinx.serialization.Serializable

@Serializable
data class PortalOption(val value: String, val label: String)

/** What the phone has seen on the portal for one crop code. Local only, never synced. */
@Serializable
data class CropCache(
    val feeBps: Long? = null,
    val cessBps: Long? = null,
    val directLicense: Boolean = false,
    val upMandiSthal: Boolean = false,
    val minRatePaisa: Long = 0L,
    val maxRatePaisa: Long = 0L,
    val varieties: List<PortalOption> = emptyList(),
)

data class Fees(val amountPaisa: Long, val mandiFeePaisa: Long, val cessPaisa: Long) {
    val totalPaisa: Long get() = mandiFeePaisa + cessPaisa
}

object Form6Fees {
    private fun divHalfUp(numerator: Long, denominator: Long): Long = (numerator + denominator / 2) / denominator

    /** null until the portal's rates for this crop are known. Portal rounding is unverified (half up here). */
    fun calculate(weightGrams: Long, ratePaisaPerQuintal: Long, crop: CropCache?): Fees? {
        val feeBps = crop?.feeBps ?: return null
        val cessBps = crop.cessBps ?: return null
        val amount = divHalfUp(weightGrams * ratePaisaPerQuintal, 100_000L)
        val fee = if (crop.upMandiSthal) divHalfUp(amount * feeBps * 3, 40_000L) else divHalfUp(amount * feeBps, 10_000L)
        val cess = if (crop.directLicense || crop.upMandiSthal) 0L else divHalfUp(amount * cessBps, 10_000L)
        return Fees(amount, fee, cess)
    }
}

/** "1,23,456.5" with scale 2 gives 12345650. Rounds half up past [scale]. null when it is not a number. */
fun parseScaled(text: String, scale: Int): Long? {
    val clean = text.replace(",", "").replace("₹", "").trim()
    if (!Regex("\\d{1,12}(\\.\\d*)?").matches(clean)) return null
    val whole = clean.substringBefore('.')
    val fraction = clean.substringAfter('.', "")
    var factor = 1L
    repeat(scale) { factor *= 10 }
    val kept = fraction.take(scale).padEnd(scale, '0').ifEmpty { "0" }.toLong()
    val roundUp = fraction.length > scale && fraction[scale] >= '5'
    return whole.toLong() * factor + kept + if (roundUp) 1 else 0
}

/** 12345650 with scale 2 gives "123456.5". Trailing zeros are dropped. */
fun formatScaled(value: Long, scale: Int): String {
    var factor = 1L
    repeat(scale) { factor *= 10 }
    val fraction = (value % factor).toString().padStart(scale, '0').trimEnd('0')
    return if (fraction.isEmpty()) "${value / factor}" else "${value / factor}.$fraction"
}
