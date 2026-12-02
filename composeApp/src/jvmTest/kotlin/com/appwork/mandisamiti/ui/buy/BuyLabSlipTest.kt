package com.appwork.mandisamiti.ui.buy

import com.appwork.mandisamiti.domain.model.BuyCropLot
import com.appwork.mandisamiti.ui.slip.ReceiptHtmlRenderer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BuyLabSlipTest {
    private fun labForm(
        lab: String,
        base: String,
        baseRate: String = "10000",
        bags: String = "20",
        kgPerBag: String = "50",
        extraKg: String = "10",
    ) = BuyEntryFormState().apply {
        farmerName = "राम लाल"
        phone = "9876543210"
        village = "राया"
        commissionPercent = "2"
        labourPerBag = "5"
        lots.clear()
        lots.add(
            BuyLotItemState(
                initialBags = bags,
                initialWeightPerBagKg = kgPerBag,
                initialExtraWeightKg = extraKg,
                initialRatePerQuintal = baseRate,
            ).apply {
                labMode = true
                labValueQuintals = lab
                baseValueQuintals = base
            }
        )
    }

    @Test
    fun labRateRoundsToNearestWholeRupeeAndUsesBagWeights() {
        // (40.6 / 42) * 10000 = 9666.67 -> 9667 Rs/qtl (966_700 paisa/qtl)
        // 20 bags * 50 kg + 10 kg = 1010 kg = 1,010,000 g
        val form = labForm("40.6", "42", "10000", "20", "50", "10")
        val preview = form.aggregatePreview()
        assertEquals(20L, preview.totalBags)
        assertEquals(1_010_000L, preview.totalWeightGrams)
        assertEquals(966_700L, preview.lotsCalculations.single().second.ratePaisaPerQuintal)
        // 10.10 qtl * 9667 = 97636.70 -> floored to 97636 Rs = 9_763_600 paisa
        assertEquals(9_763_600L, preview.totalGrossPaisa)
        // 20 bags * Rs 5 = Rs 100 = 10_000 paisa
        assertEquals(10_000L, preview.labourPaisa)
        assertTrue(preview.commissionPaisa > 0L)
    }

    @Test
    fun buyWhatsappAndPdfIncludeLabDetailsAndKharchaBreakdown() {
        val form = labForm("40.6", "42", "10000", "20", "50", "10")
        val entry = form.toBuyEntry(shopId = "shop-1")
        val lots = extractLots(entry)
        assertEquals(1, lots.size)
        val labDetail = lots.single().labDetailLine(isEnglish = false)
        assertTrue(labDetail != null && labDetail.contains("40.6") && labDetail.contains("42") && labDetail.contains("9,667"))

        val whatsapp = buildFarmerSlipText(entry, "राम लाल", lots)
        assertTrue(whatsapp.contains("लैब: 40.6 / बेस: 42"), "WhatsApp missing lab detail: $whatsapp")
        assertTrue(whatsapp.contains("कुल खर्चा: -₹"), "WhatsApp missing total kharcha: $whatsapp")
        assertTrue(!whatsapp.contains("मजदूरी कटौती:"), "WhatsApp must not show labour breakdown: $whatsapp")
        assertTrue(!whatsapp.contains("कमीशन कटौती:"), "WhatsApp must not show commission breakdown: $whatsapp")

        val html = ReceiptHtmlRenderer.renderBuyReceiptHtml(entry, null, "राम लाल", lots)
        assertTrue(html.contains("लैब: 40.6 / बेस: 42"), "PDF missing lab detail")
        assertTrue(html.contains("<td>कुल खर्चा:</td>"), "PDF missing total kharcha")
        assertTrue(!html.contains("मजदूरी कटौती:"), "PDF must not show labour breakdown")
        assertTrue(!html.contains("कमीशन कटौती:"), "PDF must not show commission breakdown")
    }

    @Test
    fun effectiveLabRateHelperMatchesExample() {
        assertEquals(966_700L, BuyCropLot.effectiveLabRatePaisa(4060L, 4200L, 1_000_000L))
    }
}
