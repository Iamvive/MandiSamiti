package com.appwork.mandisamiti.ui.sell

import kotlin.test.Test
import kotlin.test.assertEquals

class BagWeightInputFilterTest {
    private fun bag(input: String) = filterDecimalRateInput(input, maxIntDigits = 3)

    @Test
    fun keepsTwoDecimalsOnBagWeight() {
        assertEquals("50.25", bag("50.25"))
        assertEquals("50.2", bag("50.2"))
        assertEquals("50", bag("50"))
    }

    @Test
    fun dropsDigitsPastTwoDecimals() {
        assertEquals("50.25", bag("50.256"))
    }

    @Test
    fun keepsOnlyOneDecimalPoint() {
        assertEquals("50.2", bag("50..2"))
    }

    @Test
    fun capsIntegerPartAtThreeDigits() {
        assertEquals("123", bag("1234"))
    }

    @Test
    fun dropsLetters() {
        assertEquals("50", bag("5a0"))
    }

    @Test
    fun lonelyDotIsKeptAsCurrentlyFiltered() {
        assertEquals(".", bag("."))
    }
}
