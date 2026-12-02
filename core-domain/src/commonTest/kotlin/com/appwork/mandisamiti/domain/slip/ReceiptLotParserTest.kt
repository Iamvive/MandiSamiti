package com.appwork.mandisamiti.domain.slip

import com.appwork.mandisamiti.domain.model.BuyCropLot
import com.appwork.mandisamiti.domain.model.SellCropLot
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReceiptLotParserTest {

    @Test
    fun emptyObjectAndMissingFieldsAreNotLots() {
        assertEquals(emptyList(), ReceiptLotParser.buyLots("DATA: [{}]", 0L))
        assertEquals(emptyList(), ReceiptLotParser.sellLots("[{}]", 0L))
        assertEquals(emptyList(), ReceiptLotParser.buyLots("""DATA: [{"id":"21cb9d65"}]""", 0L))
        assertEquals(
            emptyList(),
            ReceiptLotParser.sellLots(
                """[{"id":"x","bags":4,"totalWeightGrams":200000,"ratePaisaPerQuintal":100000}]""",
                200_000L,
            ),
        )
    }

    @Test
    fun typeMismatchRejectsTheWholeList() {
        val bad = """[{"id":"x","bags":"four","totalWeightGrams":100000,"ratePaisaPerQuintal":100,"grossPaisa":100}]"""
        assertEquals(emptyList(), ReceiptLotParser.buyLots("DATA: $bad", 100L))
        val mixed = """[{"id":"ok","totalWeightGrams":100000,"ratePaisaPerQuintal":100,"grossPaisa":100},{}]"""
        assertEquals(emptyList(), ReceiptLotParser.sellLots(mixed, 100L))
    }

    @Test
    fun extraKeysAreIgnored() {
        val lot = BuyCropLot.create("गेहूं", 4, 50_000L, 0L, 100_000L, id = "raw")
        val encoded = Json.encodeToString(lot)
        val withExtra = encoded.dropLast(1) + ""","note":"ignore-me","flags":[1,2]}"""
        assertEquals(listOf(lot), ReceiptLotParser.buyLots("[$withExtra]", lot.grossPaisa))
    }

    @Test
    fun omittedEncoderDefaultsStillRoundTrip() {
        val lot = SellCropLot.create("गेहूं", 4, 50_000L, 0L, 100_000L, id = "raw")
        val raw = Json.encodeToString(listOf(lot))
        assertFalse(raw.contains("cropName"))
        assertFalse(raw.contains("weightPerBagGrams"))
        assertFalse(raw.contains("extraWeightGrams"))
        assertEquals(listOf(lot), ReceiptLotParser.sellLots(raw, lot.grossPaisa))

        val lab = BuyCropLot.create(
            cropName = "गेहूं",
            bags = 0L,
            weightPerBagGrams = 0L,
            extraWeightGrams = 0L,
            ratePaisaPerQuintal = 200_000L,
            id = "lab",
            labValueGrams = 1_000_000L,
            baseValueGrams = 100_000L,
        )
        val labJson = Json.encodeToString(listOf(lab))
        assertFalse(labJson.contains("\"bags\""))
        val read = ReceiptLotParser.readBuy("DATA: $labJson", lab.grossPaisa, lab.totalWeightGrams)
        assertFalse(read.dropped)
        assertEquals(listOf(lab), read.lots)
    }

    @Test
    fun hugeArrayIsRejectedBeforeDecode() {
        val huge = buildString {
            append('[')
            while (length <= ReceiptLotParser.MAX_JSON_CHARS) append("0,")
            append("0]")
        }
        assertTrue(huge.length > ReceiptLotParser.MAX_JSON_CHARS)
        val read = ReceiptLotParser.readBuy("DATA: $huge", 0L)
        assertEquals(emptyList(), read.lots)
        assertTrue(read.dropped)
    }

    @Test
    fun lotCountAboveTheCapIsRejected() {
        fun priced(i: Int) =
            """{"id":"l$i","bags":1,"weightPerBagGrams":100000,"extraWeightGrams":0,"totalWeightGrams":100000,"ratePaisaPerQuintal":100,"grossPaisa":100}"""
        val over = (1..ReceiptLotParser.MAX_LOTS + 1).joinToString(prefix = "[", postfix = "]", transform = ::priced)
        assertEquals(emptyList(), ReceiptLotParser.sellLots(over, (ReceiptLotParser.MAX_LOTS + 1) * 100L))

        val atCap = (1..ReceiptLotParser.MAX_LOTS).joinToString(prefix = "[", postfix = "]", transform = ::priced)
        val parsed = ReceiptLotParser.sellLots(atCap, ReceiptLotParser.MAX_LOTS * 100L)
        assertEquals(ReceiptLotParser.MAX_LOTS, parsed.size)
        assertEquals(ReceiptLotParser.MAX_LOTS * 100L, parsed.sumOf { it.grossPaisa })
    }

    @Test
    fun nonPositiveOrInconsistentLotFiguresAreRejected() {
        fun lot(gross: Long, bags: Long = 1, weightPerBag: Long = 100_000, total: Long = 100_000, rate: Long = 100) =
            """[{"id":"a","bags":$bags,"weightPerBagGrams":$weightPerBag,"extraWeightGrams":0,"totalWeightGrams":$total,"ratePaisaPerQuintal":$rate,"grossPaisa":$gross}]"""

        assertTrue(ReceiptLotParser.readSell(lot(gross = 0), 0L).dropped)
        assertTrue(ReceiptLotParser.readSell(lot(gross = 100, bags = 0, total = 0), 100L).dropped)
        assertTrue(ReceiptLotParser.readSell(lot(gross = 100, weightPerBag = 0, total = 0), 100L).dropped)
        assertTrue(ReceiptLotParser.readSell(lot(gross = 100, rate = 0), 100L).dropped)
        assertTrue(ReceiptLotParser.readSell(lot(gross = 100, total = 50_000), 100L).dropped)
        assertTrue(ReceiptLotParser.readSell(lot(gross = 50), 50L).dropped)

        // 1 quintal at ₹1.01 is 101 paisa. Buy keeps the whole rupee, ₹1.00.
        val cut = lot(gross = 100, rate = 101)
        assertEquals(100L, ReceiptLotParser.buyLots(cut, 100L).single().grossPaisa)
        assertTrue(ReceiptLotParser.readSell(cut, 100L).dropped)
        val exact = lot(gross = 101, rate = 101)
        assertEquals(101L, ReceiptLotParser.sellLots(exact, 101L).single().grossPaisa)
        assertTrue(ReceiptLotParser.readBuy(exact, 101L).dropped)

        val real = SellCropLot.create("गेहूं", 4, 50_000L, 0L, 100_000L, id = "raw")
        val remarks = Json.encodeToString(listOf(real))
        assertEquals(listOf(real), ReceiptLotParser.sellLots(remarks, real.grossPaisa, real.totalWeightGrams))
        assertTrue(ReceiptLotParser.readSell(remarks, real.grossPaisa, real.totalWeightGrams + 1).dropped)
    }

    @Test
    fun villageNoteContainingDataMarkerDoesNotReplaceTheSuffix() {
        val lot1 = customerLot(bags = 21, extraGrams = 42_000L, rate = 505_100L, id = "lot-1")
        val lot2 = customerLot(bags = 29, extraGrams = 5_000L, rate = 412_100L, id = "lot-2")
        val sum = lot1.grossPaisa + lot2.grossPaisa
        val decoy = BuyCropLot(
            id = "decoy",
            cropName = "गेहूं",
            bags = 1,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            totalWeightGrams = 100_000L,
            ratePaisaPerQuintal = sum,
            grossPaisa = sum,
        )
        val real = Json.encodeToString(listOf(lot1, lot2))
        val remarks = "गाँव: DATA: ${Json.encodeToString(listOf(decoy))} | DATA: $real"
        assertEquals(listOf(lot1, lot2), ReceiptLotParser.buyLots(remarks, sum))

        val noted = "गाँव: नोट DATA: देखो | DATA: $real"
        assertEquals(listOf(lot1, lot2), ReceiptLotParser.buyLots(noted, sum))
    }

    @Test
    fun lotSumThatDiffersFromTheLedgerIsDropped() {
        val lot1 = customerLot(bags = 21, extraGrams = 42_000L, rate = 505_100L, id = "lot-1")
        val lot2 = customerLot(bags = 29, extraGrams = 5_000L, rate = 412_100L, id = "lot-2")
        val remarks = "DATA: ${Json.encodeToString(listOf(lot1, lot2))}"
        val sum = lot1.grossPaisa + lot2.grossPaisa
        assertEquals(emptyList(), ReceiptLotParser.buyLots(remarks, sum + 100L))
        assertEquals(listOf(lot1, lot2), ReceiptLotParser.buyLots(remarks, sum))
        assertEquals(5_409_600L, lot1.grossPaisa)
        assertEquals(5_876_500L, lot2.grossPaisa)
    }

    @Test
    fun grossOverflowDoesNotWrapIntoAMatch() {
        val payload = """[{"id":"a","totalWeightGrams":1,"ratePaisaPerQuintal":1,"grossPaisa":${Long.MAX_VALUE}},{"id":"b","totalWeightGrams":1,"ratePaisaPerQuintal":1,"grossPaisa":1}]"""
        assertEquals(emptyList(), ReceiptLotParser.buyLots("DATA: $payload", Long.MAX_VALUE + 1L))
    }

    private fun customerLot(bags: Long, extraGrams: Long, rate: Long, id: String) = BuyCropLot.create(
        cropName = "गेहूं",
        bags = bags,
        weightPerBagGrams = 49_000L,
        extraWeightGrams = extraGrams,
        ratePaisaPerQuintal = rate,
        id = id,
    )
}
