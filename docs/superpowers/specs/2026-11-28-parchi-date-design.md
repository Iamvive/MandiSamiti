# Parchi date for new Buy and Sell slips

Date: 2026-11-28
Status: design approved by Vivek, spec awaiting review

## 1. Goal

The owner can choose the date while creating a Buy (खरीद) or Sell (बिक्री) parchi, mainly to enter a paper parchi that was missed on an earlier day.

Today both flows stamp the current time (`BuyEntryFormState.toBuyEntry`, `SellEntryFormState.toSellEntry`).

## 2. Decisions

| Topic | Decision |
| --- | --- |
| Flows | New Buy and new Sell parchi, including खाते parchi |
| Default | आज (today) |
| Allowed range | Today and the 30 days before it. Older and future dates cannot be picked |
| Editing | The date is not editable on an existing parchi. This is unchanged |
| Cash day | Asked each time the date is old and cash is entered |
| Loan cut interest | Counted up to the parchi date |
| Date field position | First row of the form on both screens |

## 3. Screen behaviour

```
┌ ← नई खरीद / बिक्री पर्ची ───────┐
│ तारीख  [ 26 Nov 2026 ▾ ]        │  highlighted when not आज
│ फ़ोन / नाम / जिंस / भाव ...
│ नकद     ₹10,000                 │
│ नकद कब?  ( 26 Nov )  ( आज )     │  only if old date and cash > 0
│ [ सेव करें ]                      │
└─────────────────────────────────┘
```

- **Date row.** Shows "आज, 28 Nov" by default. Tapping it opens a Material 3 date picker with out-of-range days disabled. An old date is highlighted with theme tokens from `ui/theme/Color.kt`, with an icon and the date text so colour is not the only signal.
- **Cash-day chips.** Two chips: the parchi date and आज. Neither is preselected. Save is disabled, with the reason shown, until one is chosen.
- **Where the chips appear.** Under खरीद advance (अग्रिम) on the Buy entry screen, under the received amount on the Sell entry screen, and under "अभी नकद दें" on the Buy payment screen that follows saving. The payment screen asks again with nothing preselected; on that screen the Save payment action waits for a choice, and "अभी नहीं" stays available.
- **Chips reset.** Changing the parchi date clears the choice. With the date back on आज, or cash at zero, the chips are hidden and cash is dated now.
- **खाते parchi.** Has the date row. It records no cash, so no chips.
- **Language.** Hindi and English strings for the date label, आज, the chip question, the disabled-save reason and the loan-cut message.
- **Discard prompt.** A changed date counts as an unsaved change.
- **Existing parchi.** Edit screens show no date row.

## 4. Data rules

`P` is the parchi timestamp: the picked local calendar day combined with the current local time of day. `C` is `P` when the owner picks the parchi date chip, and the current time when they pick आज.

| Record | Timestamp |
| --- | --- |
| `BuyEntry.entryDate`, `SellEntry.entryDate` | `P` |
| Buy advance cash row, Buy payment-screen cash row | `C` |
| Sell advance cash row | `C` |
| Buy बाकी जमा credit row (`BOOK_ENTRY`) | `P` |
| Loan cut settlements and their `BOOK_ENTRY` rows | `P` |
| `createdAt`, `updatedAt` on every record | current time |

- The form stores the picked day as a local date, with "today" resolved at save time. A form left open over midnight with आज selected saves on the new day.
- The 30-day range is checked again at save, using the device's local time zone. Picker values in UTC milliseconds are converted to a calendar date, never added to a time of day. `EditRepaymentDialog` does the latter and should not be copied.
- Payments made later on an old parchi stay dated at the time they are made.
- Slip numbers stay next in sequence. An old-dated parchi can carry a higher number than a newer one.
- The Sell stock check keeps using current stock.
- The Sell bill-of-supply number and the duplicate-entry guard keep using the current time.

### Effect on the cash drawer

- Cash dated on an earlier day changes that day's totals and every later opening balance. If that day was already counted, it shows as needing a recount. Past days can be recounted in the register.
- The existing मोहरी rule is unchanged: a Buy parchi fully paid in cash on its own date does not reduce the drawer. So an old parchi paid in full with the parchi-date chip does not reduce that day's drawer, while the same payment with आज reduces today's drawer.
- The payment remark "खरीद भुगतान (मोहरी)" is chosen by comparing `entryDate` with the cash row's date. The current code compares `entryDate` with the current time.

## 5. Loan cut on an old date

- Interest is computed as of `P`, both in the Buy form preview (`App.kt`, Buy entry loan section) and in `OfflineFirstBuyRepository.saveBuyCheckout`.
- Only `GIVEN` money loans dated on or before the parchi day are included.
- The cut is turned off when any of the farmer's open or closed `GIVEN` money loans has a non-void repayment on a later calendar day than the parchi. The form shows a short reason and the owner cuts the amount from the khata instead.
- The repository enforces the same rule and rejects the whole save, so a sync arriving between preview and save cannot produce a wrong allocation.
- Changing the date clears any loan cut amount already typed.

## 6. Daily register fix

`DailyRegisterViewModel` builds the day page from cash rows and then adds a second "Buyer payment" line for every Sell parchi with `receivedPaisa > 0`, dated by `entryDate`. Read from the code, a Sell advance therefore appears twice, and a later buyer payment is also counted again on the parchi date. With a separate cash day the two lines could also fall on different days.

Remove that second line, so cash rows are the only source, as they already are for Buy parchi.

This was found by reading the code and has not been reproduced. The first implementation step is a test that shows the duplicate. If it does not, stop and report before changing the register.

One consequence: a Sell parchi with `receivedPaisa > 0` and no cash row (for example, an advance raised by editing a parchi) will stop appearing on the day page. The drawer already ignores it.

## 7. Components

| Unit | Responsibility |
| --- | --- |
| `ParchiDate` (domain, pure) | Range check, building `P` from a local date and the clock |
| `ParchiDateRow` (UI, shared) | Date row and picker |
| `CashDayChips` (UI, shared) | Two-chip choice |
| `BuyEntryFormState`, `SellEntryFormState` | Hold the picked date and cash-day choice, include them in validation, apply `P` |
| `App.kt` save paths, `BuyPaymentScreen` | Date the cash and book rows |
| `OfflineFirstBuyRepository`, `OfflineFirstLendRepository` | Loan cut as of `P` with the guard |
| `DailyRegisterViewModel` | Section 6 |

No database migration and no backend change are expected: `entry_date` and `transaction_date` already exist and sync. If the server turns out to reject or rewrite old dates, stop and report.

## 8. Testing

Per the repo's product testing rule, unit and regression tests are written once the flow is final. The one exception is the reproduction test in section 6.

Automated:

- Range: today and today minus 30 accepted; today minus 31 and tomorrow rejected.
- Local-date handling just after midnight and just before it.
- Each row in the section 4 table, for Buy and Sell, with both chip choices.
- Save blocked until a chip is chosen; chips cleared by a date change.
- Drawer totals for old date with each chip, including the fully paid मोहरी case.
- Loan cut: interest as of `P`, later loans excluded, later repayment blocks the cut, nothing partly saved.
- Editing a parchi keeps its date.
- Day page shows one line per Sell cash row.

Owner-level, on Redmi `d93c743` against the staging URL, light and dark, no sound, no real user data:

- Create an old-dated Buy and Sell parchi with each chip and check the register, drawer, khata and printed parchi.
- Recount a past day that the new cash reopened.
- Sync the old-dated records and confirm the dates survive.

## 9. Out of scope

Editing the date of an existing parchi, dates for udhaar or expense entries, stock as of a past date, renumbering slips and post-dated parchi.
