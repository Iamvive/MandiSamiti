# Parchi Date Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The owner can pick the date (today or up to 30 days back) when creating a new Buy or Sell parchi, with cash dated either to the parchi day or to today, and loan cut interest counted up to the parchi day.

**Architecture:** A pure domain helper (`ParchiDate`) owns the range check and the timestamp rule. Two shared Compose components (`ParchiDateRow`, `CashDayChips`) render the date row and the cash-day choice. The Buy and Sell form states hold the picked date and cash-day choice and stamp `P` and `C` on save. The save paths in `App.kt` and `BuyPaymentScreen` date the cash rows. The Buy repository enforces the loan cut rule as of `P` and rejects the save when a later repayment exists. The daily register drops its duplicate Sell line.

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform (Material 3), kotlinx-datetime, SQLDelight (local), Ktor sync (unchanged), JUnit via `./gradlew jvmTest`.

**Spec:** `docs/superpowers/specs/2026-11-28-parchi-date-design.md` (approved 2026-11-28). The spec wins on any conflict with this plan.

**Branch:** `feat/parchi-date` (local, not pushed). Do not push to `main`. Open a PR only after Vivek approves the owner-level check.

## Global Constraints

- Money is `Long` paisa only. No floating point for money. (`CLAUDE.md`, Money and weights)
- Colours come from `ui/theme/Color.kt` tokens only. No hex values in UI code. (`CLAUDE.md`, UI)
- Text contrast is at least 4.5:1 in light and dark themes. (`CLAUDE.md`, UI)
- Icons are `ImageVector`. No Unicode emoji in the UI. (`CLAUDE.md`, UI)
- Every write lands in local SQLDelight first. Sync stays asynchronous. (`CLAUDE.md`, Data and sync)
- Range is today and the 30 days before it, using the device's local time zone. Future dates are rejected. (Spec 2)
- `P` = picked local date + current local time of day. `C` = `P` when the parchi-date chip is chosen, current time when आज is chosen. (Spec 4)
- Picker values are UTC millis converted to a calendar date. Never add millis to a time of day. Do not copy `EditRepaymentDialog`. (Spec 4)
- No DB migration and no backend change. If the server rejects or rewrites old dates, stop and report. (Spec 7)
- No sound, no voice, no audio playback during any test. (`CLAUDE.md`, Voice)
- Device and emulator tests use the staging URL, never `10.0.2.2`. Redmi `d93c743`. (`CLAUDE.md`, Product testing)
- Do not write to real user data. Do not commit `.db` or `.env` files.

## Testing Policy for This Plan

Per the MandiSamiti rule, the feature is being discovered and built first. Unit and regression tests are written once the flow is final (Task 11). The one exception is Task 0, the reproduction test for the duplicate register line, which is written first on purpose.

## File Structure

| File (relative to `projects/MandiSamiti`) | Status | Responsibility |
| --- | --- | --- |
| `core-domain/src/commonMain/kotlin/com/appwork/mandisamiti/domain/parchi/ParchiDate.kt` | Create | Range check, `P` builder, "today" resolution. Pure, no UI. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/parchi/ParchiDateRow.kt` | Create | Date row, Material 3 date picker, out-of-range days disabled, old date highlighted with icon and text. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/parchi/CashDayChips.kt` | Create | Two chips (parchi date, आज), nothing preselected. Holds `CashDay` enum. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyEntryFormState.kt` | Modify 403-456 | Hold `parchiDate`, `cashDay`; validate; `toBuyEntry` applies `P`. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/sell/SellEntryFormState.kt` | Modify 400-460 | Same as Buy. `toSellEntry` gains a `Clock` and a time zone. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyEntryScreen.kt` | Modify ~176 | Date row first, cash-day chips under advance, save disabled with reason, discard prompt includes date. Edit mode hides the row. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/sell/SellEntryScreen.kt` | Modify ~192 | Same as Buy, chips under received amount. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyPaymentScreen.kt` | Modify | Chips under "अभी नकद दें", no preselection, Save payment waits for a choice, "अभी नहीं" stays. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/App.kt` | Modify 595-632, 647-687, 692-780, 711, ~975-1000, 862 | Preview as of `P`; advance cash row dated `C`; payment route passes date; remark compares with cash row date; Sell advance cash row dated `C`. |
| `core-data/src/commonMain/kotlin/com/appwork/mandisamiti/data/repository/OfflineFirstBuyRepository.kt` | Modify 79-205 | Loan cut as of `P`, guard against later repayments, reject whole save, settlements and `BOOK_ENTRY` dated `P`. |
| `core-data/src/commonMain/kotlin/com/appwork/mandisamiti/data/repository/OfflineFirstLendRepository.kt` | Modify 562-593 | Open-loan and interest query accepts `asOf` millis. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/register/DailyRegisterViewModel.kt` | Modify 258-304, remove line 283 | Remove the second Sell "Buyer payment" line. |
| `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/register/DrawerPresentation.kt` | Check line 29 | Confirm the cash row filter set still includes the new rows. |
| `core-domain/src/commonMain/kotlin/com/appwork/mandisamiti/domain/cash/CashDrawer.kt` | Check 40-100 | Confirm the मोहरी rule works on `entryDate` vs cash row date. Change only if the check fails. |
| `core-data/src/commonTest/...` and `composeApp/src/commonTest/...` | Create/modify | Task 0 and Task 11 tests. Exact paths decided by the existing test layout. |
| `FEATURES.json`, `PROGRESS.md`, `docs/STATUS.md` | Modify | Task 12 logging. |

Note on paths: the handoff code map was read on `main` at `add985c`. Line numbers were re-checked on `feat/parchi-date` on 2026-11-28 and match, except the duplicate line, which is at 283.

---

### Task 0: Reproduce the duplicate Sell line in the day page (test first)

**Files:**
- Test: the existing `DailyRegisterViewModel` test file. Find it with `grep -rl DailyRegisterViewModel composeApp/src/*Test`. Create one beside it if none exists.
- Reads: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/register/DailyRegisterViewModel.kt:258-304`

**Interfaces:**
- Consumes: existing `DailyRegisterViewModel` constructor and its fake repositories.
- Produces: a failing test named `daySheet_sellAdvance_appearsOnce`. Task 9 makes it pass.

- [ ] **Step 1: Write the reproduction test**

Create one Sell parchi with `receivedPaisa = 50_000` (₹500) and `entryDate` on a fixed day D. Add one cash row for the advance on day D with the same amount, `transactionDate` on D, `paymentMode = CASH`. Load the day page for D and count the lines whose kind is buyer payment for that sell id.

```kotlin
@Test
fun daySheet_sellAdvance_appearsOnce() = runTest {
    val day = LocalDate(2026, 11, 20)
    val sell = sellEntry(id = "s1", entryDate = day.atNoonMillis(), receivedPaisa = 50_000)
    val cash = cashRow(sourceId = "s1", amountPaisa = 50_000, date = day.atNoonMillis())
    val vm = dailyRegisterViewModel(sells = listOf(sell), cash = listOf(cash))

    val lines = vm.loadDay(day).entries.filter { it.kind == BahiEntryKind.BUYER_PAYMENT && it.sourceId == "s1" }

    assertEquals(1, lines.size)
}
```

`sellEntry`, `cashRow`, `atNoonMillis`, `dailyRegisterViewModel`, and `loadDay` are placeholders for the helpers that already exist in the test file. Match the real names when you open it. Do not invent new helpers if an equivalent one exists.

- [ ] **Step 2: Run it and confirm it fails**

Run: `./gradlew :composeApp:jvmTest --tests "*DailyRegisterViewModel*"`
Expected: FAIL with `expected:<1> but was:<2>`.

If it passes, stop. Report that the duplicate was not reproduced with this data and wait for Vivek before changing the register (Spec 6). Do not continue to Task 9.

- [ ] **Step 3: Commit the failing test**

```bash
git add composeApp/src/commonTest
git commit -m "test: reproduce duplicate sell advance line on day page"
```

---

### Task 1: ParchiDate domain helper

**Files:**
- Create: `core-domain/src/commonMain/kotlin/com/appwork/mandisamiti/domain/parchi/ParchiDate.kt`

**Interfaces:**
- Consumes: kotlinx-datetime `Clock`, `Instant`, `LocalDate`, `TimeZone`, `DatePeriod` (already a dependency; `CashDrawer` uses `TimeZone` and `Instant`).
- Produces:
  - `const val MAX_BACKDATE_DAYS: Int = 30`
  - `fun today(now: Instant, timeZone: TimeZone): LocalDate`
  - `fun isAllowed(date: LocalDate, today: LocalDate): Boolean`
  - `fun parchiTimestamp(date: LocalDate, now: Instant, timeZone: TimeZone): Long`
  - `fun cashTimestamp(chosen: CashDay, parchiDate: LocalDate, now: Instant, timeZone: TimeZone): Long` where `CashDay` comes from Task 2 (`ui/parchi/CashDayChips.kt`). To avoid a UI dependency in domain, put `enum class CashDay { PARCHI_DATE, TODAY }` in this file instead, and have Task 2 import it.

- [ ] **Step 1: Implement the helper**

```kotlin
package com.appwork.mandisamiti.domain.parchi

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

enum class CashDay { PARCHI_DATE, TODAY }

object ParchiDate {
    const val MAX_BACKDATE_DAYS: Int = 30

    /** Local calendar date for [now] in [timeZone]. */
    fun today(now: Instant, timeZone: TimeZone): LocalDate =
        now.toLocalDateTime(timeZone).date

    /** Allowed: today and up to 30 days before it. Future dates are rejected. */
    fun isAllowed(date: LocalDate, today: LocalDate): Boolean =
        date <= today && date >= today.minus(DatePeriod(days = MAX_BACKDATE_DAYS))

    /** P: the picked local date combined with the current local time of day. */
    fun parchiTimestamp(date: LocalDate, now: Instant, timeZone: TimeZone): Long {
        val timeOfDay = now.toLocalDateTime(timeZone).time
        return date.atTime(timeOfDay).toInstant(timeZone).toEpochMilliseconds()
    }

    /** C: P when the parchi-date chip is chosen, the current time when आज is chosen. */
    fun cashTimestamp(
        chosen: CashDay,
        parchiDate: LocalDate,
        now: Instant,
        timeZone: TimeZone,
    ): Long = when (chosen) {
        CashDay.PARCHI_DATE -> parchiTimestamp(parchiDate, now, timeZone)
        CashDay.TODAY -> now.toEpochMilliseconds()
    }
}
```

- [ ] **Step 2: Compile**

Run: `./gradlew :core-domain:compileKotlinJvm`
Expected: BUILD SUCCESSFUL. If `atTime(LocalTime)` is not available in the pinned kotlinx-datetime version, use `date.atTime(timeOfDay.hour, timeOfDay.minute, timeOfDay.second, timeOfDay.nanosecond)` and keep the same result.

- [ ] **Step 3: Commit**

```bash
git add core-domain/src/commonMain/kotlin/com/appwork/mandisamiti/domain/parchi/ParchiDate.kt
git commit -m "feat(parchi): add ParchiDate range and timestamp helper"
```

---

### Task 2: Shared UI components: ParchiDateRow and CashDayChips

**Files:**
- Create: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/parchi/ParchiDateRow.kt`
- Create: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/parchi/CashDayChips.kt`

**Interfaces:**
- Consumes: `ParchiDate.isAllowed`, `ParchiDate.today`, `CashDay` (Task 1). Tokens from `ui/theme/Color.kt`. Icons as `ImageVector` (use the icon set already used in `BuyEntryScreen`).
- Produces:
  - `@Composable fun ParchiDateRow(selected: LocalDate, today: LocalDate, onChange: (LocalDate) -> Unit, modifier: Modifier = Modifier)`
  - `@Composable fun CashDayChips(parchiDate: LocalDate, today: LocalDate, selected: CashDay?, onSelect: (CashDay) -> Unit, modifier: Modifier = Modifier)`

- [ ] **Step 1: Implement ParchiDateRow**

Behaviour (from Spec 3):
- Shows `आज, 28 Nov` when `selected == today`, otherwise the date formatted `26 Nov 2026`.
- Tap opens a Material 3 `DatePickerDialog` (or `DatePicker` inside a dialog). Days where `!ParchiDate.isAllowed(day, today)` are disabled through `SelectableDates`.
- Picker returns UTC millis. Convert with `Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date`, never with time arithmetic.
- When `selected != today`, the row is highlighted with a theme colour token, a calendar icon, and the date text. Colour is not the only signal.
- Text contrast at least 4.5:1 in both themes.

- [ ] **Step 2: Implement CashDayChips**

Behaviour (from Spec 3):
- Two chips: the parchi date (formatted like the row) and "आज". Neither selected when `selected == null`.
- Tapping a chip calls `onSelect`. Selected state uses on-colour pairs from the theme.
- Strings: the question text is "नकद कब?" with the English fallback "Cash on which day?". Both are added to the strings resource used by the Buy and Sell screens (follow how existing Hindi strings are declared there).

- [ ] **Step 3: Compile**

Run: `./gradlew :composeApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/parchi
git commit -m "feat(parchi): add ParchiDateRow and CashDayChips components"
```

---

### Task 3: Buy form state holds the date and cash-day choice

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyEntryFormState.kt` (403-456)

**Interfaces:**
- Consumes: `ParchiDate`, `CashDay` (Task 1).
- Produces on the form state:
  - `var parchiDate: LocalDate` (default: today, resolved when the form opens)
  - `var cashDay: CashDay?` (default `null`)
  - `fun setParchiDate(date: LocalDate)` which also sets `cashDay = null` and clears any loan cut amount (Spec 5).
  - `val needsCashDay: Boolean` = `parchiDate != today && advanceOrCashPaisa > 0` (Spec 3)
  - `val canSave: Boolean` and `val saveBlockedReason: String?`. Save is blocked when `needsCashDay && cashDay == null`.
- Changes `toBuyEntry(...)` to take `now: Instant` and `timeZone: TimeZone`. `entryDate = ParchiDate.parchiTimestamp(parchiDate, now, timeZone)` for new entries. Edit keeps `existingEntry.entryDate`.
- Produces `fun cashRowTimestamp(now: Instant, timeZone: TimeZone): Long = ParchiDate.cashTimestamp(cashDay!!, parchiDate, now, timeZone)`. Only called when `needsCashDay`. Otherwise the cash row is dated `now`.

- [ ] **Step 1: Edit form state**

Replace the `entryDate = existingEntry?.entryDate ?: now` line (432) so that:
- `entryDate = existingEntry?.entryDate ?: ParchiDate.parchiTimestamp(parchiDate, now, timeZone)`
- The `Clock` parameter is replaced by `now: Instant` and `timeZone: TimeZone`. Update the one call site in `BuyEntryScreen.kt` `performSave` (~176) and any other caller found by `grep -rn "toBuyEntry(" composeApp`.

- [ ] **Step 2: Compile**

Run: `./gradlew :composeApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyEntryFormState.kt
git commit -m "feat(buy): hold parchi date and cash-day choice in form state"
```

---

### Task 4: Sell form state holds the date and cash-day choice

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/sell/SellEntryFormState.kt` (400-460)

**Interfaces:**
- Same surface as Task 3 (`parchiDate`, `cashDay`, `setParchiDate`, `needsCashDay`, `canSave`, `saveBlockedReason`, `cashRowTimestamp`).
- Sell has no loan cut, so `setParchiDate` only resets `cashDay`.
- `needsCashDay` uses `receivedPaisa > 0`.
- `toSellEntry(existingId, shopId, now: Instant, timeZone: TimeZone)`. The `entryDate = now` line (425) becomes `ParchiDate.parchiTimestamp(parchiDate, now, timeZone)` for new entries, and keeps the existing date for edits.
- Bill-of-supply number and duplicate-entry guard keep using `now` (Spec 4).

- [ ] **Step 1: Edit form state**

Make the change above. Update callers found by `grep -rn "toSellEntry(" composeApp`.

- [ ] **Step 2: Compile**

Run: `./gradlew :composeApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/sell/SellEntryFormState.kt
git commit -m "feat(sell): hold parchi date and cash-day choice in form state"
```

---

### Task 5: Entry screens show the date row and chips

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyEntryScreen.kt` (~176 `performSave`)
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/sell/SellEntryScreen.kt` (~192 `performSave`)

**Interfaces:**
- Consumes: `ParchiDateRow`, `CashDayChips` (Task 2); form state surface (Tasks 3, 4).
- Produces: none for other tasks.

- [ ] **Step 1: Buy screen**

- Date row is the first row of the form, only when this is a new parchi. Edit mode hides it (Spec 3).
- Chips sit under the खरीद advance (अग्रिम) field, shown only when `needsCashDay`.
- Save button is disabled when `!canSave`. Show `saveBlockedReason` under the button.
- Discard prompt treats a changed `parchiDate` as an unsaved change.
- `performSave` passes `Clock.System.now()` and the device time zone to `toBuyEntry`.

- [ ] **Step 2: Sell screen**

Same as Buy, with the chips under the received amount field.

- [ ] **Step 3: Compile**

Run: `./gradlew :composeApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyEntryScreen.kt composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/sell/SellEntryScreen.kt
git commit -m "feat(parchi): date row and cash-day chips on Buy and Sell entry"
```

---

### Task 6: App.kt save paths date the cash rows and the loan preview

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/App.kt`
  - 595-632: Buy loan preview. Compute interest as of `P` (`ParchiDate.parchiTimestamp(parchiDate, now, tz)`), not `now`.
  - 647-687: Buy save, advance cash row. Date with `cashRowTimestamp(now, tz)` (C). When no cash, date `now`.
  - 692-780: Buy payment route. Pass `parchiDate` and the chosen cash day into the payment screen (Task 7).
  - 711: `isTodaySlip` remark. Compare the parchi `entryDate` with the cash row date, not with `now`. Keep the existing formula shape (`CashDrawer.isSameDay(entry.entryDate, cashRowDate)`), so मोहरी applies only when the cash row falls on the parchi day.
  - 862: same comparison for the settle path (`entryToSettle.entryDate`).
  - ~975-1000: Sell save, advance cash row. Date `C`.

**Interfaces:**
- Consumes: `ParchiDate` (Task 1), form state (Tasks 3, 4).
- Produces: the Buy loan preview result that Task 8 must match exactly (interest as of `P`).

- [ ] **Step 1: Apply the edits above**

For each line, change only the timestamp source. Do not restructure the functions.

- [ ] **Step 2: Compile**

Run: `./gradlew :composeApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/App.kt
git commit -m "feat(parchi): date cash rows and loan preview from parchi date"
```

---

### Task 7: BuyPaymentScreen asks again for the cash day

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyPaymentScreen.kt`

**Interfaces:**
- Consumes: `CashDayChips`, `CashDay` (Task 2); parchi date passed from `App.kt` (Task 6).
- Produces: `cashDay` choice returned to the caller, which dates the cash row with `ParchiDate.cashTimestamp`.

- [ ] **Step 1: Implement**

- Chips under "अभी नकद दें", shown only when the parchi date is old and the cash amount is greater than zero.
- No chip is preselected. The Save payment action waits for a choice.
- "अभी नहीं" stays available and does not require a choice.

- [ ] **Step 2: Compile**

Run: `./gradlew :composeApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyPaymentScreen.kt
git commit -m "feat(buy): ask cash day on payment screen after save"
```

---

### Task 8: Repositories: loan cut as of P with the later-repayment guard

**Files:**
- Modify: `core-data/src/commonMain/kotlin/com/appwork/mandisamiti/data/repository/OfflineFirstLendRepository.kt` (562-593)
- Modify: `core-data/src/commonMain/kotlin/com/appwork/mandisamiti/data/repository/OfflineFirstBuyRepository.kt` (`saveBuyCheckout`, 79-205)

**Interfaces:**
- Consumes: `ParchiDate` (Task 1).
- Produces:
  - `OfflineFirstLendRepository`: open-loan and interest query takes `asOfMillis: Long` (replacing `nowMs`). Default callers pass the current time, so existing behaviour is unchanged.
  - `OfflineFirstBuyRepository.saveBuyCheckout(...)` gains `parchiDateMillis: Long`. Behaviour:
    - Only `GIVEN` money loans with `loanDate <= P` are included.
    - If any of the farmer's open or closed `GIVEN` money loans has a non-void repayment on a calendar day later than the parchi day, the whole save is rejected with a typed error (for example `LoanCutBlockedByLaterRepayment`). Nothing is partly saved.
    - Settlements and their `BOOK_ENTRY` rows are dated `P`.
    - `createdAt` and `updatedAt` stay current time.

- [ ] **Step 1: Implement the lend query change**

Change the signature and every caller found by `grep -rn "nowMs" core-data`.

- [ ] **Step 2: Implement the buy checkout change**

Add the guard check before any write. Wrap all writes in the existing transaction so a rejection writes nothing. Use calendar-day comparison with the device time zone, not millisecond arithmetic.

- [ ] **Step 3: Update existing test expectations only where dates changed**

`BuyLoanCutTest` may fail because settlements are now dated `P`. Do not rewrite its assertions beyond the date source. Full test work is Task 11.

- [ ] **Step 4: Compile**

Run: `./gradlew :core-data:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add core-data/src/commonMain/kotlin/com/appwork/mandisamiti/data/repository
git commit -m "feat(loan-cut): compute interest as of parchi date and guard later repayments"
```

---

### Task 9: Daily register fix: remove the duplicate Sell line

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/register/DailyRegisterViewModel.kt` (remove line 283)

**Interfaces:**
- Consumes: the Task 0 failing test.
- Produces: cash rows are the only source of Sell buyer payment lines on the day page, as they already are for Buy.

- [ ] **Step 1: Remove the line**

Delete only the `add(BahiDayEntry(sell.id, BahiEntryKind.BUYER_PAYMENT, "Buyer payment", sell.receivedPaisa, ...))` line inside the Sell loop. Leave the rest of the loop and any imports still used. Remove any import that the deletion makes unused.

- [ ] **Step 2: Run the Task 0 test**

Run: `./gradlew :composeApp:jvmTest --tests "*DailyRegisterViewModel*"`
Expected: `daySheet_sellAdvance_appearsOnce` PASS.

- [ ] **Step 3: Commit**

```bash
git add composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/register/DailyRegisterViewModel.kt
git commit -m "fix(register): drop duplicate sell advance line on day page"
```

---

### Task 10: Loan cut UI reason and clearing on date change

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyEntryScreen.kt` (loan section)
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy/BuyEntryFormState.kt`

**Interfaces:**
- Consumes: the guard result from Task 8 (the preview must report `blockedByLaterRepayment: Boolean`).
- Produces: a short reason string shown on the form: the owner cuts the amount from the khata instead.

- [ ] **Step 1: Implement**

- When the preview says blocked, the loan cut field is disabled and shows the reason.
- `setParchiDate` (Task 3) already clears the typed cut amount. Confirm it does.

- [ ] **Step 2: Compile**

Run: `./gradlew :composeApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/buy
git commit -m "feat(loan-cut): show reason when later repayment blocks the cut"
```

---

### Task 11: Automated tests for the finished flow

**Files:**
- Create or modify tests in `core-domain/src/commonTest`, `core-data/src/commonTest`, `composeApp/src/commonTest` (follow the existing layout).

**Interfaces:**
- Consumes: everything above.

Write these tests (from Spec 8):

- [ ] **Step 1: Range**

`ParchiDateRangeTest`: today and today-30 accepted; today-31 and tomorrow rejected.

- [ ] **Step 2: Local date near midnight**

Test `ParchiDate.today` and `parchiTimestamp` with an instant 23:59:59 local and 00:00:01 local, both sides of midnight, in a non-UTC zone (`Asia/Kolkata`).

- [ ] **Step 3: Section 4 table, Buy and Sell, both chips**

For each row of the Spec 4 table, assert the timestamp: `entryDate` is `P`, advance cash is `C`, `BOOK_ENTRY` is `P`, `createdAt` is now.

- [ ] **Step 4: Save gating**

`canSave` is false when `needsCashDay && cashDay == null`. A date change resets `cashDay`.

- [ ] **Step 5: Drawer totals**

Old date with each chip. Include the fully paid मोहरी case: an old parchi paid in full with the parchi-date chip does not reduce that day's drawer; the same payment with आज reduces today's drawer.

- [ ] **Step 6: Loan cut**

Interest as of `P`. Later loans excluded. A later repayment blocks the cut. A blocked save writes nothing.

- [ ] **Step 7: Edit keeps date**

Editing an existing Buy or Sell keeps `entryDate`.

- [ ] **Step 8: Day page**

One line per Sell cash row (regression for Task 9).

- [ ] **Step 9: Run the full suite**

Run: `./gradlew test` (or `./gradlew jvmTest` if `test` is not defined for the module).
Expected: all pass. Record the exact count in Task 12.

- [ ] **Step 10: Commit**

```bash
git add core-domain core-data composeApp
git commit -m "test(parchi): cover range, timestamps, cash days, loan cut and register"
```

---

### Task 12: Logging, status, and handover

**Files:**
- Modify: `FEATURES.json` (append one new entry at the end; do not change existing entries)
- Modify: `PROGRESS.md` (append one entry)
- Modify: `docs/STATUS.md` (update only this feature's rows)
- Modify: `docs/superpowers/plans/2026-11-28-parchi-date-handoff.md` (mark open items done)

**Interfaces:** none.

- [ ] **Step 1: Run the init script**

Run: `./init.sh`
Expected: pass. If it fails on a dirty tree from work you did not make, stop and report.

- [ ] **Step 2: Append the feature entry as `failing`**

The owner-level check on Redmi `d93c743` against the staging URL is not run yet. The entry stays `failing` until it passes, with evidence listing the unit test count from Task 11 and what is unverified.

- [ ] **Step 3: Append the PROGRESS.md entry**

Include date, AI runtime, what changed, evidence (test command and count), and the next step: owner-level check on Redmi `d93c743`, light and dark, no sound, no real user data.

- [ ] **Step 4: Commit**

```bash
git add FEATURES.json PROGRESS.md docs/STATUS.md docs/superpowers/plans/2026-11-28-parchi-date-handoff.md
git commit -m "docs(parchi): log implementation evidence and set feature failing until owner check"
```

---

## Owner-Level Check (not automated, leave for Vivek)

Run on Redmi `d93c743` against the staging URL, light and dark, phone width, real clicks, no sound, no real user data:

- Create an old-dated Buy and an old-dated Sell with each chip. Check the register, drawer, khata and printed parchi.
- Recount a past day that the new cash reopened.
- Sync the old-dated records and confirm the dates survive.

Until this passes, the feature stays `failing`. Anything not run is listed in `PROGRESS.md`.

## Self-Review

**Spec coverage:** Section 2 decisions map to Tasks 1, 3, 4, 5. Section 3 screen behaviour maps to Tasks 2, 5, 7, 10. Section 4 data rules map to Tasks 1, 3, 4, 6, 8. Section 5 loan cut maps to Tasks 8 and 10. Section 6 register maps to Tasks 0 and 9. Section 7 components all appear. Section 8 testing maps to Task 11 and the owner-level check. Section 9 out-of-scope is not implemented.

**Placeholders:** Test helper names in Task 0 are marked as placeholders to be matched to the existing test file. No other placeholders.

**Type consistency:** `CashDay` is defined once in Task 1 and imported in Task 2. `ParchiDate.parchiTimestamp` and `cashTimestamp` signatures are used identically in Tasks 3, 4, 6, 7. `asOfMillis` replaces `nowMs` in Task 8 only.
