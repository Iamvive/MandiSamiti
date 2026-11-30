package com.appwork.mandisamiti.ui.slip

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

/**
 * Lots printed on a parchi come from the remarks suffix `DATA: [json]`.
 * The domain lot types default every field, so `[{}]` would otherwise become a real line.
 * Decode a strict wire object, then keep the list only when it matches the ledger gross.
 */
internal object ReceiptLotParser {
    const val MAX_LOTS = 50

    /** Checked before any decode. 50 lots of ordinary field text fit; a hostile array does not. */
    const val MAX_JSON_CHARS = 65_536

    private const val MAX_JSON_DEPTH = 8

    private val json = Json { ignoreUnknownKeys = true }

    /** Present on every priced lot the form saves. Omitted only by an empty or partial object. */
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
    )

    fun buyLots(remarks: String?, expectedGrossPaisa: Long): List<BuyCropLot> =
        decode(remarks, expectedGrossPaisa, CropLotWire::toBuyLot) { it.grossPaisa }

    fun sellLots(remarks: String?, expectedGrossPaisa: Long): List<SellCropLot> =
        decode(remarks, expectedGrossPaisa, CropLotWire::toSellLot) { it.grossPaisa }

    fun shownBuyLots(lots: List<BuyCropLot>, expectedGrossPaisa: Long): List<BuyCropLot> =
        shown(lots, expectedGrossPaisa) { it.grossPaisa }

    fun shownSellLots(lots: List<SellCropLot>, expectedGrossPaisa: Long): List<SellCropLot> =
        shown(lots, expectedGrossPaisa) { it.grossPaisa }

    private fun <T> decode(
        remarks: String?,
        expectedGrossPaisa: Long,
        toDomain: (CropLotWire) -> T,
        grossOf: (T) -> Long,
    ): List<T> {
        val payload = lotJsonPayload(remarks) ?: return emptyList()
        if (!withinDecodeBudget(payload)) return emptyList()
        val array = try {
            json.parseToJsonElement(payload) as? JsonArray
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        if (array.isEmpty() || array.size > MAX_LOTS) return emptyList()
        val decoded = ArrayList<T>(array.size)
        try {
            for (element in array) {
                val obj = completeObject(element) ?: return emptyList()
                decoded.add(toDomain(json.decodeFromJsonElement(CropLotWire.serializer(), obj)))
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return shown(decoded, expectedGrossPaisa, grossOf)
    }

    private fun <T> shown(lots: List<T>, expectedGrossPaisa: Long, grossOf: (T) -> Long): List<T> {
        if (lots.isEmpty() || lots.size > MAX_LOTS) return emptyList()
        val sum = sumPaisa(lots.map(grossOf)) ?: return emptyList()
        return if (sum == expectedGrossPaisa) lots else emptyList()
    }

    /** Suffix after the last `DATA: `. A raw JSON array is the older shape. */
    private fun lotJsonPayload(remarks: String?): String? {
        if (remarks.isNullOrBlank()) return null
        val trimmed = remarks.trim()
        val payload = if (trimmed.contains("DATA: ")) {
            trimmed.substringAfterLast("DATA: ").trim()
        } else {
            trimmed
        }
        return payload.takeIf { it.startsWith("[") }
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
        if (requiredKeys.all { it in obj } && omittedWhenDefault.keys.all { it in obj }) return obj
        val filled = LinkedHashMap<String, JsonElement>(obj.size + omittedWhenDefault.size)
        filled.putAll(obj)
        for ((key, value) in omittedWhenDefault) {
            if (key !in filled) filled[key] = value
        }
        return JsonObject(filled)
    }

    private fun sumPaisa(values: List<Long>): Long? {
        var sum = 0L
        for (value in values) {
            val next = sum + value
            if ((value > 0L && next < sum) || (value < 0L && next > sum)) return null
            sum = next
        }
        return sum
    }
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
