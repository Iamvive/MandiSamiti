package com.appwork.mandisamiti.domain.slip

import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.model.BuyCropLot
import com.appwork.mandisamiti.domain.model.SellCropLot
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

data class ParsedLots<T>(val lots: List<T>, val dropped: Boolean)

/**
 * Lots saved in remarks as `DATA: [json]`, or as a raw JSON array.
 * A list is kept only when every lot is a real priced line and the gross matches the ledger.
 * Pass [expectedWeightGrams] when the caller must also match the entry weight (edit forms, stock).
 */
object ReceiptLotParser {
    const val MAX_LOTS = 50

    /** Checked before any copy or decode of the suffix. */
    const val MAX_JSON_CHARS = 65_536

    private const val DATA_MARKER = "DATA: "
    private const val MAX_JSON_DEPTH = 8

    private val json = Json { ignoreUnknownKeys = true }

    private val requiredKeys = setOf("id", "totalWeightGrams", "ratePaisaPerQuintal", "grossPaisa")

    /**
     * The form encodes with default [Json], which drops a field equal to the domain default.
     * These are filled only after [requiredKeys] are present, then the strict DTO still requires them.
     */
    private val omittedWhenDefault: Map<String, JsonElement> = mapOf(
        "cropName" to JsonPrimitive("गेहूं"),
        "bags" to JsonPrimitive(0),
        "weightPerBagGrams" to JsonPrimitive(50_000),
        "extraWeightGrams" to JsonPrimitive(0),
        "labValueGrams" to JsonPrimitive(0),
        "baseValueGrams" to JsonPrimitive(0),
        "labValueBps" to JsonPrimitive(0),
        "baseValueBps" to JsonPrimitive(0),
        "baseRatePaisaPerQuintal" to JsonPrimitive(0),
    )

    fun buyLots(remarks: String?, expectedGrossPaisa: Long, expectedWeightGrams: Long? = null): List<BuyCropLot> =
        readBuy(remarks, expectedGrossPaisa, expectedWeightGrams).lots

    fun sellLots(remarks: String?, expectedGrossPaisa: Long, expectedWeightGrams: Long? = null): List<SellCropLot> =
        readSell(remarks, expectedGrossPaisa, expectedWeightGrams).lots

    fun readBuy(remarks: String?, expectedGrossPaisa: Long, expectedWeightGrams: Long? = null): ParsedLots<BuyCropLot> =
        accept(remarks, expectedGrossPaisa, expectedWeightGrams, CropLotWire::toBuyLot, ::shownBuyLots)

    fun readSell(remarks: String?, expectedGrossPaisa: Long, expectedWeightGrams: Long? = null): ParsedLots<SellCropLot> =
        accept(remarks, expectedGrossPaisa, expectedWeightGrams, CropLotWire::toSellLot, ::shownSellLots)

    fun shownBuyLots(
        lots: List<BuyCropLot>,
        expectedGrossPaisa: Long,
        expectedWeightGrams: Long? = null,
    ): List<BuyCropLot> {
        if (lots.any { !buyFiguresMatch(it) }) return emptyList()
        if (!weightMatches(lots.map { it.totalWeightGrams }, expectedWeightGrams)) return emptyList()
        return shown(lots, expectedGrossPaisa) { it.grossPaisa }
    }

    fun shownSellLots(
        lots: List<SellCropLot>,
        expectedGrossPaisa: Long,
        expectedWeightGrams: Long? = null,
    ): List<SellCropLot> {
        if (lots.any { !sellFiguresMatch(it) }) return emptyList()
        if (!weightMatches(lots.map { it.totalWeightGrams }, expectedWeightGrams)) return emptyList()
        return shown(lots, expectedGrossPaisa) { it.grossPaisa }
    }

    private fun <T> accept(
        remarks: String?,
        expectedGrossPaisa: Long,
        expectedWeightGrams: Long?,
        toDomain: (CropLotWire) -> T,
        acceptLots: (List<T>, Long, Long?) -> List<T>,
    ): ParsedLots<T> {
        val wires = readWires(remarks)
        if (wires.dropped) return ParsedLots(emptyList(), true)
        if (wires.lots.isEmpty()) return ParsedLots(emptyList(), false)
        val shown = acceptLots(wires.lots.map(toDomain), expectedGrossPaisa, expectedWeightGrams)
        return if (shown.isEmpty()) ParsedLots(emptyList(), true) else ParsedLots(shown, false)
    }

    private fun readWires(remarks: String?): ParsedLots<CropLotWire> {
        val payload = lotJsonPayload(remarks) ?: return ParsedLots(emptyList(), payloadWasRejected(remarks))
        if (!withinDecodeBudget(payload)) return ParsedLots(emptyList(), true)
        val array = try {
            json.parseToJsonElement(payload) as? JsonArray
        } catch (_: Exception) {
            null
        } ?: return ParsedLots(emptyList(), true)
        if (array.isEmpty()) return ParsedLots(emptyList(), false)
        if (array.size > MAX_LOTS) return ParsedLots(emptyList(), true)
        val decoded = ArrayList<CropLotWire>(array.size)
        try {
            for (element in array) {
                val obj = completeObject(element) ?: return ParsedLots(emptyList(), true)
                decoded.add(json.decodeFromJsonElement(CropLotWire.serializer(), obj))
            }
        } catch (_: Exception) {
            return ParsedLots(emptyList(), true)
        }
        return ParsedLots(decoded, false)
    }

    private fun <T> shown(lots: List<T>, expectedGrossPaisa: Long, grossOf: (T) -> Long): List<T> {
        if (lots.isEmpty() || lots.size > MAX_LOTS) return emptyList()
        val sum = sumLong(lots.map(grossOf)) ?: return emptyList()
        return if (sum == expectedGrossPaisa) lots else emptyList()
    }

    private fun weightMatches(weights: List<Long>, expectedWeightGrams: Long?): Boolean {
        if (expectedWeightGrams == null) return true
        val sum = sumLong(weights) ?: return false
        return sum == expectedWeightGrams
    }

    /**
     * Suffix after the last `DATA: `. The length is checked from that index before the suffix is copied.
     * A raw JSON array is the older shape.
     */
    private fun lotJsonPayload(remarks: String?): String? {
        if (remarks.isNullOrEmpty()) return null
        val markerAt = remarks.lastIndexOf(DATA_MARKER)
        if (markerAt >= 0) {
            val start = markerAt + DATA_MARKER.length
            if (remarks.length - start > MAX_JSON_CHARS) return null
            return remarks.substring(start).trim().takeIf { it.startsWith("[") }
        }
        val start = remarks.indexOfFirst { !it.isWhitespace() }
        if (start < 0 || remarks[start] != '[') return null
        val end = remarks.indexOfLast { !it.isWhitespace() }
        if (end - start + 1 > MAX_JSON_CHARS) return null
        return remarks.substring(start, end + 1)
    }

    /** A `DATA: ` suffix that was too long to copy is a rejected payload, not a missing one. */
    private fun payloadWasRejected(remarks: String?): Boolean {
        if (remarks.isNullOrEmpty()) return false
        val markerAt = remarks.lastIndexOf(DATA_MARKER)
        if (markerAt >= 0) {
            return remarks.length - (markerAt + DATA_MARKER.length) > MAX_JSON_CHARS
        }
        val start = remarks.indexOfFirst { !it.isWhitespace() }
        if (start < 0 || remarks[start] != '[') return false
        val end = remarks.indexOfLast { !it.isWhitespace() }
        return end - start + 1 > MAX_JSON_CHARS
    }

    private fun withinDecodeBudget(payload: String): Boolean {
        if (payload.length > MAX_JSON_CHARS) return false
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in payload) {
            if (inString) {
                if (escaped) {
                    escaped = false
                    continue
                }
                when (ch) {
                    '\\' -> escaped = true
                    '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '[', '{' -> {
                    depth++
                    if (depth > MAX_JSON_DEPTH) return false
                }
                ']', '}' -> {
                    depth--
                    if (depth < 0) return false
                }
            }
        }
        return depth == 0
    }

    private fun completeObject(element: JsonElement): JsonObject? {
        val obj = element as? JsonObject ?: return null
        if (requiredKeys.any { key -> obj[key] == null || obj[key] is JsonNull }) return null
        val id = obj["id"]
        if (id !is JsonPrimitive || !id.isString || id.content.isBlank()) return null
        if (omittedWhenDefault.keys.all { it in obj }) return obj
        val filled = LinkedHashMap<String, JsonElement>(obj.size + omittedWhenDefault.size)
        filled.putAll(obj)
        for ((key, value) in omittedWhenDefault) {
            if (key !in filled) filled[key] = value
        }
        return JsonObject(filled)
    }

    private fun sumLong(values: List<Long>): Long? {
        var sum = 0L
        for (value in values) {
            val next = sum + value
            if ((value > 0L && next < sum) || (value < 0L && next > sum)) return null
            sum = next
        }
        return sum
    }
}

internal fun buyFiguresMatch(lot: BuyCropLot): Boolean {
    if (lot.labValueBps < 0L || lot.baseValueBps < 0L || lot.baseRatePaisaPerQuintal < 0L) return false
    if (lot.labValueBps > 0L && lot.baseValueBps > 0L && lot.baseRatePaisaPerQuintal > 0L) {
        val expectedRate = BuyCropLot.effectiveLabRatePaisa(lot.labValueBps, lot.baseValueBps, lot.baseRatePaisaPerQuintal)
        if (expectedRate <= 0L || lot.ratePaisaPerQuintal != expectedRate) return false
        return lotFiguresMatch(
            bags = lot.bags,
            weightPerBagGrams = lot.weightPerBagGrams,
            extraWeightGrams = lot.extraWeightGrams,
            totalWeightGrams = lot.totalWeightGrams,
            ratePaisaPerQuintal = expectedRate,
            grossPaisa = lot.grossPaisa,
            wholeRupeeGross = true,
        )
    }
    if (lot.labValueGrams > 0L && lot.baseValueGrams > 0L) return labFiguresMatch(lot)
    if (lot.labValueGrams < 0L || lot.baseValueGrams < 0L) return false
    return lotFiguresMatch(
        bags = lot.bags,
        weightPerBagGrams = lot.weightPerBagGrams,
        extraWeightGrams = lot.extraWeightGrams,
        totalWeightGrams = lot.totalWeightGrams,
        ratePaisaPerQuintal = lot.ratePaisaPerQuintal,
        grossPaisa = lot.grossPaisa,
        wholeRupeeGross = true,
    )
}

/** Lab weight is `(lab / base) * base`, which [BuyCropLot.create] writes as `lab * base / base`. Bags may be 0. */
private fun labFiguresMatch(lot: BuyCropLot): Boolean {
    if (lot.bags < 0L || lot.weightPerBagGrams < 0L || lot.extraWeightGrams < 0L) return false
    if (lot.ratePaisaPerQuintal <= 0L || lot.grossPaisa <= 0L) return false
    val weight = labWeightGrams(lot.labValueGrams, lot.baseValueGrams) ?: return false
    if (weight != lot.totalWeightGrams) return false
    val exact = MandiMathEngine.grossAmountPaisa(weight, lot.ratePaisaPerQuintal)
    return lot.grossPaisa == (exact / 100L) * 100L
}

private fun labWeightGrams(labValueGrams: Long, baseValueGrams: Long): Long? {
    if (labValueGrams <= 0L || baseValueGrams <= 0L) return null
    if (labValueGrams > Long.MAX_VALUE / baseValueGrams) return null
    val weight = labValueGrams * baseValueGrams / baseValueGrams
    return weight.takeIf { it > 0L }
}

internal fun sellFiguresMatch(lot: SellCropLot): Boolean = lotFiguresMatch(
    bags = lot.bags,
    weightPerBagGrams = lot.weightPerBagGrams,
    extraWeightGrams = lot.extraWeightGrams,
    totalWeightGrams = lot.totalWeightGrams,
    ratePaisaPerQuintal = lot.ratePaisaPerQuintal,
    grossPaisa = lot.grossPaisa,
    wholeRupeeGross = false,
)

/**
 * Bags, per-bag weight, rate, and gross must be positive. Weight is bags times per-bag weight plus extra.
 * Gross must be the recomputed amount. Buy gross is cut down to the whole rupee, the same as [BuyCropLot.create].
 */
internal fun lotFiguresMatch(
    bags: Long,
    weightPerBagGrams: Long,
    extraWeightGrams: Long,
    totalWeightGrams: Long,
    ratePaisaPerQuintal: Long,
    grossPaisa: Long,
    wholeRupeeGross: Boolean,
): Boolean {
    if (bags <= 0L || weightPerBagGrams <= 0L || ratePaisaPerQuintal <= 0L || grossPaisa <= 0L) return false
    if (extraWeightGrams < 0L || totalWeightGrams <= 0L) return false
    val product = checkedProduct(bags, weightPerBagGrams) ?: return false
    if (extraWeightGrams > Long.MAX_VALUE - product) return false
    val weight = product + extraWeightGrams
    if (weight != totalWeightGrams) return false
    val exact = MandiMathEngine.grossAmountPaisa(weight, ratePaisaPerQuintal)
    val expected = if (wholeRupeeGross) (exact / 100L) * 100L else exact
    return grossPaisa == expected
}

private fun checkedProduct(a: Long, b: Long): Long? {
    if (a <= 0L || b <= 0L) return null
    if (b > Long.MAX_VALUE / a) return null
    return a * b
}

@Serializable
private data class CropLotWire(
    val id: String,
    val cropName: String,
    val bags: Long,
    val weightPerBagGrams: Long,
    val extraWeightGrams: Long,
    val totalWeightGrams: Long,
    val ratePaisaPerQuintal: Long,
    val grossPaisa: Long,
    val labValueGrams: Long,
    val baseValueGrams: Long,
    val labValueBps: Long = 0L,
    val baseValueBps: Long = 0L,
    val baseRatePaisaPerQuintal: Long = 0L,
) {
    fun toBuyLot(): BuyCropLot = BuyCropLot(
        id = id,
        cropName = cropName.ifBlank { "गेहूं" },
        bags = bags,
        weightPerBagGrams = weightPerBagGrams,
        extraWeightGrams = extraWeightGrams,
        totalWeightGrams = totalWeightGrams,
        ratePaisaPerQuintal = ratePaisaPerQuintal,
        grossPaisa = grossPaisa,
        labValueGrams = labValueGrams,
        baseValueGrams = baseValueGrams,
        labValueBps = labValueBps,
        baseValueBps = baseValueBps,
        baseRatePaisaPerQuintal = baseRatePaisaPerQuintal,
    )

    fun toSellLot(): SellCropLot = SellCropLot(
        id = id,
        cropName = cropName.ifBlank { "गेहूं" },
        bags = bags,
        weightPerBagGrams = weightPerBagGrams,
        extraWeightGrams = extraWeightGrams,
        totalWeightGrams = totalWeightGrams,
        ratePaisaPerQuintal = ratePaisaPerQuintal,
        grossPaisa = grossPaisa,
    )
}
