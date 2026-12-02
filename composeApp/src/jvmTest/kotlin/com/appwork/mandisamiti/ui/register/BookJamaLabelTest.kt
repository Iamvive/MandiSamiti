package com.appwork.mandisamiti.ui.register

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Buy slip unpaid balance is a Jama in the kisaan's name, never shown as "credit". */
class BookJamaLabelTest {

    @Test
    fun oldSavedRemarkLosesCreditTag() {
        assertEquals(
            "Monty • खरीद पर्ची #1 बाकी जमा",
            stripCreditTag("Monty • खरीद पर्ची #1 बाकी जमा (क्रेडिट)")
        )
    }

    @Test
    fun newRemarkIsUnchanged() {
        assertEquals("Monty • खरीद पर्ची #1 बाकी जमा", stripCreditTag("Monty • खरीद पर्ची #1 बाकी जमा"))
    }

    @Test
    fun nullStaysNull() {
        assertNull(stripCreditTag(null))
    }
}
