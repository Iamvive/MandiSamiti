package com.appwork.mandisamiti.domain

import com.appwork.mandisamiti.domain.math.roundUpToRupee
import kotlin.test.Test
import kotlin.test.assertEquals

class RoundUpTest {

    @Test
    fun roundUpToRupeeHandlesExactAndFractionalPaisa() {
        val exact = roundUpToRupee(527_700L)
        assertEquals(527_700L, exact.roundedPaisa)
        assertEquals(0L, exact.diffPaisa)

        val ownerExample1 = roundUpToRupee(527_762L)
        assertEquals(527_800L, ownerExample1.roundedPaisa)
        assertEquals(38L, ownerExample1.diffPaisa)

        val ownerExample2 = roundUpToRupee(2_353_940L)
        assertEquals(2_354_000L, ownerExample2.roundedPaisa)
        assertEquals(60L, ownerExample2.diffPaisa)

        val onePaisa = roundUpToRupee(1L)
        assertEquals(100L, onePaisa.roundedPaisa)
        assertEquals(99L, onePaisa.diffPaisa)

        val zero = roundUpToRupee(0L)
        assertEquals(0L, zero.roundedPaisa)
        assertEquals(0L, zero.diffPaisa)
    }
}
