package com.appwork.mandisamiti.ui.buy

import com.appwork.mandisamiti.ui.sell.SellEntryFormState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Header edits on a saved entry whose lot detail cannot be read must be saved. */
class UnparsedLedgerEditTest {
    private val buy = BuyEntryFormState().apply {
        farmerName = "राधे श्याम"; phone = "9876543210"; village = "खेड़ा"
        commissionPercent = "2"; labourPerBag = "5"
        lots[0].bags = "10"; lots[0].weightPerBagKg = "50"; lots[0].ratePerQuintal = "2500"
    }.toBuyEntry(shopId = "shop-1")
        .copy(remarks = "गाँव: खेड़ा | DATA: [broken", bagsCount = 12, totalWeightGrams = 590_000, paidPaisa = 70_000)

    private fun saveBuy(edit: BuyEntryFormState.() -> Unit = {}) =
        BuyEntryFormState().apply { populateFrom(buy); edit() }
            .toBuyEntry(shopId = "shop-1", existingId = buy.id, existingEntry = buy)

    @Test fun untouchedBuySaveKeepsEveryFigure() {
        val s = saveBuy()
        assertEquals(
            listOf(buy.bagsCount, buy.totalWeightGrams, buy.grossPaisa, buy.commissionPaisa, buy.labourPaisa, buy.netPayablePaisa, buy.paidPaisa),
            listOf(s.bagsCount, s.totalWeightGrams, s.grossPaisa, s.commissionPaisa, s.labourPaisa, s.netPayablePaisa, s.paidPaisa),
        )
        assertEquals(buy.remarks, s.remarks)
    }

    @Test fun villageEditIsSavedWithTheOldLotDetail() =
        assertEquals("गाँव: राया | DATA: [broken", saveBuy { village = "राया" }.remarks)

    @Test fun commissionEditRecomputesChargesFromLedgerGross() {
        val s = saveBuy { commissionPercent = "5" }
        assertNotEquals(buy.netPayablePaisa, s.netPayablePaisa)
        assertEquals(buy.grossPaisa, s.netPayablePaisa + s.commissionPaisa + s.labourPaisa)
        assertEquals(buy.labourPaisa, s.labourPaisa)
    }

    @Test fun advanceEditMovesPaidByTheSameAmount() {
        val s = saveBuy { advancePaid = "1000" }
        assertEquals(100_000, s.advancePaidPaisa)
        assertEquals(buy.paidPaisa + 100_000, s.paidPaisa)
    }

    private val sell = SellEntryFormState().apply {
        buyerName = "मोहन ट्रेडर्स"; village = "खेड़ा"; commissionPercent = "2"
        lots[0].bags = "10"; lots[0].weightPerBagKg = "50"; lots[0].ratePerQuintal = "2500"
    }.toSellEntry(shopId = "shop-1").copy(remarks = "गाँव: खेड़ा", bagsCount = 12)

    private fun saveSell(edit: SellEntryFormState.() -> Unit = {}) =
        SellEntryFormState().apply { populateFrom(sell); edit() }.toSellEntry(existingId = sell.id, shopId = "shop-1")

    @Test fun untouchedSellSaveKeepsEveryFigure() {
        val s = saveSell()
        assertEquals(
            listOf(sell.grossPaisa, sell.aratPaisa, sell.totalReceivablePaisa, sell.receivedPaisa, sell.balanceDuePaisa),
            listOf(s.grossPaisa, s.aratPaisa, s.totalReceivablePaisa, s.receivedPaisa, s.balanceDuePaisa),
        )
        assertEquals(sell.remarks, s.remarks)
    }

    @Test fun sellHeaderEditsAreSaved() {
        val s = saveSell { village = "राया"; commissionPercent = "5"; advanceReceived = "1000" }
        assertTrue(s.remarks!!.contains("राया"))
        assertTrue(s.aratPaisa > sell.aratPaisa)
        assertEquals(100_000, s.receivedPaisa)
        assertEquals(s.totalReceivablePaisa - 100_000, s.balanceDuePaisa)
        assertEquals(sell.bagsCount, s.bagsCount)
    }

    @Test fun sellVillageEditCountsAsUnsaved() {
        val form = SellEntryFormState().apply { populateFrom(sell) }
        assertEquals(false, form.hasUnsavedChanges(sell))
        form.village = "राया"
        assertEquals(true, form.hasUnsavedChanges(sell))
    }
}
