package com.appwork.mandisamiti.data

import com.appwork.mandisamiti.domain.model.DealStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class DealStatusWireTest {
    @Test fun knownValuesRoundTrip() {
        assertEquals(DealStatus.SETTLED, DealStatus.fromWire("SETTLED"))
        assertEquals(DealStatus.PENDING_SETTLEMENT, DealStatus.fromWire("PENDING_SETTLEMENT"))
    }

    @Test fun unknownValueBecomesPending() {
        assertEquals(DealStatus.PENDING_SETTLEMENT, DealStatus.fromWire("CANCELLED"))
        assertEquals(DealStatus.PENDING_SETTLEMENT, DealStatus.fromWire(""))
    }

    @Test fun enumHasOnlyTwoStates() {
        assertEquals(setOf("PENDING_SETTLEMENT", "SETTLED"), DealStatus.entries.map { it.name }.toSet())
    }
}
