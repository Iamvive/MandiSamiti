package com.appwork.mandisamiti.ui.buy

import com.appwork.mandisamiti.ui.slip.ReceiptLotParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BuyEntryFormStateTest {
    @Test
    fun previewMatchesTheBuyWorkedExample() {
        val f = BuyEntryFormState().apply {
            farmerName = "रमेश किसान"
            bags = "10"; weightPerBagKg = "50"; extraWeightKg = "5"; ratePerQuintal = "2500"
            commissionPercent = "2"; labourPerBag = "5"; advancePaid = "1000"
        }
        // Net payable = roundToNearest10(1,262,500 - 5,000 - 25,250) = 1,232,000; payout after the 100,000 advance = 1,132,000
        // Commission absorbs rounding: 1,262,500 - 5,000 - 1,232,000 = 25,500 paisa
        assertEquals(1_232_000, f.preview().netPayablePaisa)
        assertEquals(1_132_000, f.aggregatePreview().payoutPaisa)
    }

    @Test
    fun bagWeightWithTwoDecimalsGivesExactGrams() {
        val f = BuyEntryFormState().apply {
            bags = "10"; weightPerBagKg = "50.25"; ratePerQuintal = "2500"
        }
        assertEquals(502_500L, f.aggregatePreview().totalWeightGrams)
    }

    @Test
    fun blankFieldsPreviewAsZeroNotCrash() {
        assertEquals(0, BuyEntryFormState().preview().grossPaisa)
    }

    @Test
    fun multiLotCalculationAggregatesCorrectly() {
        val f = BuyEntryFormState().apply {
            farmerName = "सुनील कुमार"
            village = "इंदौर"
            commissionPercent = "2" // 2%
            labourPerBag = "5" // ₹5/bag
            advancePaid = "0"

            // Lot 1: गेहूं शरबती: 10 bags, 50kg, rate 2800 -> 5 Qtl @ 2800 = 14,000
            lots[0].cropName = "गेहूं शरबती"
            lots[0].bags = "10"
            lots[0].weightPerBagKg = "50"
            lots[0].ratePerQuintal = "2800"

            // Lot 2: गेहूं लोकवान: 20 bags, 50kg, rate 2450 -> 10 Qtl @ 2450 = 24,500
            addLot("गेहूं लोकवान")
            lots[1].bags = "20"
            lots[1].weightPerBagKg = "50"
            lots[1].ratePerQuintal = "2450"
        }

        val agg = f.aggregatePreview()
        // Total bags: 10 + 20 = 30
        assertEquals(30L, agg.totalBags)
        // Total weight: 500kg + 1000kg = 1500kg = 1,500,000 grams = 15 Quintals
        assertEquals(1_500_000L, agg.totalWeightGrams)
        // Total gross: 14,000 + 24,500 = 38,500 = 3,850,000 paisa
        assertEquals(3_850_000L, agg.totalGrossPaisa)
        // Commission (2% on 38,500) = 770 = 77,000 paisa
        assertEquals(77_000L, agg.commissionPaisa)
        // Labour (30 bags * 5) = 150 = 15,000 paisa
        assertEquals(15_000L, agg.labourPaisa)
        // Net payable = 38,500 - 770 - 150 - 0 = 37,580 = 3,758,000 paisa
        assertEquals(3_758_000L, agg.netPayablePaisa)
    }

    @Test
    fun appLevelValidationChecks() {
        val f = BuyEntryFormState()

        // Empty farmer name blocks saving
        assertFalse(f.canSave())
        assertEquals("किसान का नाम दर्ज करें", f.validationReason())

        f.farmerName = "रामू"
        f.updatePhone("9876543210")
        f.village = "TEST गाँव"
        // Active lot with empty bags blocks saving
        assertFalse(f.canSave())
        assertTrue(f.validationReason()?.contains("बोरी") == true)

        f.bags = "10"
        f.weightPerBagKg = "50"
        f.ratePerQuintal = "2500"

        // Phone is required now (2026-10-31); a blank phone blocks saving
        f.phone = ""
        assertFalse(f.canSave())
        assertEquals("मोबाइल नंबर दर्ज करें", f.validationReason())

        // Invalid phone (< 10 digits) blocks saving
        f.updatePhone("98765")
        assertFalse(f.canSave())
        assertTrue(f.validationReason()?.contains("10 अंकों") == true)

        // Valid 10-digit Indian phone allows saving
        f.updatePhone("9876543210")
        assertTrue(f.canSave())
    }

    @Test
    fun toBuyEntryConstructsValidEntityAndPopulatesBack() {
        val f = BuyEntryFormState().apply {
            farmerName = "राधे श्याम"
            selectedFarmerId = "party-123"
            phone = "9876543210"
            village = "खेड़ा"
            bags = "10"
            weightPerBagKg = "50"
            extraWeightKg = "5"
            ratePerQuintal = "2500"
            commissionPercent = "2"
            labourPerBag = "5"
            advancePaid = "1000"
        }
        val entry = f.toBuyEntry(shopId = "shop-123")
        assertEquals("shop-123", entry.shopId)
        assertEquals("party-123", entry.farmerId)
        assertEquals("9876543210", entry.vehicleNumber)
        assertEquals(10L, entry.bagsCount)
        assertEquals(50_000L, entry.weightPerBagGrams)
        assertEquals(5_000L, entry.extraWeightGrams)
        assertEquals(505_000L, entry.totalWeightGrams)
        assertEquals(250_000L, entry.ratePaisaPerQuintal)
        assertEquals(200L, entry.commissionBps)
        assertEquals(500L, entry.labourPerBagPaisa)
        assertEquals(100_000L, entry.advancePaidPaisa)
        assertEquals(1_262_500L, entry.grossPaisa)
        assertEquals(25_500L, entry.commissionPaisa)
        assertEquals(5_000L, entry.labourPaisa)
        assertEquals(1_232_000L, entry.netPayablePaisa)

        val restoredForm = BuyEntryFormState()
        restoredForm.populateFrom(entry)
        assertEquals("party-123", restoredForm.farmerName)
        assertEquals("party-123", restoredForm.selectedFarmerId)
        assertEquals("9876543210", restoredForm.phone)
        assertEquals("10", restoredForm.bags)
        assertEquals("50", restoredForm.weightPerBagKg)
        assertEquals("5.0", restoredForm.extraWeightKg)
        assertEquals("2500", restoredForm.ratePerQuintal)
        assertEquals("2", restoredForm.commissionPercent)
        assertEquals("5", restoredForm.labourPerBag)
        assertEquals("1000", restoredForm.advancePaid)
        assertEquals("खेड़ा", restoredForm.village)
        assertEquals("खेड़ा", extractVillage(entry.remarks))
    }

    @Test
    fun tamperedMultiLotSaveIsANoOpUntilLotsAreEdited() {
        val form = BuyEntryFormState().apply {
            farmerName = "राधे श्याम"
            phone = "9876543210"
            village = "खेड़ा"
            commissionPercent = "0"
            labourPerBag = "0"
            lots[0].bags = "10"
            lots[0].weightPerBagKg = "50"
            lots[0].ratePerQuintal = "2500"
            addLot("गेहूं")
            lots[1].bags = "8"
            lots[1].weightPerBagKg = "40"
            lots[1].ratePerQuintal = "2000"
        }
        val entry = form.toBuyEntry(shopId = "shop-123")
        val tampered = entry.copy(remarks = "गाँव: खेड़ा | DATA: [{}]")
        val restored = BuyEntryFormState().apply { populateFrom(tampered) }
        assertEquals(1, restored.lots.size)
        assertFalse(restored.hasUnsavedChanges(tampered))
        val saved = restored.toBuyEntry(shopId = "shop-123", existingId = entry.id, existingEntry = tampered)
        assertEquals(tampered.grossPaisa, saved.grossPaisa)
        assertEquals(tampered.netPayablePaisa, saved.netPayablePaisa)
        assertEquals(tampered.bagsCount, saved.bagsCount)
        assertEquals(tampered.totalWeightGrams, saved.totalWeightGrams)
        assertEquals(tampered.remarks, saved.remarks)

        restored.lots[0].bags = "1"
        assertTrue(restored.hasUnsavedChanges(tampered))
    }

    @Test
    fun labSlipRoundTripsWithoutDroppingLabMode() {
        val form = BuyEntryFormState().apply {
            farmerName = "राम लाल"
            phone = "9876543210"
            village = "राया"
            commissionPercent = "0"
            labourPerBag = "0"
            lots[0].bags = "20"
            lots[0].weightPerBagKg = "50"
            lots[0].labMode = true
            lots[0].labValueQuintals = "40.6"
            lots[0].baseValueQuintals = "42"
            lots[0].ratePerQuintal = "10000"
        }
        val entry = form.toBuyEntry(shopId = "shop-1")
        val restored = BuyEntryFormState().apply { populateFrom(entry) }
        assertTrue(restored.lots.single().labMode)
        assertEquals("40.6", restored.lots.single().labValueQuintals)
        assertEquals("42", restored.lots.single().baseValueQuintals)
        assertEquals("10000", restored.lots.single().ratePerQuintal)
        assertFalse(restored.hasUnsavedChanges(entry))
        val saved = restored.toBuyEntry(shopId = "shop-1", existingId = entry.id, existingEntry = entry)
        assertEquals(
            entry.copy(updatedAt = 0L, revision = 0L),
            saved.copy(updatedAt = 0L, revision = 0L),
        )
        val lots = ReceiptLotParser.readBuy(saved.remarks, saved.grossPaisa, saved.totalWeightGrams).lots
        assertTrue(lots.single().labValueBps > 0L && lots.single().baseValueBps > 0L)
        assertEquals(20L, saved.bagsCount)
        assertEquals(966_700L, lots.single().ratePaisaPerQuintal)
    }

    @Test
    fun addLotStopsAtTheParserCap() {
        val form = BuyEntryFormState()
        repeat(80) { form.addLot() }
        assertEquals(ReceiptLotParser.MAX_LOTS, form.lots.size)
    }

    @Test
    fun extractVillageHandlesVariousRemarksFormats() {
        assertEquals("विशनपुर", extractVillage("गाँव: विशनपुर | DATA: []"))
        assertEquals("विशनपुर", extractVillage("गाँव: विशनपुर"))
        assertEquals(null, extractVillage("DATA: []"))
        assertEquals(null, extractVillage(""))
        assertEquals(null, extractVillage(null))
    }

    @Test
    fun blankCommissionNeverGoesNegativeFromRounding() {
        val f = BuyEntryFormState().apply {
            farmerName = "रमेश किसान"
            bags = "1"; weightPerBagKg = "50"; ratePerQuintal = "2512"
            commissionPercent = ""; labourPerBag = ""
        }
        // Gross Rs 1,256 would round UP to Rs 1,260 and make commission -Rs 4. It must round down to Rs 1,250 instead.
        val agg = f.aggregatePreview()
        assertTrue(agg.commissionPaisa >= 0, "commission was ${agg.commissionPaisa}")
        assertEquals(125_000L, agg.netPayablePaisa)
    }

    @Test
    fun extraWeightLabourHalfUnitRule() {
        val form20 = BuyEntryFormState().apply {
            farmerName = "रमेश किसान"
            bags = "10"; weightPerBagKg = "50"; extraWeightKg = "20"; ratePerQuintal = "2000"
            commissionPercent = "0"; labourPerBag = "5"; advancePaid = "0"
        }
        // 20 kg or less: no extra bori billed for labour (10 bags * 5 = 50 Rs = 5000 paisa)
        assertEquals(5_000L, form20.aggregatePreview().labourPaisa)

        val form21 = BuyEntryFormState().apply {
            farmerName = "रमेश किसान"
            bags = "10"; weightPerBagKg = "50"; extraWeightKg = "21"; ratePerQuintal = "2000"
            commissionPercent = "0"; labourPerBag = "5"; advancePaid = "0"
        }
        // > 20 kg: bills +1 bori for labour (11 bags * 5 = 55 Rs = 5500 paisa)
        assertEquals(5_500L, form21.aggregatePreview().labourPaisa)
    }

    @Test
    fun editingAnEntryWithoutLotDataKeepsTheEntryIdAsLotId() {
        val saved = BuyEntryFormState().apply {
            farmerName = "रमेश किसान"
            bags = "10"; weightPerBagKg = "50"; ratePerQuintal = "2500"
        }.toBuyEntry(shopId = "shop-123").copy(remarks = null)

        val edit = BuyEntryFormState().apply { populateFrom(saved) }

        // SixRLots uses the entry id for such a lot; a new id would orphan its 6R.
        assertEquals(saved.id, edit.lots.single().id)
    }
}
