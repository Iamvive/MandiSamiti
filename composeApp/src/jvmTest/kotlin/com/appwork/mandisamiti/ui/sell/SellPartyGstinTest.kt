package com.appwork.mandisamiti.ui.sell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SellPartyGstinTest {
    private fun saved(input: String) = SellPartyResolver.partyToSave(
        SellEntryFormState().apply { buyerName = "TEST"; gstin = input },
        "shop-test", existing = null, now = 1L, newId = "p",
    )!!.gstin

    @Test
    fun badGstinIsNotSavedToTheParty() = assertNull(saved("QTUSHHXJWJANDHQ"))

    @Test
    fun goodGstinIsSavedUppercase() = assertEquals("23AAAAA0000A1Z5", saved(" 23aaaaa0000a1z5 "))
}
