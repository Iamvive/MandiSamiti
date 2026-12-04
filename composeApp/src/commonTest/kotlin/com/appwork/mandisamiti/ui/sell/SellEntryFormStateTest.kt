package com.appwork.mandisamiti.ui.sell

import com.appwork.mandisamiti.domain.model.BillMode
import com.appwork.mandisamiti.domain.model.SellPartyKind
import com.appwork.mandisamiti.domain.model.TradeSettings
import com.appwork.mandisamiti.ui.slip.ReceiptLotParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SellEntryFormStateTest {

    @Test
    fun tamperedMultiLotSaveIsANoOpUntilLotsAreEdited() {
        val form = SellEntryFormState().apply {
            buyerName = "सुरेश"
            phone = "9876543210"
            lots[0].cropName = "गेहूं"
            lots[0].bags = "10"
            lots[0].weightPerBagKg = "50"
            lots[0].ratePerQuintal = "2000"
            addLot("सरसों")
            lots[1].bags = "4"
            lots[1].weightPerBagKg = "40"
            lots[1].ratePerQuintal = "3000"
        }
        val entry = form.toSellEntry(shopId = "shop-1")
        val tampered = entry.copy(remarks = "DATA: [{}]")
        val restored = SellEntryFormState().apply { populateFrom(tampered) }
        assertEquals(1, restored.lots.size)
        assertFalse(restored.hasUnsavedChanges(tampered))
        val saved = restored.toSellEntry(shopId = "shop-1", existingId = entry.id)
        assertEquals(tampered.grossPaisa, saved.grossPaisa)
        assertEquals(tampered.totalReceivablePaisa, saved.totalReceivablePaisa)
        assertEquals(tampered.bagsCount, saved.bagsCount)
        assertEquals(tampered.totalWeightGrams, saved.totalWeightGrams)
        assertEquals(tampered.remarks, saved.remarks)

        restored.lots[0].bags = "1"
        assertTrue(restored.hasUnsavedChanges(tampered))
    }

    @Test
    fun bagWeightWithTwoDecimalsGivesExactGrams() {
        val form = SellEntryFormState().apply {
            lots[0].cropName = "गेहूं"
            lots[0].bags = "10"
            lots[0].weightPerBagKg = "50.25"
            lots[0].ratePerQuintal = "2500"
        }
        assertEquals(502_500L, form.aggregatePreview().totalWeightGrams)
        val entry = form.toSellEntry(shopId = "shop-1")
        val restored = SellEntryFormState().apply { populateFrom(entry) }
        assertEquals("50.25", restored.lots[0].weightPerBagKg)
    }

    @Test
    fun addLotStopsAtTheParserCap() {
        val form = SellEntryFormState()
        repeat(80) { form.addLot() }
        assertEquals(ReceiptLotParser.MAX_LOTS, form.lots.size)
    }

    @Test
    fun customerCannotSelectBillOfSupply() {
        val state = SellEntryFormState()
        state.setParty(SellPartyKind.CUSTOMER)
        state.setMode(BillMode.BILL_OF_SUPPLY)
        assertEquals(BillMode.NORMAL, state.billMode, "Customer must never be allowed to select Bill of Supply")

        // If Merchant selects BOS, then party changes to Customer, BOS resets to NORMAL
        state.setParty(SellPartyKind.MERCHANT)
        state.setMode(BillMode.BILL_OF_SUPPLY)
        assertEquals(BillMode.BILL_OF_SUPPLY, state.billMode)
        state.setParty(SellPartyKind.CUSTOMER)
        assertEquals(BillMode.NORMAL, state.billMode, "Switching to Customer must reset mode to NORMAL")
    }

    @Test
    fun normalCustomerSingleLotCalculation() {
        val state = SellEntryFormState()
        state.buyerName = "Ramesh Kumar"
        state.updatePhone("9876543210")
        state.village = "सीहोर"
        state.setParty(SellPartyKind.CUSTOMER)
        state.commissionPercent = "2"
        state.labourPerBag = "5"

        val lot = state.lots[0]
        lot.cropName = "गेहूं"
        lot.bags = "10"
        lot.weightPerBagKg = "50"
        lot.ratePerQuintal = "2600"

        val preview = state.aggregatePreview()
        // 10 bags * 50kg = 500kg = 5.0 Qtl @ 2600 = Rs 13,000 (1,300,000 paisa)
        assertEquals(1_300_000, preview.grossPaisa)
        // Commission 2% = Rs 260 (26,000 paisa)
        assertEquals(26_000, preview.commissionPaisa)
        // Tulai is same as labour: no separate tulak
        assertEquals(0, preview.labourPaisa)
        // No Mandi tax or Cess on normal
        assertEquals(0, preview.mandiShulkPaisa)
        assertEquals(0, preview.krishakCessPaisa)
        assertEquals(0, preview.tulakPaisa)
        // Total receivable = Rs 13,260 (1,326,000 paisa)
        assertEquals(1_326_000, preview.totalReceivablePaisa)

        assertTrue(state.canSave())
        assertNull(state.validationReason())
    }

    @Test
    fun normalMerchantMultiLotCalculation() {
        val state = SellEntryFormState()
        state.buyerName = "Shree Agro Traders"
        state.updatePhone("9876543210")
        state.village = "सीहोर"
        state.setParty(SellPartyKind.MERCHANT)
        state.setMode(BillMode.NORMAL)
        state.commissionPercent = "1.5"
        state.labourPerBag = "4"

        // Lot 1: 20 bags Lokwan @ 2500
        state.lots[0].cropName = "गेहूं लोकवान"
        state.lots[0].bags = "20"
        state.lots[0].weightPerBagKg = "50"
        state.lots[0].ratePerQuintal = "2500" // Gross = Rs 25,000

        // Lot 2: 10 bags Sharbati @ 3000
        state.addLot("गेहूं शरबती")
        state.lots[1].bags = "10"
        state.lots[1].weightPerBagKg = "50"
        state.lots[1].ratePerQuintal = "3000" // Gross = Rs 15,000

        val preview = state.aggregatePreview()
        assertEquals(30, preview.totalBags)
        assertEquals(4_000_000, preview.grossPaisa) // Rs 40,000
        // Commission 1.5% of 40,000 = Rs 600 (60,000 paisa)
        assertEquals(60_000, preview.commissionPaisa)
        // Tulai is same as labour: no separate tulak
        assertEquals(0, preview.labourPaisa)
        // No Mandi tax on normal
        assertEquals(0, preview.mandiShulkPaisa)
        assertEquals(0, preview.tulakPaisa)
        // Total = 40,000 + 600 = Rs 40,600 (4,060,000 paisa)
        assertEquals(4_060_000, preview.totalReceivablePaisa)

        assertTrue(state.canSave())
    }

    @Test
    fun billOfSupplyMerchantRequiresGstinAndStateCode() {
        val state = SellEntryFormState()
        state.buyerName = "Kisan Seeds Corp"
        state.updatePhone("9876543210")
        state.village = "सीहोर"
        state.setParty(SellPartyKind.MERCHANT)
        state.setMode(BillMode.BILL_OF_SUPPLY)

        state.lots[0].bags = "20"
        state.lots[0].weightPerBagKg = "50"
        state.lots[0].ratePerQuintal = "2600"

        // Without GSTIN, save must be blocked
        assertFalse(state.canSave())
        assertEquals("व्यापारी GSTIN दर्ज करें", state.validationReason())

        // With invalid length GSTIN
        state.gstin = "12345"
        assertFalse(state.canSave())
        assertTrue(state.validationReason()?.contains("15") == true)

        // Valid GSTIN & State Code
        state.gstin = "23AAAAA0000A1Z5"
        state.stateCode = "23"
        assertTrue(state.canSave())

        val preview = state.aggregatePreview()
        // 20 bags x 50kg = 10 Qtl @ 2600 = Rs 26,000 (2,600,000 paisa)
        assertEquals(2_600_000, preview.grossPaisa)
        // Mandi Shulk 1.5% of 26,000 = Rs 390 (39,000 paisa)
        assertEquals(39_000, preview.mandiShulkPaisa)
        // Krishak Kalyan Cess 0% on BOS
        assertEquals(0, preview.krishakCessPaisa)
        // Tulai is same as labour: no separate tulak
        assertEquals(0, preview.labourPaisa)
        assertEquals(0, preview.tulakPaisa)
        // Commission (arat) 1.5% default: 26,000 * 1.5% = 390 (39,000 paisa)
        // Total = 26,000 + 390 (arat) + 390 (shulk) = Rs 26,780 (2,678,000 paisa)
        assertEquals(2_678_000, preview.totalReceivablePaisa)
    }

    @Test
    fun emptyFieldValidationGating() {
        val state = SellEntryFormState()
        // Empty buyer name
        assertFalse(state.canSave())
        assertEquals("ग्राहक का नाम दर्ज करें", state.validationReason())

        state.buyerName = "Sita Ram"
        // Empty phone
        assertFalse(state.canSave())
        assertEquals("मोबाइल नंबर दर्ज करें", state.validationReason())

        state.updatePhone("98765")
        assertFalse(state.canSave())
        assertTrue(state.validationReason()?.contains("10 अंकों") == true)

        state.updatePhone("9876543210")
        // Empty village
        assertFalse(state.canSave())
        assertEquals("गाँव / शहर का नाम दर्ज करें", state.validationReason())

        state.village = "सीहोर"
        // Empty bags
        assertFalse(state.canSave())
        assertEquals("फसल #1: बोरी संख्या दर्ज करें", state.validationReason())

        state.lots[0].bags = "10"
        // Empty rate
        assertFalse(state.canSave())
        assertEquals("फसल #1: भाव दर्ज करें", state.validationReason())

        state.lots[0].ratePerQuintal = "2500"
        assertTrue(state.canSave())
        assertNull(state.validationReason())
    }

    @Test
    fun toSellEntryRoundTripWithMultiLots() {
        val state = SellEntryFormState()
        state.buyerName = "Apex Grains"
        state.setParty(SellPartyKind.MERCHANT)
        state.setMode(BillMode.BILL_OF_SUPPLY)
        state.gstin = "23AAAAA0000A1Z5"
        state.stateCode = "23"

        state.lots[0].cropName = "चना"
        state.lots[0].bags = "15"
        state.lots[0].ratePerQuintal = "5200"

        state.addLot("सरसों")
        state.lots[1].bags = "25"
        state.lots[1].ratePerQuintal = "5600"

        val entry = state.toSellEntry(shopId = "shop-test")
        assertEquals(SellPartyKind.MERCHANT, entry.partyKind)
        assertEquals(BillMode.BILL_OF_SUPPLY, entry.billMode)
        assertEquals("23AAAAA0000A1Z5", entry.gstin)
        assertEquals(0L, entry.receivedPaisa, "Prapt Rashi must be 0")
        assertNotNull(entry.remarks, "Remarks must store JSON serialized multi-lots")

        // Test restore
        val restored = SellEntryFormState()
        restored.populateFrom(entry)
        assertEquals("Apex Grains", restored.buyerName)
        assertEquals(SellPartyKind.MERCHANT, restored.partyKind)
        assertEquals(BillMode.BILL_OF_SUPPLY, restored.billMode)
        assertEquals("23AAAAA0000A1Z5", restored.gstin)
        assertEquals(2, restored.lots.size)
        assertEquals("चना", restored.lots[0].cropName)
        assertEquals("15", restored.lots[0].bags)
        assertEquals("सरसों", restored.lots[1].cropName)
        assertEquals("25", restored.lots[1].bags)
    }

    @Test
    fun merchantTraderLabourCalculatedAndRoundsToWholeRupee() {
        val settings = TradeSettings(
            sellLabourPaisaPerQuintal = 500L // ₹5 per quintal
        )
        val state = SellEntryFormState(settings)
        state.buyerName = "Apex Grains"
        state.updatePhone("9876543210")
        state.village = "सीहोर"
        state.setParty(SellPartyKind.MERCHANT)
        state.commissionPercent = "1.0" // 1%

        // 10 bags x 50 kg + 21 kg = 521 kg = 5.21 quintals
        state.lots[0].cropName = "गेहूं"
        state.lots[0].bags = "10"
        state.lots[0].weightPerBagKg = "50"
        state.lots[0].extraWeightKg = "21"
        state.lots[0].ratePerQuintal = "2000"

        val preview = state.aggregatePreview()
        // Total weight = 521,000 grams = 5.21 qtl
        assertEquals(521_000L, preview.totalWeightGrams)
        // Gross = 5.21 * 2000 = 10,420 Rs = 1,042,000 paisa
        assertEquals(1_042_000L, preview.grossPaisa)
        // Arat 1% = 10,420 paisa
        assertEquals(10_420L, preview.commissionPaisa)
        // No Mandi Shulk on normal mode
        assertEquals(0L, preview.mandiShulkPaisa)
        // Tulai is same as labour: tulak = 0
        assertEquals(0L, preview.tulakPaisa)
        // Trader labour nominal = 5.21 * 5 = 26.05 Rs = 2,605 paisa
        // Raw total = 1,042,000 + 10,420 + 2,605 = 1,055,025 paisa
        // Rounded UP to next full rupee: 1,055,100 paisa
        assertEquals(1_055_100L, preview.totalReceivablePaisa)
        assertEquals(0L, preview.totalReceivablePaisa % 100L)
        // Labour absorbs rounding: 2,605 + (1,055,100 - 1,055,025) = 2,605 + 75 = 2,680 paisa
        assertEquals(2_680L, preview.labourPaisa)
        assertEquals(preview.grossPaisa + preview.commissionPaisa + preview.tulakPaisa + preview.mandiShulkPaisa + preview.labourPaisa, preview.totalReceivablePaisa)
    }

    @Test
    fun customerAlsoPaysPerQuintalLabour() {
        val settings = TradeSettings(
            sellLabourPaisaPerQuintal = 500L
        )
        val state = SellEntryFormState(settings)
        state.buyerName = "Retail Customer"
        state.updatePhone("9876543210")
        state.village = "सीहोर"
        state.setParty(SellPartyKind.CUSTOMER)
        state.lots[0].bags = "10"
        state.lots[0].weightPerBagKg = "50"
        state.lots[0].ratePerQuintal = "2000"

        val preview = state.aggregatePreview()
        // 5 qtl x Rs 5 = Rs 25 labour; rounding paise also go into labour
        assertEquals(true, preview.labourPaisa in 2_450L..2_550L)
        assertEquals(0L, preview.totalReceivablePaisa % 100L)
    }

    @Test
    fun savedSellKeepsExtraWeightAndLabourTotalAndReopensSame() {
        val settings = TradeSettings(sellLabourPaisaPerQuintal = 500L)
        val state = SellEntryFormState(settings)
        state.buyerName = "Retail Customer"
        state.updatePhone("9876543210")
        state.village = "सीहोर"
        state.setParty(SellPartyKind.CUSTOMER)
        state.lots[0].cropName = "गेहूं"
        state.lots[0].bags = "10"
        state.lots[0].weightPerBagKg = "50"
        state.lots[0].extraWeightKg = "21"
        state.lots[0].ratePerQuintal = "2000"

        val preview = state.aggregatePreview()
        val entry = state.toSellEntry(shopId = "shop-1")
        assertEquals(521_000L, entry.totalWeightGrams) // extra weight is billed and stored
        assertEquals(preview.totalReceivablePaisa, entry.totalReceivablePaisa) // labour is inside the saved total
        assertEquals(true, entry.remarks!!.contains("21000")) // extra weight kept per lot

        val reopened = SellEntryFormState(settings)
        reopened.populateFrom(entry)
        assertEquals(entry.totalReceivablePaisa, reopened.aggregatePreview().totalReceivablePaisa)
        assertEquals(521_000L, reopened.aggregatePreview().totalWeightGrams)
    }

    @Test
    fun customDecimalLabourPerQuintalRoundsReceivableToWholeRupee() {
        val state = SellEntryFormState() // no default settings
        state.buyerName = "Mohan Traders"
        state.village = "सीहोर"
        state.setParty(SellPartyKind.MERCHANT)
        state.commissionPercent = "1.5"
        state.labourPerQuintal = "5.50" // Decimal labour input

        // 10 bags x 50 kg + 15 kg extra = 515 kg = 5.15 qtl at ₹2,200/qtl
        state.lots[0].bags = "10"
        state.lots[0].weightPerBagKg = "50"
        state.lots[0].extraWeightKg = "15"
        state.lots[0].ratePerQuintal = "2200"

        val preview = state.aggregatePreview()
        assertEquals(515_000L, preview.totalWeightGrams)
        // Must be an exact whole rupee:
        assertEquals(0L, preview.totalReceivablePaisa % 100L)
        assertEquals(0L, preview.tulakPaisa, "Tulai is same as labour; tulak must be 0")
        // Labour component absorbs rounding:
        assertEquals(
            preview.totalReceivablePaisa,
            preview.grossPaisa + preview.commissionPaisa + preview.tulakPaisa + preview.mandiShulkPaisa + preview.labourPaisa
        )
    }

    @Test
    fun filterDecimalRateInputCapsAtTwoDecimalsAndSixIntegerDigits() {
        assertEquals("2500.75", filterDecimalRateInput("2500.75"))
        assertEquals("2500.5", filterDecimalRateInput("2500.5"))
        assertEquals("2500.", filterDecimalRateInput("2500."))
        assertEquals(".50", filterDecimalRateInput(".50"))
        assertEquals("2500.50", filterDecimalRateInput("2500.509"))
        assertEquals("2500.5", filterDecimalRateInput("2500..5"))
        assertEquals("123456.89", filterDecimalRateInput("1234567.89"))
        assertEquals("2500.75", filterDecimalRateInput("₹2,500.75abc"))
    }

    @Test
    fun billOfSupplyAllowsTwoDecimalRateAndRoundTripsAccurately() {
        val state = SellEntryFormState()
        state.buyerName = "Kisan Seeds Corp"
        state.updatePhone("9876543210")
        state.village = "सीहोर"
        state.setParty(SellPartyKind.MERCHANT)
        state.setMode(BillMode.BILL_OF_SUPPLY)
        state.gstin = "23AAAAA0000A1Z5"
        state.stateCode = "23"
        state.commissionPercent = "1.5"

        // 10 bags x 50 kg + 13 kg = 513 kg (5.13 Qtl) @ ₹2,500.75/qtl
        state.lots[0].bags = "10"
        state.lots[0].weightPerBagKg = "50"
        state.lots[0].extraWeightKg = "13"
        state.lots[0].ratePerQuintal = "2500.75"

        assertTrue(state.canSave(), "BOS must accept 2-decimal rate: ${state.validationReason()}")
        val preview = state.aggregatePreview()
        // Gross: (513_000 * 250_075 + 50_000) / 100_000 = 1_282_885 paisa (₹12,828.85)
        assertEquals(1_282_885L, preview.grossPaisa)
        // Commission 1.5%: (1_282_885 * 150 + 5_000) / 10_000 = 19_243 paisa
        assertEquals(19_243L, preview.commissionPaisa)
        // Mandi Shulk 1.5%: 19_243 paisa
        assertEquals(19_243L, preview.mandiShulkPaisa)
        // Exact 2-decimal total on BOS: 1_282_885 + 19_243 + 19_243 = 1_321_371 paisa
        assertEquals(1_321_371L, preview.totalReceivablePaisa)

        val entry = state.toSellEntry(shopId = "shop-bos")
        assertEquals(250_075L, entry.ratePaisaPerQuintal)
        assertEquals(1_282_885L, entry.grossPaisa)

        val restored = SellEntryFormState().apply { populateFrom(entry) }
        assertEquals("2500.75", restored.lots[0].ratePerQuintal)
        assertTrue(restored.canSave())

        // > 2 decimals rejected on BOS
        state.lots[0].ratePerQuintal = "2500.755"
        assertFalse(state.canSave())
        assertTrue(state.validationReason()?.contains("2 दशमलव") == true)

        // Switching to NORMAL also allows 2-decimal rate and rounds total up
        state.lots[0].ratePerQuintal = "2500.75"
        state.setMode(BillMode.NORMAL)
        assertTrue(state.canSave())
        assertEquals(0L, state.aggregatePreview().totalReceivablePaisa % 100L)
    }

    @Test
    fun totalReceivableMod100IsZeroAcrossSellModesInScope() {
        val settings = TradeSettings(
            buyerCommissionBps = 100L,
            customerCommissionBps = 100L,
            sellLabourPaisaPerQuintal = 500L
        )
        // 1. Normal Vyapari
        val normalVyapari = SellEntryFormState(settings).apply {
            buyerName = "Trader A"
            updatePhone("9876543210")
            village = "सीहोर"
            setParty(SellPartyKind.MERCHANT)
            setMode(BillMode.NORMAL)
            lots[0].bags = "5"
            lots[0].weightPerBagKg = "50.33"
            lots[0].ratePerQuintal = "2050.25"
        }
        assertTrue(normalVyapari.canSave())
        assertEquals(0L, normalVyapari.aggregatePreview().totalReceivablePaisa % 100L)

        // 2. Khaate
        val khaate = SellEntryFormState(settings).apply {
            isKhaate = true
            lots[0].bags = "5"
            lots[0].weightPerBagKg = "50.33"
            lots[0].ratePerQuintal = "2050.25"
        }
        assertTrue(khaate.canSave())
        assertEquals(0L, khaate.aggregatePreview().totalReceivablePaisa % 100L)

        // 3. Customer Normal
        val customerNormal = SellEntryFormState(settings).apply {
            buyerName = "Customer A"
            updatePhone("9876543210")
            village = "सीहोर"
            setParty(SellPartyKind.CUSTOMER)
            setMode(BillMode.NORMAL)
            lots[0].bags = "5"
            lots[0].weightPerBagKg = "50.33"
            lots[0].ratePerQuintal = "2050.25"
        }
        assertTrue(customerNormal.canSave())
        assertEquals(0L, customerNormal.aggregatePreview().totalReceivablePaisa % 100L)

        // 4. Customer Bill of Supply: no mandi shulk, full rupee rounded up
        val customerBos = SellEntryFormState(settings).apply {
            buyerName = "Customer B"
            updatePhone("9876543210")
            village = "सीहोर"
            setParty(SellPartyKind.CUSTOMER)
            setMode(BillMode.BILL_OF_SUPPLY)
            lots[0].bags = "5"
            lots[0].weightPerBagKg = "50.33"
            lots[0].ratePerQuintal = "2050.25"
        }
        assertTrue(customerBos.canSave())
        val bosPreview = customerBos.aggregatePreview()
        assertEquals(0L, bosPreview.mandiShulkPaisa)
        assertEquals(0L, bosPreview.totalReceivablePaisa % 100L)
    }

    @Test
    fun roundUpExample527762To5278WithMajoori1358() {
        // 264 kg (2.64 qtl) at Rs 1,993.94/qtl -> gross = 526,400? Let's pick exact values:
        // 2.64 qtl * Rs 1,994.10? Even simpler: 264_000g (2.64 qtl), rate = 200_000?
        // With 100_000g (1.00 qtl), rate = 5264.42 (526_442), arat 0%, labour Rs 13.20/qtl (1_320):
        // raw = 526_442 + 0 + 1_320 = 527_762 (Rs 5,277.62) -> rounds UP to 527_800 (Rs 5,278), majoori = 1_320 + 38 = 1_358 (Rs 13.58)
        val settings = TradeSettings(
            buyerCommissionBps = 0L,
            customerCommissionBps = 0L,
            sellLabourPaisaPerQuintal = 1_320L
        )
        val state = SellEntryFormState(settings).apply {
            buyerName = "Customer"
            updatePhone("9876543210")
            village = "सीहोर"
            setParty(SellPartyKind.CUSTOMER)
            lots[0].bags = "2"
            lots[0].weightPerBagKg = "50"
            lots[0].ratePerQuintal = "5264.42"
        }
        val preview = state.aggregatePreview()
        assertEquals(526_442L, preview.grossPaisa)
        assertEquals(527_800L, preview.totalReceivablePaisa)
        assertEquals(1_358L, preview.labourPaisa)
    }

    @Test
    fun advanceRejectsPaise() {
        val state = SellEntryFormState().apply {
            buyerName = "Trader"
            updatePhone("9876543210")
            village = "सीहोर"
            lots[0].bags = "1"
            lots[0].weightPerBagKg = "50"
            lots[0].ratePerQuintal = "2000"
            advanceReceived = "100.50"
        }
        assertFalse(state.canSave())
        assertTrue(state.validationReason()?.contains("पूरे रुपये") == true)

        state.advanceReceived = "100"
        assertTrue(state.canSave())
    }
}
