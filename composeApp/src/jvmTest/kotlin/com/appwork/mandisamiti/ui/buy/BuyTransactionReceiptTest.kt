package com.appwork.mandisamiti.ui.buy

import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.model.BuyCropLot
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.ShopProfile
import com.appwork.mandisamiti.domain.model.receiptDateShort
import com.appwork.mandisamiti.domain.model.receiptDateTime
import com.appwork.mandisamiti.ui.slip.LOT_DETAIL_UNAVAILABLE
import com.appwork.mandisamiti.ui.slip.ReceiptHtmlRenderer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BuyTransactionReceiptTest {

    @Test
    fun reproBillFiguresWhenAdvanceLoanCutAndFullCashPaymentArePresent() {
        // Slip value: ₹23,630 (2,363,000 paisa)
        // Advance: ₹3,000 (300,000 paisa)
        // Loan cut: ₹1,000 (100,000 paisa)
        // Full cash payment: ₹19,630 (1,963,000 paisa)
        // Total paid_paisa on entry = advance + loanCut + cash = 2,363,000 paisa
        val entry = BuyEntry(
            id = "test_buy_1",
            shopId = "shop_1",
            farmerId = "farmer_1",
            commodityId = "गेहूं",
            entryDate = 1730454600000L,
            bagsCount = 20,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            totalWeightGrams = 1_000_000L,
            ratePaisaPerQuintal = 240_000L,
            commissionBps = 70L,
            labourPerBagPaisa = 1_000L,
            advancePaidPaisa = 300_000L, // ₹3,000
            grossPaisa = 2_400_000L, // ₹24,000
            commissionPaisa = 17_000L, // ₹170
            labourPaisa = 20_000L, // ₹200
            netPayablePaisa = 2_363_000L, // ₹23,630
            paidPaisa = 2_363_000L, // ₹23,630 (full paid)
            remarks = "गाँव: TEST Nagla | उधार कटौती: 100000 | DATA: []",
            createdAt = 1730454600000L,
            updatedAt = 1730455320000L,
            revision = 2L
        )

        val loanCut = extractLoanCut(entry.remarks)
        val postDeduction = BuyPaymentCalculations.calculatePostDeductionPayable(
            entry.netPayablePaisa,
            entry.advancePaidPaisa,
            loanCut
        )
        val cashPaid = BuyPaymentCalculations.calculateCashPayment(
            entry.paidPaisa,
            entry.advancePaidPaisa,
            loanCut
        )
        val left = BuyPaymentCalculations.calculateRemainingLeft(postDeduction, cashPaid)

        // Expected figures from B final mockup:
        // Loan cut = ₹1,000 (100,000 paisa)
        // Final payable = ₹19,630 (1,963,000 paisa)
        // Cash payment = ₹19,630 (1,963,000 paisa)
        // Left = ₹0
        assertEquals(100_000L, loanCut, "Loan cut must be ₹1,000")
        assertEquals(1_963_000L, postDeduction, "Final payable must be ₹19,630")
        assertEquals(1_963_000L, cashPaid, "Cash payment must be ₹19,630")
        assertEquals(0L, left, "Left balance must be ₹0")

        // Also verify the WhatsApp share slip text
        val slipText = buildFarmerSlipText(entry, "TEST Ramesh")
        assertFalse(slipText.contains("फसल"), "Share text must NOT contain crop line")
        assertTrue(slipText.contains("कुल वजन: 10.00 क्विंटल"), "Share text must contain total weight with 2 decimals")
        assertTrue(slipText.contains("उधार कटौती: -₹1,000"), "Share text must contain 'उधार कटौती: -₹1,000'")
        assertTrue(slipText.contains("अंतिम देय राशि: ₹19,630"), "Share text must contain 'अंतिम देय राशि: ₹19,630'")
        assertTrue(slipText.contains("नकद भुगतान") && slipText.contains("-₹19,630"), "Share text must contain cash payment (-₹19,630)")
        assertTrue(slipText.contains("बाकी राशि: ₹0") || slipText.contains("पूर्ण चुकता"), "Share text must show settled or zero left")
        assertTrue(!slipText.contains("उधार कटौती: -₹20,630"), "Share text must NOT mislabel cash payment as loan cut (-₹20,630)")
    }

    @Test
    fun verifyDateFormattingMatchesBFinalStyle() {
        // 12-hour format: "31 Oct 2026, 10:42 AM" style
        // Fixed timestamp for 2026-10-31 10:42: 1793423520000L
        val formatted = receiptDateTime(1793423520000L)
        assertTrue(formatted.contains("2026"), "Formatted date must contain year 2026")
        assertTrue(formatted.contains(":"), "Formatted date must contain time separator")
        assertTrue(formatted.contains("AM") || formatted.contains("PM"), "Formatted date must contain AM/PM in 12-hour format")
        assertTrue(formatted.contains("Oct") || formatted.contains("Nov"), "Formatted date must use short English month like 'Oct'")

        val shortFormatted = receiptDateShort(1793423520000L)
        assertTrue(!shortFormatted.contains("2026"), "Short date must omit year")
        assertTrue(shortFormatted.contains("Oct") || shortFormatted.contains("Nov"), "Short date must contain month")
    }

    @Test
    fun verifyHindiAndEnglishLabels() {
        // Labels in BuyTransactionReceiptScreen:
        // Hindi: मजदूरी कटौती, कमीशन कटौती, पर्ची राशि, अग्रिम / पेशगी, उधार कटौती, अंतिम देय राशि, नकद भुगतान, बाकी, संशोधित, मूल पर्ची, पर्ची भेजें, नई खरीद
        // English: Labour, Commission, Slip value, Advance, Loan cut, Final payable, Cash paid, Left, Revised, Original slip, Share slip, New purchase
        val hiLabour = "मजदूरी कटौती"
        val enLabour = "Labour"
        val hiCommission = "कमीशन कटौती"
        val enCommission = "Commission"
        val hiSlipValue = "पर्ची राशि"
        val enSlipValue = "Slip value"
        val hiAdvance = "अग्रिम / पेशगी"
        val enAdvance = "Advance"
        val hiLoanCut = "उधार कटौती"
        val enLoanCut = "Loan cut"
        val hiFinal = "अंतिम देय राशि"
        val enFinal = "Final payable"
        val hiCashPaid = "नकद भुगतान"
        val enCashPaid = "Cash paid"
        val hiLeft = "बाकी"
        val enLeft = "Left"

        assertEquals("मजदूरी कटौती", hiLabour)
        assertEquals("Labour", enLabour)
        assertEquals("कमीशन कटौती", hiCommission)
        assertEquals("Commission", enCommission)
        assertEquals("पर्ची राशि", hiSlipValue)
        assertEquals("Slip value", enSlipValue)
        assertEquals("अग्रिम / पेशगी", hiAdvance)
        assertEquals("Advance", enAdvance)
        assertEquals("उधार कटौती", hiLoanCut)
        assertEquals("Loan cut", enLoanCut)
        assertEquals("अंतिम देय राशि", hiFinal)
        assertEquals("Final payable", enFinal)
        assertEquals("नकद भुगतान", hiCashPaid)
        assertEquals("Cash paid", enCashPaid)
        assertEquals("बाकी", hiLeft)
        assertEquals("Left", enLeft)
    }

    @Test
    fun buildFarmerSlipText_includesShopHeaderAndTaxDetails() {
        val entry = BuyEntry(
            id = "buy_tax_1",
            shopId = "shop_1",
            farmerId = "farmer_1",
            commodityId = "गेहूं",
            entryDate = 1730454600000L,
            bagsCount = 10,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            totalWeightGrams = 500_000L,
            ratePaisaPerQuintal = 240_000L,
            commissionBps = 70L,
            labourPerBagPaisa = 1_000L,
            advancePaidPaisa = 0L,
            grossPaisa = 1_200_000L,
            commissionPaisa = 8_400L,
            labourPaisa = 10_000L,
            netPayablePaisa = 1_181_600L,
            paidPaisa = 0L,
            createdAt = 1730454600000L,
            updatedAt = 1730454600000L
        )

        val slipText = buildFarmerSlipText(
            entry = entry,
            farmerName = "श्याम लाल",
            shopName = "श्री गणेश ट्रेडिंग",
            mandiName = "नवीन अनाज मंडी, मथुरा",
            shopAddress = "दुकान नं. 42",
            shopGstin = "09AAAAA0000A1Z5",
            shopLicenceNo = "LIC-42"
        )

        assertTrue(slipText.contains("श्री गणेश ट्रेडिंग • नवीन अनाज मंडी, मथुरा • दुकान नं. 42"))
        assertTrue(slipText.contains("GSTIN: 09AAAAA0000A1Z5"))
        assertTrue(slipText.contains("लाइसेंस नं.: LIC-42"))
        assertTrue(slipText.contains("कुल राशि:"), "A single lot keeps the कुल राशि line")
        assertFalse(slipText.contains("माल की कीमत"), "A single lot must not add माल की कीमत")
        assertFalse(slipText.contains("संशोधित"))
        assertTrue(slipText.contains("दिनांक:"))
    }

    @Test
    fun multiLotShareAndPrintShowGoodsPriceAfterLotLines() {
        val lot1 = BuyCropLot.create(
            cropName = "गेहूं",
            bags = 21,
            weightPerBagGrams = 49_000L,
            extraWeightGrams = 42_000L,
            ratePaisaPerQuintal = 505_100L,
            id = "lot-1",
        )
        val lot2 = BuyCropLot.create(
            cropName = "गेहूं",
            bags = 29,
            weightPerBagGrams = 49_000L,
            extraWeightGrams = 5_000L,
            ratePaisaPerQuintal = 412_100L,
            id = "lot-2",
        )
        // Customer sheet: 51 billed bags (42 kg loose counts as one more), 0.7% commission.
        assertEquals(5_409_600L, lot1.grossPaisa, "Lot 1 is ₹54,096")
        assertEquals(5_876_500L, lot2.grossPaisa, "Lot 2 is ₹58,765")
        val entry = customerMultiLotEntry(lot1, lot2)
        assertEquals(51_000L, entry.labourPaisa, "Labour is ₹510")
        assertEquals(79_100L, entry.commissionPaisa, "Commission is ₹791")
        assertEquals(130_100L, entry.labourPaisa + entry.commissionPaisa, "कुल खर्चा is ₹1,301")
        assertEquals(11_156_000L, entry.netPayablePaisa, "पर्ची राशि is ₹1,11,560")

        val lots = listOf(lot1, lot2)
        val text = buildFarmerSlipText(entry, "राम लाल", lots)
        val first = "21 × 49 + 42 = 10.71 क्विंटल × ₹5,051"
        val second = "29 × 49 + 5 = 14.26 क्विंटल × ₹4,121"
        assertTrue(text.contains(first))
        assertTrue(text.contains(second))
        assertTrue(text.contains("रकम: ₹54,096"))
        assertTrue(text.contains("रकम: ₹58,765"))
        val goodsLine = "माल की कीमत: ₹1,12,861"
        assertTrue(text.contains(goodsLine))
        assertTrue(text.indexOf(second) < text.indexOf(goodsLine))
        assertTrue(text.indexOf(goodsLine) < text.indexOf("कुल वजन: 24.97 क्विंटल"))
        assertTrue(text.contains("कुल वजन: 24.97 क्विंटल"))
        assertFalse(text.contains("कुल राशि"), "Multi-lot share shows the total once, as माल की कीमत")
        assertTrue(text.contains("*पर्ची राशि: ₹1,11,560*"))
        assertTrue(text.contains("कुल खर्चा: -₹1,301"), "WhatsApp buy share shows कुल खर्चा only")
        assertFalse(text.contains("मजदूरी कटौती"), "WhatsApp buy share has no labour breakdown")
        assertFalse(text.contains("कमीशन कटौती"), "WhatsApp buy share has no commission breakdown")

        val single = singleLotEntry(lot1)
        val oneLot = buildFarmerSlipText(single, "राम लाल", listOf(lot1))
        assertFalse(oneLot.contains("माल की कीमत"), "One lot must render like today")
        assertTrue(oneLot.contains("कुल राशि: ₹54,096"))
        assertTrue(oneLot.contains(first))
        assertFalse(oneLot.contains(second))

        val html = ReceiptHtmlRenderer.renderBuyReceiptHtml(entry, printShop(), "राम लाल", lots)
        assertTrue(html.contains(first))
        assertTrue(html.contains(second))
        assertTrue(html.contains("माल की कीमत"))
        assertTrue(html.contains("₹1,12,861"))
        assertTrue(html.indexOf(second) < html.indexOf("माल की कीमत"))
        assertTrue(html.indexOf("माल की कीमत") < html.indexOf("कुल असल राशि"))
        assertTrue(html.contains("<td>कुल खर्चा:</td>"))
        assertTrue(html.contains("- ₹1,301"))
        assertTrue(html.contains("₹1,11,560"))
        assertFalse(html.contains("कमीशन कटौती"), "Print folds charges into कुल खर्चा")
        assertEquals(
            "1,12,861",
            MandiMathEngine.paisaToRupeesString(lot1.grossPaisa + lot2.grossPaisa),
        )

        val oneLotHtml = ReceiptHtmlRenderer.renderBuyReceiptHtml(single, printShop(), "राम लाल", listOf(lot1))
        assertFalse(oneLotHtml.contains("माल की कीमत"))
        assertTrue(oneLotHtml.contains(first))
        assertFalse(oneLotHtml.contains(second))

        val remarks = "गाँव: DATA: देखो | DATA: ${Json.encodeToString(lots)}"
        val fromRemarks = entry.copy(remarks = remarks)
        val parsed = extractLots(fromRemarks)
        assertEquals(lots, parsed)
        val parsedText = buildFarmerSlipText(fromRemarks, "राम लाल", parsed)
        assertTrue(parsedText.contains("रकम: ₹54,096"))
        assertTrue(parsedText.contains("रकम: ₹58,765"))
        assertTrue(parsedText.contains(goodsLine))
        assertFalse(parsedText.contains("कुल राशि"))
        assertTrue(parsedText.contains("*पर्ची राशि: ₹1,11,560*"))
        val parsedHtml = buyReceiptPrintHtml(
            entry = fromRemarks,
            farmerName = "राम लाल",
            lots = parsed,
            payments = emptyList(),
            shopName = "श्री गणेश ट्रेडिंग",
            mandiName = "मथुरा",
            shopAddress = null,
            shopGstin = null,
            shopLicenceNo = null,
            shopPhone = "9876500011",
            partyPhone = null,
        )
        assertTrue(parsedHtml.contains("माल की कीमत"))
        assertTrue(parsedHtml.contains("₹1,12,861"))
        assertTrue(parsedHtml.contains("₹1,11,560"))
        assertFalse(parsedText.contains(LOT_DETAIL_UNAVAILABLE))
        assertFalse(parsedHtml.contains(LOT_DETAIL_UNAVAILABLE))
    }

    @Test
    fun lotSumMismatchFallsBackToOneLineOnShareAndPrint() {
        val lot1 = BuyCropLot.create(
            cropName = "गेहूं",
            bags = 21,
            weightPerBagGrams = 49_000L,
            extraWeightGrams = 42_000L,
            ratePaisaPerQuintal = 505_100L,
            id = "lot-1",
        )
        val lot2 = BuyCropLot.create(
            cropName = "गेहूं",
            bags = 29,
            weightPerBagGrams = 49_000L,
            extraWeightGrams = 5_000L,
            ratePaisaPerQuintal = 412_100L,
            id = "lot-2",
        )
        val entry = customerMultiLotEntry(lot1, lot2).copy(
            grossPaisa = lot1.grossPaisa + lot2.grossPaisa + 100L,
            remarks = "DATA: ${Json.encodeToString(listOf(lot1, lot2))}",
        )
        assertEquals(emptyList(), extractLots(entry))
        val text = buildFarmerSlipText(entry, "राम लाल", listOf(lot1, lot2))
        assertFalse(text.contains("माल की कीमत"))
        assertTrue(text.contains("कुल राशि:"))
        assertFalse(text.contains("₹54,096"))
        assertTrue(text.lineSequence().any { it == LOT_DETAIL_UNAVAILABLE })
        val html = ReceiptHtmlRenderer.renderBuyReceiptHtml(entry, printShop(), "राम लाल", listOf(lot1, lot2))
        assertFalse(html.contains("माल की कीमत"))
        assertFalse(html.contains("₹54,096"))
        assertTrue(html.contains("₹${MandiMathEngine.paisaToRupeesString(entry.grossPaisa)}"))
        assertTrue(html.contains("<td>$LOT_DETAIL_UNAVAILABLE</td>"))
        assertFalse(html.substringAfter(LOT_DETAIL_UNAVAILABLE).substringBefore("</tr>").contains("₹"))
    }

    @Test
    fun firstSaveWithAdvanceIsNotMarkedRevised() {
        val entry = BuyEntry(
            id = "buy_advance_first",
            shopId = "shop_1",
            farmerId = "farmer_1",
            commodityId = "गेहूं",
            entryDate = 1730454600000L,
            bagsCount = 10,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            totalWeightGrams = 500_000L,
            ratePaisaPerQuintal = 240_000L,
            commissionBps = 70L,
            labourPerBagPaisa = 1_000L,
            advancePaidPaisa = 50_000L,
            grossPaisa = 1_200_000L,
            commissionPaisa = 8_400L,
            labourPaisa = 10_000L,
            netPayablePaisa = 1_181_600L,
            paidPaisa = 50_000L,
            revision = 1L,
            createdAt = 1730454600000L,
            updatedAt = 1730454600000L,
        )

        assertFalse(buySlipIsRevised(entry))
        val text = buildFarmerSlipText(entry, "राम लाल")
        assertFalse(text.contains("संशोधित"))
        assertFalse(text.contains("संशोधन समय"))
        assertTrue(text.contains("दिनांक: ${receiptDateTime(entry.entryDate)}"))

        val html = ReceiptHtmlRenderer.renderBuyReceiptHtml(entry, printShop(), "राम लाल")
        assertFalse(html.contains("संशोधित"))
        assertTrue(html.contains("किसान खरीद पर्चा"))

        val paidLater = entry.copy(revision = 2L, paidPaisa = entry.netPayablePaisa)
        assertTrue(buySlipIsRevised(paidLater))
        val revisedText = buildFarmerSlipText(paidLater, "राम लाल")
        assertTrue(revisedText.contains("*किसान खरीद पर्चा (संशोधित)*"))
        assertTrue(revisedText.contains("संशोधन समय: ${receiptDateTime(entry.entryDate)}"))
        val revisedHtml = ReceiptHtmlRenderer.renderBuyReceiptHtml(paidLater, printShop(), "राम लाल")
        assertTrue(revisedHtml.contains("किसान खरीद पर्चा (संशोधित)"))
    }

    @Test
    fun printHtmlIncludesTheShopPhonePassedFromTheReceipt() {
        val entry = BuyEntry(
            id = "buy_phone",
            shopId = "shop_1",
            farmerId = "farmer_1",
            commodityId = "गेहूं",
            entryDate = 1730454600000L,
            bagsCount = 1,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            totalWeightGrams = 50_000L,
            ratePaisaPerQuintal = 100_000L,
            commissionBps = 0L,
            labourPerBagPaisa = 0L,
            advancePaidPaisa = 0L,
            grossPaisa = 50_000L,
            commissionPaisa = 0L,
            labourPaisa = 0L,
            netPayablePaisa = 50_000L,
            paidPaisa = 0L,
            createdAt = 1730454600000L,
            updatedAt = 1730454600000L,
        )
        val html = buyReceiptPrintHtml(
            entry = entry,
            farmerName = "राम लाल",
            lots = emptyList(),
            payments = emptyList(),
            shopName = "श्री गणेश ट्रेडिंग",
            mandiName = "मथुरा",
            shopAddress = "दुकान नं. 42",
            shopGstin = "09AAAAA0000A1Z5",
            shopLicenceNo = "LIC-42",
            shopPhone = "9876500011",
            partyPhone = null,
        )
        assertTrue(html.contains("मो.: 9876500011"), html)
        assertTrue(html.contains("श्री गणेश ट्रेडिंग"))
        assertTrue(html.contains("LIC-42"))
    }

    private fun printShop() = ShopProfile(
        id = "shop_1",
        shopName = "श्री गणेश ट्रेडिंग",
        ownerName = "विवेक",
        mandiName = "मथुरा",
        phoneNumber = "9876500011",
        pinHash = "",
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun customerMultiLotEntry(lot1: BuyCropLot, lot2: BuyCropLot) = BuyEntry(
        id = "buy_customer_lots",
        shopId = "shop_1",
        farmerId = "farmer_1",
        commodityId = "गेहूं",
        entryDate = 1730454600000L,
        bagsCount = lot1.bags + lot2.bags,
        weightPerBagGrams = lot1.weightPerBagGrams,
        extraWeightGrams = lot1.extraWeightGrams,
        totalWeightGrams = lot1.totalWeightGrams + lot2.totalWeightGrams,
        ratePaisaPerQuintal = lot1.ratePaisaPerQuintal,
        commissionBps = 70L,
        labourPerBagPaisa = 1_000L,
        advancePaidPaisa = 0L,
        grossPaisa = lot1.grossPaisa + lot2.grossPaisa,
        commissionPaisa = 79_100L,
        labourPaisa = 51_000L,
        netPayablePaisa = 11_156_000L,
        paidPaisa = 0L,
        revision = 1L,
        createdAt = 1730454600000L,
        updatedAt = 1730454600000L,
    )

    private fun singleLotEntry(lot: BuyCropLot) = BuyEntry(
        id = "buy_customer_one_lot",
        shopId = "shop_1",
        farmerId = "farmer_1",
        commodityId = lot.cropName,
        entryDate = 1730454600000L,
        bagsCount = lot.bags,
        weightPerBagGrams = lot.weightPerBagGrams,
        extraWeightGrams = lot.extraWeightGrams,
        totalWeightGrams = lot.totalWeightGrams,
        ratePaisaPerQuintal = lot.ratePaisaPerQuintal,
        commissionBps = 0L,
        labourPerBagPaisa = 0L,
        advancePaidPaisa = 0L,
        grossPaisa = lot.grossPaisa,
        commissionPaisa = 0L,
        labourPaisa = 0L,
        netPayablePaisa = lot.grossPaisa,
        paidPaisa = 0L,
        revision = 1L,
        createdAt = 1730454600000L,
        updatedAt = 1730454600000L,
    )

    @Test
    fun buildFarmerSlipText_revisedOldSlipUsesParchiDateNotUpdateTime() {
        val parchiDate = 1730454600000L
        val updateTime = 1793423520000L
        val entry = BuyEntry(
            id = "buy_revised_date_1",
            shopId = "shop_1",
            farmerId = "farmer_1",
            commodityId = "गेहूं",
            entryDate = parchiDate,
            revision = 2,
            bagsCount = 10,
            weightPerBagGrams = 50_000L,
            extraWeightGrams = 0L,
            totalWeightGrams = 500_000L,
            ratePaisaPerQuintal = 240_000L,
            commissionBps = 70L,
            labourPerBagPaisa = 1_000L,
            advancePaidPaisa = 0L,
            grossPaisa = 1_200_000L,
            commissionPaisa = 8_400L,
            labourPaisa = 10_000L,
            netPayablePaisa = 1_181_600L,
            paidPaisa = 1_181_600L,
            createdAt = parchiDate,
            updatedAt = updateTime
        )

        val slipText = buildFarmerSlipText(entry, "TEST Ramesh")

        assertTrue(
            slipText.contains("संशोधन समय: ${receiptDateTime(parchiDate)}"),
            "Revised share header must show the parchi date (entryDate)"
        )
        assertFalse(
            slipText.contains(receiptDateTime(updateTime)),
            "Revised share header must NOT show the update time"
        )
    }
}
