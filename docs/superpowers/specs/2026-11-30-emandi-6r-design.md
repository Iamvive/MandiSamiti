# eMandi 6R / 9R auto-fill: design (DRAFT)

Status 2026-11-30: all 4 design sections approved by Vivek; written spec awaiting review. No code written. Nothing sent to the portal.

## Resume here
1. Run `/brainstorming` from this file. Do not re-ask decided questions.
2. Vivek reviews this spec.
3. Then `/writing-plans`. Show Vivek the plan before any code.
4. Work on a branch (repo is on `main`; never push `main`). Add a `FEATURES.json` entry at the end when planning.

Sources: spec doc https://claude.ai/artifact/WXqcTSTum9vfcyWA9qW3RN (Claude Docs; read only partly via search), portal notes and commodity codes in `automations/emandi-form6/SKILL.md`, requirements below.

## Decisions
| Topic | Decision |
|---|---|
| Missing fields (variety, grade, district, crop code) | 6R sheet on "Issue 6R". Variety and grade pre-filled from last used per crop and visibly marked as reused. District remembered per farmer. Portal crop code picked once per crop name. Purchase entry screen unchanged. |
| 6R record storage | New `sixR` table linked to buy entry + lot id, synced to backend (SQLDelight migration 16, sync DTO, backend model, Alembic 0003, staging deploy). |
| Fill engine | Kotlin `FillStateMachine` controls steps; bundled `engine.js` does single actions; server FieldMap is data only. |
| Scope of first spec/plan | Phases 1 to 3 (6R end to end). 9R later. |
| FieldMap delivery | Our FastAPI backend with bundled fallback (no Firebase in the app). |
| Colours | Existing `Mandi*` theme aliases (`packages/ngdl-compose` is not in the Gradle build). |

## Approved: 1. Components and boundaries
- `core-domain`: `Form6Draft`, draft builder (lot + party + shop profile, or list of missing fields), validator, fee calc, `FieldMap`, `FillStateMachine`, `PortalPage` interface (check, set, wait, read, captcha image, confirm).
- `composeApp` commonMain: 6R screens + ViewModel. androidMain: WebView host + `engine.js` implementing `PortalPage`. No business rules in JS. iOS adds WKWebView later.
- `core-database`: sixR table. `core-data`: sixR repository + sync, FieldMap fetch and cache.
- `backend`: sixR sync, GET FieldMap.
- Safety: WebView only opens `emandi.up.gov.in` over HTTPS. Injected CSS containing `url(` or `@import` is rejected. Confirm click is a separate command, only after the native confirm tap, never auto-retried. Dry-run switch on by default blocks it until Vivek approves a real filing. No password stored; no credentials, cookies, tokens or captcha text logged.

## Approved: 2. Data
`sixREntity`, added by `16.sqm`; matching backend model in Alembic 0003:

```
id, shop_id, buy_entry_id, lot_id, farmer_id
status          DRAFT -> SENT -> ISSUED
trade_mandi, seller_details, seller_mobile, district
crop_name, crop_code, variety_code, variety_name, grade_code
weight_grams, rate_paisa_per_quintal
mandi_fee_paisa, cess_paisa
serial_number, sent_at, issued_at
created_at, updated_at, revision, is_deleted, sync_status
```

- At most one live row per lot (`buy_entry_id` + `lot_id`).
- `SENT` = confirm tapped, result not yet read. A portal-reported failure returns the row to `DRAFT`.
- The row keeps values as filed. A later lot weight/rate edit shows "differs from issued 6R".
- Server refuses to move an `ISSUED` row back.
- Pending list is computed: lots of non-void, non-khaate buy entries with no `ISSUED` row.
- Draft builder is pure: (lot, purchase, farmer, shop profile, last choices, today IST) -> complete draft or list of missing fields.
- Last-used defaults come from past 6R rows (no extra storage): newest row (drafts count) for the crop name, ignoring case and extra spaces, fills crop code, variety, grade; newest row for the farmer fills district. New crop or farmer starts blank.
- Fee calc: integers only (paisa, grams, fee rates in basis points), with the 25% reduction and zero-cess rules. Shown once the crop's portal rates are known. Any difference from the portal is highlighted; the row stores the portal's figures. Portal rounding unverified.

## Approved: 3. Fill flow and failures
Check session (expired: login, user types captcha) -> open form -> pre-check all fields -> mandi, date, seller, "Vyapari", crop -> wait for fees -> variety, grade, weight, rate -> read back -> user types captcha -> native confirm "6R जारी करें?" -> write `SENT` locally -> click Save, then "हाँ" -> `ISSUED` (serial) / known rejection: `DRAFT` / anything else: stays `SENT`.

`FillStateMachine` advances one step at a time, each waiting on a page condition with a timeout. The confirm click is never retried. Adds a `sent_at` column to `sixREntity`.

| Failure | Behaviour |
|---|---|
| Field or option missing | Fill nothing; "eMandi form changed, please fill manually"; show portal. |
| Step timeout | Stop; retry reloads the form and starts from the first field. |
| Read-back differs | Red, confirm blocked; retry or finish manually. |
| Fees differ from ours | Highlighted; confirm still allowed. |
| Portal alert (e.g. rate out of range) | Show its text, stop; user fixes the sheet. Never auto-adjust. |
| Session expires before confirm | Log in, refill from the start. |
| Wrong captcha / known rejection | `DRAFT`, refill, new captcha. |

- Dry run on: flow ends at the confirm dialog, nothing clicked, row stays `DRAFT`.
- `SENT` lot shows "Check result" instead of "Issue 6R" on every synced device. The app searches the portal's issued list for the `sent_at` date, skips serials linked to other rows, and shows matches. "This is it" -> `ISSUED` with serial. No match: "Check again" or "Not issued" -> `DRAFT`. No change without the user's tap.
- Unmapped: portal response after a successful save and after a wrong captcha; until mapped, unrecognised = unknown. `SKILL.md` lists a correction page (`SixREditTrader`); the app does not use it.

## Approved: 4. Screens, session, FieldMap, testing, phases
Entry points: each lot on the purchase receipt shows "Issue 6R", its serial, or "Check result"; Home shows a pending count that opens the pending list.

Screens (native Compose, `Mandi*` aliases): 6R sheet; login with portal captcha image; progress, review, captcha, confirm, success, with "Show portal"; check result; pending list (today by purchase date, date picker for earlier days); dry-run switch in Settings (default on, this phone only). An older purchase with no lot data counts as one lot (`lot_id` = buy entry id).

Session: the WebView's own. On redirect to the login page, ask the user to log in before filling. No password saved.

FieldMap: JSON file in the backend repo, served by an authenticated `GET`; changes go through PR and deploy. App caches it and falls back to the bundled copy if the fetch fails, the schema version is unknown or the CSS check fails. Portal host is fixed in app code.

Testing (after the flow is final): unit tests for draft builder, validator, fee calc, state machine with a fake `PortalPage`; migration, sync and `ISSUED` guard tests; `engine.js` against saved portal pages with personal data removed (user logs in to capture, nothing submitted); Redmi `d93c743` on staging, light and dark, dry run on. A real filing only with Vivek's approval.

| Phase | Delivers |
|---|---|
| 1 | Table and sync, draft builder, validator, fee calc, FieldMap |
| 2 | 6R sheet, WebView, login, fill with pre-check and read-back, stop at captcha |
| 3 | Remaining screens, captcha, confirm, result check |

Out of scope: background list sync, running mandi fee total, daily pre-check notification, "remember me", iOS, 9R.

## Clarifications from self-review
- `PortalPage` also has `click` (login submit, issued-list search) and reports page alerts. Confirm stays a separate command.
- Row `id` is derived from `buy_entry_id` + `lot_id`, so two devices cannot create two rows for one lot.
- Server accepts `SENT` -> `DRAFT` only from a revision newer than the stored one. Known limit: a device that has not yet synced a `SENT` row can still start a filing for that lot.
- `SENT` rows are listed in the pending list on every date, including when the purchase is later voided.
- Recognised success: read the serial from the response; if it has none, run the result check.
- Fee amounts round half up to the paisa (portal rounding unverified).
- Variety list: loads from the portal only after crop selection. With no saved list for a crop, the fill pauses after the crop step and shows the live list; the phone saves it (local, not synced) and the sheet offers it next time. The same picker appears if a reused variety is no longer in the live list. The draft builder therefore does not report variety as missing when no list is saved.

## Ledger to 6R mapping
| 6R field | Source | Note |
|---|---|---|
| trade_mandi | `ShopProfile.mandiName` | may be blank; fall back to "Mathura Mandi" |
| dateofissue | today | not `entryDate` |
| vikreta_details | `Party.name` + `village` + district | district missing; `BuyEntry.farmerId` may be a raw name |
| vikreta_mobile | `Party.phone`, else `BuyEntry.vehicleNumber` (holds phone) | optional in app, required by portal |
| trader_type | "t" | |
| crop_code | lot `cropName` (free text) | needs name-to-code map |
| crop_type_code, grade | none | from 6R sheet |
| crop_qty | lot `totalWeightGrams` / 100000 | max 400; accepted decimals unverified |
| crop_rate | lot `ratePaisaPerQuintal` / 100 | |
| EntrySlipNumber | blank | our slipNo is not the mandi's |

- Lots are JSON in `BuyEntry.remarks` after `DATA: `; lot ids survive edits (`BuyEntryFormState.populateFrom`). One 6R per lot. Exclude void and khaate entries. Older entries may lack `DATA:`.
- `grossPaisa` is floored to the rupee; compute fee check from weight x rate. Portal rounding unverified.
- 9R later: buyer licence = `Party.mandiLicense`; vehicle number missing (`SellEntry.vehicleNumber` holds phone); buyer state, vehicle type, stock source, pay type, six_r_id missing.

## Requirements (from Vivek's prompt)
Hard rules
- Never solve, bypass or OCR the captcha. A person types it and confirms each 6R/9R.
- Form 6 issuer is always Vyapari (`trader_type="t"`), never Aadhti.
- Date of issue = today only. End-of-day list of purchases still without a 6R.
- Never submit to the real portal during development without asking Vivek first.
- No password stored by default; any "remember me" is opt-in with Keystore/EncryptedSharedPreferences. Never log credentials, cookies, tokens.
- Native screens use NGDL tokens. Per Feature Velocity Rule: build first, tests once final. Log in FEATURES.json / PROGRESS.md.

Validation: qty 0 to 400 qtl; rate >= 0.1 (2 decimals) and within crop min/max (skip if both 0); mobile exactly 10 digits; seller details 1 to 150 chars; date today.
Fees: amount = rate x qty; mandi fee = amount x fee%; cess = amount x cess%, 0 if `isDirectlicense=="1"`; if `isupmandisthal==1` fee -25% and cess 0; total = fee + cess (amount excluded).
FieldMap (JSON): field names, option codes, fill order, wait conditions, injected CSS.

Fill engine: find by name attribute only; pre-check all fields and options, if anything missing fill nothing and show "eMandi form changed, please fill manually"; set value + input and change events; wait on conditions with timeout, never fixed sleep; read back all values, mismatches in red; stop at captcha. JS platform-neutral.

6R (POST /Traders/add_six_r). Read-only prefilled: book_number, serial_number, mandi_name, mandi_code, trader_name, trader_license_number. Order:
1. trade_mandi (<=50)  2. dateofissue dd/mm/yyyy  3. vikreta_details, vikreta_mobile  4. trader_type "t" (buyer auto-filled, locked)
5. crop_code (90 options); wait for POST /Traders/get_crop_fees and GET /Traders/BindCropTypeDropDown (VarietyCode/VarietyNameEng); set crop_type_code; text also to crop_type, crop_name_eng
6. grade 4 FAQ, 9 Non-FAQ, 10 Grade A (gradename)
7. crop_qty then crop_rate (weight change clears rate and fees; commodity change clears weight, rate, fees; failed fee lookup resets commodity)
8. optional EntrySlipNumber (<=200); ExportType 0
Page calculates crop_amount, mandi_fees (>0), development_cess, total_amount: compare with ours. Captcha: DNTCaptchaText / DNTCaptchaToken / DNTCaptchaInputText. Hidden: IsUpMandiSthal, __RequestVerificationToken. Final popup buttons swapped: "हाँ" sits in the cancel slot and submits; "नहीं" stops. Issued 6R cannot be edited. Issued list /Traders/generated_6R; read serial and save it. Rate out of range raises a JS alert: WebView must handle alerts.

UX (hybrid): WebView hidden; native Compose: login (native form + captcha image from page, script submits real login), progress card (Commodity, Fees, Weight, Rate), review card, captcha image + TextField, confirm dialog "6R जारी करें?", success with serial. "Show portal" toggle for checking or manual fill. Visible WebView: useWideViewPort, loadWithOverviewMode, pinch zoom, zoom buttons hidden, textZoom 100, viewport meta (width=device-width, initial-scale=1, maximum-scale=3), CSS from FieldMap (hide header/nav/footer, single column, 100% widths, 16px inputs, 44px targets), scrollIntoView on focus, adjustResize, native progress bar, native back, no pull-to-refresh.
Session: one portal login at a time (PC login may end it); detect expiry and ask to log in before filling; use the WebView's own session, no request replay.
Background (no captcha, logged in): cache crop fees/min-max and varieties; sync generated_6R / 9R lists into ledger; running mandi fee owed; optional daily form pre-check with notification, no fill or submit.

Phases: 1 drafts, validation, fee calc, FieldMap. 2 WebView, login, 6R fill with pre-check and read-back, stop at captcha. 3 native screens, captcha, confirm, serial sync. 4 9R step 1. 5 9R step 2 after mapping.

9R (/Traders/NineR then /Traders/NineRSubmit). Step 1, no captcha: trade_mandi, dateofissue, buyer_state (u/o), trader_type, crop_code (in stock; CropName), buyer_license_no, kreta_details (<=250), ExportType 0/1, StockTypeCategory (1 Form 6, 2 entry slip, 3/4 processing), PayType 0/1 (only if source 1), vehicle (1 truck to 11 rack), vehicle_no 7 to 50 chars (/Traders/checkvehicleformat). Aadhti locks buyer "NA", one 6R lot; Vyapari multi-select six_r_id; Aadhti + out-of-UP blocked. Lookup GET /traders/get_license_detail_for9R: s/c suspended/cancelled, 1 OK, empty own licence. Vehicle fields only for buyer in own mandi, then mandatory. Stock source 0 refused silently. Step 2 unmapped (six_r_id, crop_weight, rate, SoldQty): TODO.
