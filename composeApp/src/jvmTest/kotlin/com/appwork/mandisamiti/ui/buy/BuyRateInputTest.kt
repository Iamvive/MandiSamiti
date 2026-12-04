package com.appwork.mandisamiti.ui.buy

import com.appwork.mandisamiti.domain.model.TradeSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BuyRateInputTest {

    private fun typeRate(value: String): BuyEntryFormState {
        val form = BuyEntryFormState(TradeSettings())
        form.ratePerQuintal = "" // creates the first lot
        val actions = buyEntryActions(form, onSaveTriggered = {})
        actions.onLotChange(form.lots.first().id, BuyLotField.Rate, value)
        return form
    }

    @Test
    fun rateWithPaiseKeepsTheDotAndShowsTheFullRupeeError() {
        // Device bug 2026-12-04: "2000.50" became "200050" (rate 100x) with no error.
        val form = typeRate("2000.50")
        assertEquals("2000.50", form.lots.first().ratePerQuintal)
        assertNotNull(form.validateLots().first().rateError, "Kisan rate stays full rupees until owner item O2 is closed")
    }

    @Test
    fun wholeRupeeRateIsAccepted() {
        val form = typeRate("2000")
        assertEquals("2000", form.lots.first().ratePerQuintal)
        assertNull(form.validateLots().first().rateError)
    }
}
