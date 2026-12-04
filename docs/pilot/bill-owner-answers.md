# Owner answers: bill round-off and parchi format (2026-12-04)

The aadhat owner answered both questionnaires on 2026-12-04:

- [bill-round-off-questions.md](bill-round-off-questions.md) (12 questions)
- [parchi-format-questions.md](parchi-format-questions.md) (10 questions)

This file records the answers, the decisions, the open items and the build brief.
Claude Code wrote it. Antigravity builds from it.

## 1. Round-off answers

| # | Answer | Decision | Change from today |
|---|---|---|---|
| 1 | B, note "ONLY NORMAL BILL AND CUSTOMER" | Majoori (पल्लेदारी) absorbs the paise. No "Round off" line. | **Open item O1.** The note is not clear. |
| 2 | C | Always round the total **up** to the next full rupee. ₹23,539.40 becomes ₹23,540. | Yes. Today the app rounds half-up. |
| 3 | A, note "2/3 mandi shulk and 1/3 vikas cess" | Mandi shulk keeps its paise. For the register, split the 1.5% into 1.0% mandi shulk and 0.5% vikas cess. | Check `domain/sixr/Form6Fees.kt` first. It already has `mandiFeePaisa` and `cessPaisa`. |
| 4 | A, note "adjust majoori paise" | Each line keeps its paise. Only the total is a full rupee. Majoori absorbs the difference. | Same rule as answer 1. |
| 5 | A | The vyapari khata gets the rounded total. | Follows from answer 4. |
| 6 | B | A customer rate can have paise. | Yes. Today only Bill of Supply allows a decimal rate. |
| 7 | A | On a customer bill, majoori absorbs the paise. | No. This is how the app works today. Only the direction changes (answer 2). |
| 8 | A | A customer Bill of Supply has no mandi shulk. Its total is a full rupee. | No. This confirms today's rule. |
| 9 | B | A kisan rate can have paise. | Yes. Today `BuyEntryFormState.kt` rejects paise. |
| 10 | B | The kisan payment is a full rupee, not a multiple of ₹10. Aadhat (commission) absorbs the paise. | Yes. Today the payment rounds to ₹10. **Open item O2 (direction).** |
| 11 | A | An advance is always a full rupee. | Add a check on the advance field. |
| 12 | A | Do not change old bills. | No data migration. No backfill. |

## 2. Parchi format answers

One rule for all: the app screen, the WhatsApp text and the printed parchi show the same rows.

| # | Answer | Decision |
|---|---|---|
| 1 | A | Kisan parchi: माल की कीमत, one row कुल खर्चा (− ₹665), then शुद्ध देय. No separate आढ़त or पल्लेदारी rows. |
| 2 | A | Do not show a row whose amount is ₹0, in all 3 places. |
| 3 | All 3 places | Show कुल वजन, माल की कीमत, अग्रिम, उधार कटौती, अंतिम देय राशि, नकद भुगतान and बाकी देय in all 3 places. |
| 4 | C | Customer bill: कुल असल राशि, + आढ़त, + पल्लेदारी, + कुल खर्चा (sum of the two), कुल देय राशि. |
| 5 | A, note "mandi shulk above kul kharcha" | Vyapari bill and Bill of Supply: show each charge as a row, then कुल खर्चा. कुल खर्चा includes mandi shulk. |
| 6 | A | Row order on the vyapari bill: मंडी शुल्क, आढ़त, पल्लेदारी, तुलाई, कुल खर्चा. |
| 7 | B | Keep तुलाई as a fixed rate per quintal. **Open item O3:** the owner did not write the rate. |
| 8 | A | One row "मंडी शुल्क (1.5%)". Remove the "कृषक कल्याण उपकर (0.5%)" row and the "मंडी शुल्क एवं उपकर" label. |
| 9 | Name 2 | Use these names everywhere: पल्लेदारी (labour), आढ़त (commission), शुद्ध देय (amount for the kisan), बाकी देय (amount still to pay). |
| 10 | C | Send both the WhatsApp text and a picture of the printed parchi. `shareReceiptImage` exists in `platform/WhatsAppShareManager*.kt` but has no caller. |

Format 4 (split rows plus a subtotal) applies only to the customer bill.
The kisan parchi uses Format A (one row).
The vyapari bill uses split rows plus कुल खर्चा (answers 5 and 6).

Example vyapari bill (example values only):

| Row | Amount |
|---|---|
| कुल असल राशि | ₹20,000 |
| मंडी शुल्क (1.5%) | + ₹300 |
| आढ़त | + ₹400 |
| पल्लेदारी | + ₹60 |
| कुल खर्चा | + ₹760 |
| कुल देय राशि | ₹20,760 |

## 3. Open items (Vivek asks the owner, one at a time)

| ID | Question | Blocks |
|---|---|---|
| O1 | Answer 1 note "ONLY NORMAL BILL AND CUSTOMER". (a) Paise in the rate only on Normal and customer bills, and Bill of Supply to a vyapari goes back to full-rupee rates? (b) Majoori absorbs paise only on Normal and customer bills, and Bill of Supply uses a different rule? | All Bill of Supply to vyapari round-off work |
| O2 | Answer 2 says "always up". The answer 10 example rounds the kisan payment down (₹22,023.26 to ₹22,023). Which direction for the kisan payment? | Kisan payment rounding and the kisan decimal rate |
| O3 | तुलाई rate per quintal. | Only the तुलाई amount. The row stays hidden at ₹0 (answer 2 of the format paper). |

## 4. Build brief for Antigravity

### Scope you can build now (not blocked)

1. **One shared round-off function.** Add it in `core-domain/.../domain/math/`. Input: total in paisa. Output: total rounded **up** to the next 100 paisa, and the difference. Use `Long` paisa only.
2. **Sell, Normal / Khaate / Customer.** Allow paise in the rate (answer 6). Round the total up (answer 2). Majoori absorbs the difference (answer 7). Code: `ui/sell/SellEntryFormState.kt` lines 383-455 and the `allowDecimalRate` gate near line 492.
3. **Customer Bill of Supply.** No mandi shulk. Total is a full rupee, rounded up (answer 8).
4. **Advance.** Reject paise in the advance field (answer 11).
5. **Format, all 3 places.** Make the app screen, `ReceiptHtmlRenderer.kt` (print), `buildFarmerSlipText` (`BuyTransactionReceiptScreen.kt`) and `buildSellBillText` (`SellTransactionReceiptScreen.kt`) show the same rows. Apply format answers 1 to 6, 8 and 9. Hide ₹0 rows.
6. **WhatsApp picture.** Send the text and a picture of the printed parchi (format answer 10). Wire up `shareReceiptImage`.
7. **Labels.** Replace the old names with the Name 2 set in all renderers (41 lines in `composeApp` and `core-domain` use the other names today; check each one).

### Blocked (do not build until Vivek closes the open item)

- Bill of Supply to a vyapari round-off and its decimal rate (O1). Leave the current behaviour in place.
- Kisan decimal rate and the change from ₹10 to ₹1 rounding (O2). Leave the current Buy behaviour in place.
- तुलाई rate (O3). The row stays at ₹0, so it does not show.
- Vikas cess register split (answer 3). First confirm with Vivek whether the Form 6R module (`domain/sixr/Form6Fees.kt`) already covers it.

### Rules

- Branch from `main` after PR #96 merges. If it is not merged, branch from `docs/bill-questionnaires`.
- Do not change old bills (answer 12). No migration that rewrites saved totals.
- Never round mandi shulk. It keeps its paise (answer 3).
- Money stays `Long` paisa. No floating point.
- Per the MandiSamiti feature velocity rule, build first, then add tests when the format is final. Minimum tests: total `% 100 == 0` for each Sell bill type in scope; the round-up example ₹5,277.62 → ₹5,278 with majoori ₹13.58; the renderers produce the same rows for one bill.
- Device test on the staging URL with the Redmi `d93c743`, light and dark theme. Never use `10.0.2.2`. Do not write to real user data.
- Update `PROGRESS.md`, `FEATURES.json` and `docs/STATUS.md` in the same PR. Do not update `hot.md`.
- Do not merge. Do not deploy.
