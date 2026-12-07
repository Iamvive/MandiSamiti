package com.appwork.mandisamiti.ui.sell

import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.math.SellSlipAmounts
import com.appwork.mandisamiti.domain.model.BillMode
import com.appwork.mandisamiti.domain.model.SellCropLot
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.domain.model.SellPartyKind
import com.appwork.mandisamiti.ui.slip.LOT_DETAIL_UNAVAILABLE
import com.appwork.mandisamiti.ui.slip.ReceiptHtmlRenderer
import com.appwork.mandisamiti.ui.slip.slipEquation
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SellTransactionReceiptTest {

    @Test
    fun kharchaIncludesMandiShulkOnlyWhenPresent() {
        val bos = SellSlipAmounts(commissionPaisa = 10_420L, mandiShulkPaisa = 15_630L, tulakPaisa = 521L, labourPaisa = 2_529L)
        assertEquals(29_100L - 521L, bos.kharchaPaisa)
        assertEquals("कुल खर्चा", bos.kharchaLabelHi)
        val normal = bos.copy(mandiShulkPaisa = 0L)
        assertEquals(12_949L, normal.kharchaPaisa)
        assertEquals("कुल खर्चा", normal.kharchaLabelHi)
    }

    @Test
    fun buildSellBillText_hidesZeroGoodsValueRow() {
        val base = aggregatedSell("")
        assertTrue(buildSellBillText(base, "Suresh Trader").contains("कुल असल राशि"), "Non-zero gross shows the row")
        assertFalse(buildSellBillText(base.copy(grossPaisa = 0L), "Suresh Trader").contains("कुल असल राशि"), "₹0 gross hides the row")
    }

    @Test
    fun buildSellBillText_showsAdvanceAndBalanceDueWhenReceived() {
        val base = aggregatedSell("")
        val entry = base.copy(receivedPaisa = 200_000L, balanceDuePaisa = base.totalReceivablePaisa - 200_000L)
        val text = buildSellBillText(entry, "Suresh Trader")
        assertTrue(text.contains("अग्रिम: -₹2,000"), "Must show advance")
        assertTrue(text.contains("बाकी देय: ${MandiMathEngine.formatRupees(entry.balanceDuePaisa)}"), "Must show balance due")
        assertFalse(buildSellBillText(base, "Suresh Trader").contains("बाकी देय"), "No advance, no balance line")
    }

    @Test
    fun buildSellBillText_includesSlipEquationAndCharges() {
        val entry = SellEntry(
            id = "sell-1",
            shopId = "shop-1",
            buyerId = "Suresh Trader",
            commodityId = "गेहूं",
            entryDate = 1731672000000L,
            billMode = BillMode.BILL_OF_SUPPLY,
            partyKind = SellPartyKind.MERCHANT,
            gstin = "23AAAAA0000A1Z5",
            bagsCount = 10,
            weightPerBagGrams = 50_000L,
            totalWeightGrams = 521_000L, // 10 x 50 + 21 kg extra
            ratePaisaPerQuintal = 200_000L, // Rs 2000
            aratBps = 100L, // 1%
            tulakPaisa = 521L,
            grossPaisa = 1_042_000L,
            aratPaisa = 10_420L,
            mandiShulkPaisa = 15_630L, // 1.5%
            totalReceivablePaisa = 1_071_100L, // rounded whole rupee with labour
            receivedPaisa = 0L,
            balanceDuePaisa = 1_071_100L,
            createdAt = 1731672000000L,
            updatedAt = 1731672000000L
        )

        val billText = buildSellBillText(entry, "Suresh Trader")
        assertFalse(billText.contains("जिंस:"), "Must NOT contain jinse line")
        assertFalse(billText.contains("गेहूं"), "Must NOT contain crop name")
        assertTrue(billText.contains("कुल वजन: 5.21 क्विंटल"), "Must contain total weight in 2 decimals")
        assertTrue(billText.contains("10 × 50 + 21 = 5.21 क्विंटल × ₹2,000"), "Must contain slip equation with extra weight")
        assertTrue(billText.contains("मंडी शुल्क (1.5%): +₹156.30"), "Must contain mandi tax")
        assertTrue(billText.contains("आढ़त: +₹104.20"), "Must contain arat")
        assertTrue(billText.contains("पल्लेदारी: +₹25.29"), "Must contain labour line")
        assertTrue(billText.contains("तुलाई: +₹5.21"), "Must contain tulak")
        assertTrue(billText.contains("कुल देय राशि: ₹10,711"), "Must contain total receivable")
    }

    @Test
    fun buildSellBillText_includesShopHeaderAndTaxDetails() {
        val entry = SellEntry(
            id = "sell-2",
            shopId = "shop-1",
            buyerId = "Ramesh Merchant",
            commodityId = "धान",
            entryDate = 1731672000000L,
            billMode = BillMode.BILL_OF_SUPPLY,
            partyKind = SellPartyKind.MERCHANT,
            bagsCount = 5,
            weightPerBagGrams = 50_000L,
            totalWeightGrams = 250_000L,
            ratePaisaPerQuintal = 180_000L,
            aratBps = 0L,
            tulakPaisa = 0L,
            grossPaisa = 450_000L,
            aratPaisa = 0L,
            mandiShulkPaisa = 0L,
            totalReceivablePaisa = 450_000L,
            receivedPaisa = 0L,
            balanceDuePaisa = 450_000L,
            createdAt = 1731672000000L,
            updatedAt = 1731672000000L
        )

        val billText = buildSellBillText(
            entry = entry,
            buyerName = "Ramesh Merchant",
            shopName = "कृष्णा ट्रेडर्स",
            mandiName = "मथुरा मंडी",
            shopAddress = "दुकान नं. 15",
            shopGstin = "09ABCDE1234F1Z5",
            shopLicenceNo = "LIC-999"
        )
        assertTrue(billText.contains("विक्रेता: कृष्णा ट्रेडर्स, मथुरा मंडी, दुकान नं. 15"))
        assertTrue(billText.contains("विक्रेता GSTIN: 09ABCDE1234F1Z5"))
        assertTrue(billText.contains("विक्रेता लाइसेंस: LIC-999"))
    }

    @Test
    fun multiLotRemarksAreItemizedOnShareAndPrint() {
        val lot1 = SellCropLot.create(
            cropName = "गेहूं",
            bags = 10,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            ratePaisaPerQuintal = 200_000L,
            id = "lot-1",
        )
        val lot2 = SellCropLot.create(
            cropName = "धान",
            bags = 8,
            weightPerBagGrams = 40_000L,
            extraWeightGrams = 2_000L,
            ratePaisaPerQuintal = 300_000L,
            id = "lot-2",
        )
        val remarks = "गाँव: राया | DATA: ${Json.encodeToString(listOf(lot1, lot2))}"
        val gross = lot1.grossPaisa + lot2.grossPaisa
        val entry = aggregatedSell(remarks, gross)
        val eq1 = slipEquation(lot1.bags, lot1.weightPerBagGrams, lot1.totalWeightGrams, lot1.ratePaisaPerQuintal)
        val eq2 = slipEquation(lot2.bags, lot2.weightPerBagGrams, lot2.totalWeightGrams, lot2.ratePaisaPerQuintal)
        val collapsed = slipEquation(entry.bagsCount, entry.weightPerBagGrams, entry.totalWeightGrams, entry.ratePaisaPerQuintal)

        assertEquals(listOf(lot1, lot2), extractSellLots(remarks, gross))

        val text = buildSellBillText(entry, "सुरेश ट्रेडर्स")
        assertTrue(text.contains("1. $eq1"), text)
        assertTrue(text.contains("2. $eq2"), text)
        assertFalse(text.contains(collapsed), "Must not collapse the lots into one line")
        assertFalse(text.contains("गेहूं"))
        assertFalse(text.contains("धान"))
        assertFalse(text.contains("DATA:"))

        val html = sellReceiptPrintHtml(
            entry = entry,
            buyerName = "सुरेश ट्रेडर्स",
            shopName = "कृष्णा ट्रेडर्स",
            mandiName = "मथुरा",
            shopAddress = null,
            shopGstin = null,
            shopLicenceNo = null,
            shopPhone = "9876500011",
            partyPhone = "9988776655",
        )
        assertTrue(html.contains(eq1), html)
        assertTrue(html.contains(eq2), html)
        assertFalse(html.contains(collapsed))
        assertFalse(html.contains("गेहूं"))
        assertTrue(html.contains("मो.: 9876500011"), "Printed sell bill must include the shop mobile")
        assertTrue(html.contains("9988776655"))
    }

    @Test
    fun legacyRemarksWithoutLotDataStayOneLine() {
        val entry = aggregatedSell("पुराना नोट, बिना लॉट")
        val text = buildSellBillText(entry, "सुरेश ट्रेडर्स")
        val line = slipEquation(entry.bagsCount, entry.weightPerBagGrams, entry.totalWeightGrams, entry.ratePaisaPerQuintal)
        assertTrue(text.contains(line))
        assertFalse(text.contains("1. "))
        assertEquals(emptyList(), extractSellLots(entry.remarks, entry.grossPaisa))

        val broken = aggregatedSell("गाँव: राया | DATA: [not-json")
        val brokenText = buildSellBillText(broken, "सुरेश ट्रेडर्स")
        assertTrue(brokenText.contains(slipEquation(broken.bagsCount, broken.weightPerBagGrams, broken.totalWeightGrams, broken.ratePaisaPerQuintal)))
        assertFalse(brokenText.contains("1. "))

        val rawLot = SellCropLot.create("गेहूं", 4, 50_000L, 0L, 100_000L, id = "raw")
        val raw = Json.encodeToString(listOf(rawLot))
        val fromRaw = extractSellLots(raw, rawLot.grossPaisa)
        assertEquals(listOf(rawLot), fromRaw)

        val mismatched = aggregatedSell(raw, rawLot.grossPaisa + 100L)
        val mismatchedText = buildSellBillText(mismatched, "सुरेश ट्रेडर्स")
        val lotLine = slipEquation(rawLot.bags, rawLot.weightPerBagGrams, rawLot.totalWeightGrams, rawLot.ratePaisaPerQuintal)
        assertFalse(mismatchedText.contains(lotLine))
        assertTrue(mismatchedText.contains(slipEquation(mismatched.bagsCount, mismatched.weightPerBagGrams, mismatched.totalWeightGrams, mismatched.ratePaisaPerQuintal)))
        assertTrue(mismatchedText.lineSequence().any { it == LOT_DETAIL_UNAVAILABLE })
        assertEquals(emptyList(), extractSellLots(mismatched.remarks, mismatched.grossPaisa))
    }

    private fun aggregatedSell(remarks: String, grossPaisa: Long = 990_000L) = SellEntry(
        id = "sell-lots",
        shopId = "shop-1",
        buyerId = "buyer-1",
        commodityId = "विविध जिंस",
        entryDate = 1731672000000L,
        billMode = BillMode.NORMAL,
        partyKind = SellPartyKind.MERCHANT,
        bagsCount = 99,
        weightPerBagGrams = 10_000L,
        totalWeightGrams = 990_000L,
        ratePaisaPerQuintal = 100_000L,
        aratBps = 0L,
        tulakPaisa = 0L,
        grossPaisa = grossPaisa,
        aratPaisa = 0L,
        mandiShulkPaisa = 0L,
        totalReceivablePaisa = grossPaisa,
        receivedPaisa = 0L,
        balanceDuePaisa = grossPaisa,
        remarks = remarks,
        createdAt = 1731672000000L,
        updatedAt = 1731672000000L,
    )

    @Test
    fun billOfSupplyDecimalRateRendersWithTwoDecimalsInTextAndHtml() {
        val lot = SellCropLot.create(
            cropName = "गेहूं",
            bags = 10,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            ratePaisaPerQuintal = 250_050L, // ₹2,500.50
            id = "lot-bos-dec",
        )
        val entry = SellEntry(
            id = "sell-bos-dec",
            shopId = "shop-1",
            buyerId = "Kisan Seeds Corp",
            commodityId = "गेहूं",
            entryDate = 1731672000000L,
            billMode = BillMode.BILL_OF_SUPPLY,
            partyKind = SellPartyKind.MERCHANT,
            gstin = "23AAAAA0000A1Z5",
            bagsCount = 10,
            weightPerBagGrams = 50_000L,
            totalWeightGrams = 500_000L,
            ratePaisaPerQuintal = 250_050L,
            aratBps = 150L,
            tulakPaisa = 0L,
            grossPaisa = lot.grossPaisa, // 1_250_250L (₹12,502.50)
            aratPaisa = 18_754L,
            mandiShulkPaisa = 18_754L,
            totalReceivablePaisa = lot.grossPaisa + 18_754L + 18_754L,
            receivedPaisa = 0L,
            balanceDuePaisa = lot.grossPaisa + 18_754L + 18_754L,
            remarks = "DATA: ${Json.encodeToString(listOf(lot))}",
            createdAt = 1731672000000L,
            updatedAt = 1731672000000L,
        )

        val billText = buildSellBillText(entry, "Kisan Seeds Corp")
        assertTrue(billText.contains("कुल वजन: 5.00 क्विंटल"), billText)
        assertTrue(billText.contains("10 × 50 + 0 = 5.00 क्विंटल × ₹2,500.50"), billText)

        val html = sellReceiptPrintHtml(
            entry = entry,
            buyerName = "Kisan Seeds Corp",
            shopName = "श्री गणेश आढ़त",
            mandiName = "सीहोर मंडी",
            shopAddress = null,
            shopGstin = null,
            shopLicenceNo = null,
            shopPhone = null,
            partyPhone = null,
        )
        assertTrue(html.contains("10 × 50 + 0 = 5.00 क्विंटल × ₹2,500.50"), html)
    }

    @Test
    fun customerNormalBillShowsOnlyTotalKharchaWhileBosShowsBreakdown() {
        val customer = SellEntry(
            id = "sell-cust",
            shopId = "shop-1",
            buyerId = "Ramesh",
            commodityId = "गेहूं",
            entryDate = 1731672000000L,
            billMode = BillMode.NORMAL,
            partyKind = SellPartyKind.CUSTOMER,
            bagsCount = 10,
            weightPerBagGrams = 50_000L,
            totalWeightGrams = 500_000L,
            ratePaisaPerQuintal = 200_000L,
            aratBps = 100L,
            tulakPaisa = 0L,
            grossPaisa = 1_000_000L,
            aratPaisa = 10_000L,
            mandiShulkPaisa = 0L,
            totalReceivablePaisa = 1_012_500L, // gross + 10_000 arat + 2_500 labour
            receivedPaisa = 0L,
            balanceDuePaisa = 1_012_500L,
            createdAt = 1731672000000L,
            updatedAt = 1731672000000L,
        )
        val custText = buildSellBillText(customer, "Ramesh")
        // Customer share and print hide the kharcha breakup; the in-app parchi still shows it.
        assertFalse(custText.contains("आढ़त:"), custText)
        assertFalse(custText.contains("पल्लेदारी:"), custText)
        assertTrue(custText.contains("कुल खर्चा: +₹125"), custText)

        val custHtml = sellReceiptPrintHtml(customer, "Ramesh", "Shop", "Mandi", null, null, null, null, null)
        assertFalse(custHtml.contains("<td>आढ़त:</td>"), custHtml)
        assertFalse(custHtml.contains("<td>पल्लेदारी:</td>"), custHtml)
        assertTrue(custHtml.contains("<td>कुल खर्चा:</td>"), custHtml)

        val bos = customer.copy(
            id = "sell-bos",
            billMode = BillMode.BILL_OF_SUPPLY,
            partyKind = SellPartyKind.MERCHANT,
            mandiShulkPaisa = 15_000L,
            totalReceivablePaisa = 1_027_500L,
            balanceDuePaisa = 1_027_500L,
        )
        val bosText = buildSellBillText(bos, "Trader")
        assertTrue(bosText.contains("मंडी शुल्क (1.5%): +₹150"), bosText)
        assertTrue(bosText.contains("आढ़त: +₹100"), bosText)
        assertTrue(bosText.contains("पल्लेदारी: +₹25"), bosText)
        assertTrue(bosText.contains("कुल खर्चा: +₹275"), bosText)
        assertTrue(bosText.indexOf("मंडी शुल्क (1.5%)") < bosText.indexOf("आढ़त"))
        assertTrue(bosText.indexOf("आढ़त") < bosText.indexOf("पल्लेदारी"))
        assertTrue(bosText.indexOf("पल्लेदारी") < bosText.indexOf("कुल खर्चा"))

        val bosHtml = sellReceiptPrintHtml(bos, "Trader", "Shop", "Mandi", null, null, null, null, null)
        assertTrue(bosHtml.contains("<td>मंडी शुल्क (1.5%):</td>"), bosHtml)
        assertTrue(bosHtml.contains("<td>आढ़त:</td>"), bosHtml)
        assertTrue(bosHtml.contains("<td>पल्लेदारी:</td>"), bosHtml)
        assertTrue(bosHtml.contains("<td>कुल खर्चा:</td>"), bosHtml)
        assertFalse(bosHtml.contains("तुलाई:"), "Zero tulai row must be hidden")
    }

    @Test
    fun buildSellBillText_multiLotShowsCropsTotalAndSingleLotShowsGoodsValue() {
        val lot1 = SellCropLot.create(
            cropName = "गेहूं",
            bags = 10,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            ratePaisaPerQuintal = 200_000L,
            id = "lot-a",
        )
        val lot2 = SellCropLot.create(
            cropName = "धान",
            bags = 5,
            weightPerBagGrams = 40_000L,
            extraWeightGrams = 0L,
            ratePaisaPerQuintal = 300_000L,
            id = "lot-b",
        )

        val multiGross = lot1.grossPaisa + lot2.grossPaisa
        val multiEntry = aggregatedSell("DATA: ${Json.encodeToString(listOf(lot1, lot2))}", multiGross)
        val multiText = buildSellBillText(multiEntry, "सुरेश ट्रेडर्स")
        assertTrue(
            multiText.contains("कुल फसल: ₹${MandiMathEngine.paisaToRupeesString(multiGross)}"),
            multiText
        )
        assertFalse(multiText.contains("कुल असल राशि"), multiText)

        val singleEntry = aggregatedSell("DATA: ${Json.encodeToString(listOf(lot1))}", lot1.grossPaisa)
        val singleText = buildSellBillText(singleEntry, "सुरेश ट्रेडर्स")
        assertTrue(
            singleText.contains("कुल असल राशि: ₹${MandiMathEngine.paisaToRupeesString(lot1.grossPaisa)}"),
            singleText
        )
        assertFalse(singleText.contains("कुल फसल"), singleText)
    }
}
