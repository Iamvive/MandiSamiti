package com.appwork.mandisamiti.ui.auth

import com.appwork.mandisamiti.Screen
import com.appwork.mandisamiti.data.auth.LOCAL_OFFLINE_TOKEN
import com.appwork.mandisamiti.data.auth.Session

/** Locked: the server refused this sign-in. Offline-only shops have no server sign-in to refuse. */
internal fun shouldLock(session: Session?, needsLogin: Boolean): Boolean =
    session != null && needsLogin && session.refreshToken != LOCAL_OFFLINE_TOKEN

/** Fix 6: screens where the user may be halfway through typing. A refusal waits until they leave. */
internal fun Screen.holdsDraft(): Boolean = when (this) {
    is Screen.BuyEntry, is Screen.BuyPayment, is Screen.SellEntry, is Screen.DealEntry,
    is Screen.GrainLendEntry, is Screen.ExpenseEntry, is Screen.UdhaarPerson,
    is Screen.PartyLedger, is Screen.DailyRegister, is Screen.SixR -> true
    else -> false
}
