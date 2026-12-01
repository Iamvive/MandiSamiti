package com.appwork.mandisamiti.ui

import com.appwork.mandisamiti.Screen
import com.appwork.mandisamiti.backTarget
import com.appwork.mandisamiti.domain.model.LendDirection
import com.appwork.mandisamiti.partyKhataScreen
import com.appwork.mandisamiti.resolveVisibleScreen
import kotlin.test.Test
import kotlin.test.assertEquals

class ScreenRoutingTest {
    @Test
    fun entryScreensReturnToTheirList() {
        assertEquals(Screen.BuyList, Screen.BuyEntry(null).backTarget())
        assertEquals(Screen.SellList, Screen.SellReceipt("x").backTarget())
        assertEquals(Screen.Home, Screen.BuyList.backTarget())
    }

    @Test
    fun udhaarRoutesReturnToExpectedTargets() {
        // Udhaar landing page back button returns to Home
        assertEquals(Screen.Home, Screen.LendList.backTarget())

        // Grain lend entry defaults to returning to Udhaar landing (Screen.LendList)
        val defaultGrainLend = Screen.GrainLendEntry()
        assertEquals(Screen.LendList, defaultGrainLend.returnScreen)
        assertEquals(Screen.LendList, defaultGrainLend.backTarget())

        // Custom return target is respected
        val customGrainLend = Screen.GrainLendEntry(returnScreen = Screen.Home)
        assertEquals(Screen.Home, customGrainLend.backTarget())

        // Udhaar person screen back button returns to Udhaar landing (Screen.LendList)
        assertEquals(Screen.LendList, Screen.UdhaarPerson("p1", LendDirection.GIVEN).backTarget())
        assertEquals(Screen.LendList, Screen.UdhaarPerson("p2", LendDirection.TAKEN).backTarget())
    }

    @Test
    fun partyKhataScreenResolvesToPartyLedgerAndBackTargetMatchesCaller() {
        // Navigating to khata from Udhaar person screen returns back to person screen
        val personScreen = Screen.UdhaarPerson("farmer-1", LendDirection.GIVEN)
        val khataFromPerson = partyKhataScreen("farmer-1", returnScreen = personScreen)
        assertEquals("farmer-1", khataFromPerson.partyId)
        assertEquals(personScreen, khataFromPerson.returnScreen)
        assertEquals(personScreen, khataFromPerson.backTarget())

        // Navigating to khata from Parchi slip (on Home) returns back to Home
        val khataFromParchi = partyKhataScreen("buyer-2", returnScreen = Screen.Home)
        assertEquals("buyer-2", khataFromParchi.partyId)
        assertEquals(Screen.Home, khataFromParchi.returnScreen)
        assertEquals(Screen.Home, khataFromParchi.backTarget())

        // Default return target is Screen.Home
        val defaultKhata = partyKhataScreen("farmer-3")
        assertEquals("farmer-3", defaultKhata.partyId)
        assertEquals(Screen.Home, defaultKhata.returnScreen)
        assertEquals(Screen.Home, defaultKhata.backTarget())

        // StockSheet returns to its caller (Home by default, AllKhata when opened from AllKhata)
        assertEquals(Screen.Home, Screen.StockSheet().backTarget())
        assertEquals(Screen.AllKhata, Screen.StockSheet(returnScreen = Screen.AllKhata).backTarget())

        // Navigating to New Buy / New Sell from an existing party's Khata returns back to that Khata
        val farmerKhata = Screen.PartyLedger("farmer-1", Screen.AllKhata)
        val buyerKhata = Screen.PartyLedger("buyer-1", Screen.AllKhata)
        val prefilledBuy = Screen.BuyEntry(initialPartyId = "farmer-1", returnScreen = farmerKhata)
        val prefilledSell = Screen.SellEntry(initialPartyId = "buyer-1", returnScreen = buyerKhata)
        assertEquals("farmer-1", prefilledBuy.initialPartyId)
        assertEquals(farmerKhata, prefilledBuy.backTarget())
        assertEquals("buyer-1", prefilledSell.initialPartyId)
        assertEquals(buyerKhata, prefilledSell.backTarget())
    }

    @Test
    fun sixRScreensAreGatedBehindFeatureFlag() {
        val pending = Screen.SixRPending
        val sixR = Screen.SixR("buy-1", "lot-1", Screen.Home)

        assertEquals(
            Screen.Home,
            resolveVisibleScreen(hasSession = true, currentScreen = pending, emandi6r9rEnabled = false),
        )
        assertEquals(
            Screen.Home,
            resolveVisibleScreen(hasSession = true, currentScreen = sixR, emandi6r9rEnabled = false),
        )
        assertEquals(
            Screen.BuyEntry(),
            resolveVisibleScreen(hasSession = true, currentScreen = Screen.BuyEntry(), emandi6r9rEnabled = false),
        )
        assertEquals(
            pending,
            resolveVisibleScreen(hasSession = true, currentScreen = pending, emandi6r9rEnabled = true),
        )
        assertEquals(
            sixR,
            resolveVisibleScreen(hasSession = true, currentScreen = sixR, emandi6r9rEnabled = true),
        )
        assertEquals(
            Screen.Register(),
            resolveVisibleScreen(hasSession = false, currentScreen = pending, emandi6r9rEnabled = true),
        )
    }
}
