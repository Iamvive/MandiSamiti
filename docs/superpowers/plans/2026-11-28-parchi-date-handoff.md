# Handoff: parchi date (2026-11-28, Claude Code)

## Done
- Spec approved by Vivek on 2026-11-28, including the register fix and the मोहरी behaviour: `docs/superpowers/specs/2026-11-28-parchi-date-design.md`.
- Branch `feat/parchi-date`, local only, not pushed. No app code changed, no tests run.

## Open
1. Done: plan written at `docs/superpowers/plans/2026-11-28-parchi-date.md`.
2. Done: implementation built on `feat/parchi-date` by Claude Code (Haiku 5.5). Log in `PROGRESS.md` (2026-11-28 21:30 IST).
3. Open: owner-level check on Redmi `d93c743` against staging, light and dark. `parchi-date` stays failing until it passes.
4. Open: drawer totals test with the मोहरी case (spec 8) is not written yet.

## Code map (read on `main` at `add985c`)

Paths: `UI` = `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti`, `DOMAIN` = `core-domain/src/commonMain/kotlin/com/appwork/mandisamiti/domain`, `REPO` = `core-data/src/commonMain/kotlin/com/appwork/mandisamiti/data/repository`.

| What | Where |
| --- | --- |
| Buy entry stamp, `entryDate = existingEntry?.entryDate ?: now` | `UI/ui/buy/BuyEntryFormState.kt` 403-456 (`toBuyEntry`, takes a `Clock`) |
| Sell entry stamp, `entryDate = now`, no `Clock` parameter | `UI/ui/sell/SellEntryFormState.kt` 400-460 (`toSellEntry`) |
| Entry screens, `performSave` | `UI/ui/buy/BuyEntryScreen.kt` ~176, `UI/ui/sell/SellEntryScreen.kt` ~192 |
| Buy loan preview, uses `now` | `UI/App.kt` 595-632 |
| Buy save, advance cash row | `UI/App.kt` 647-687 |
| Buy payment screen route and cash and credit rows (only reached after a new Buy save, line 683) | `UI/App.kt` 692-780, `UI/ui/buy/BuyPaymentScreen.kt` |
| `isTodaySlip` remark logic | `UI/App.kt` 711 |
| Sell save, advance cash row | `UI/App.kt` ~975-1000 |
| Loan cut, settlements dated `now` | `REPO/OfflineFirstBuyRepository.kt` `saveBuyCheckout` ~79-205 |
| Open loan and interest query (`nowMs`) | `REPO/OfflineFirstLendRepository.kt` 562-593 |
| Edit keeps original date | `editBuyEntry` / `editSellEntry` in the same repos |
| Day page, duplicate Sell line to remove after reproducing | `UI/ui/register/DailyRegisterViewModel.kt` 258-304, line 282 |
| Cash row filter set | `UI/ui/register/DrawerPresentation.kt` 29 |
| Drawer and मोहरी rule | `DOMAIN/cash/CashDrawer.kt` 40-100 |
| Existing picker (do not copy its millis arithmetic) | `UI/ui/ledger/EditRepaymentDialog.kt` 60-100 |

`CashTransaction.paymentMode` defaults to `CASH`. Existing `BuyLoanCutTest` may need updating once settlements are dated by `entryDate`.

Repo rules that bind the plan: `CLAUDE.md` (branch and PR only, tests after the flow is final, staging URL for device tests, `FEATURES.json` entry appended at the end, `docs/STATUS.md` rows).
