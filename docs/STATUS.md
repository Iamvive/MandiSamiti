# MandiSamiti status

One board for every agent. If this file and GitHub disagree, GitHub wins. No secrets here.

## Last updated

| When | Who | Basis |
| --- | --- | --- |
| 2026-12-01 | Claude Code (Sonnet 5.5) | Local branch `claude/migration-0005-url`: Postgres 0005 migration test URL fixed, passes on Postgres 16. Backend pytest 412 passed, 1 skipped (SQLite). Not pushed. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | Merged PR #83 (OTP S4) into `feature/otp-login` (`37d99ce`) on Vivek's yes. Not on `main`, not deployed. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | PR #83: prod and staging refuse `SESSION_DAYS=0`. Pytest 412 passed, 1 skipped (SQLite). Not merged, not deployed. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | PR #83: a refresh replay removes device trust only when it ends a live session. Pytest 409 passed, 1 skipped (SQLite). Not merged, not deployed. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | PR #83: a pass now works only on the device that did the OTP. Pytest 407 passed, 1 skipped (SQLite). Not merged, not deployed. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | Pushed `claude/otp-s4` and opened PR #83 into `feature/otp-login` after a rerun: pytest 403 passed, 1 skipped (SQLite). Not merged, not deployed. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | OTP S4 built on local `claude/otp-s4`: backend pytest 403 passed, 1 skipped (SQLite) after the parallel MPIN guess fix. Not pushed, not deployed. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | Pre-S4 OTP fixes (Tasks 1 to 5) built on `claude/otp-pre-s4-fixes`: backend pytest 360 passed. PR #79 merged into `feature/otp-login` (`f10f3a9`), not deployed. The per-IP address behind Docker is not yet observed on a server. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | #76 reviewed and merged into `feature/otp-login`. Not on `main`, not deployed, no device check. Before a prod deploy set `OTP_STATIC_ENABLED=false`; `.env.prod.example` still says `true`. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | #69 (`e78c88e`) and #74 (`108ba66`) merged into `feature/otp-login`, then `main` (`6c0c8c8`) merged into it. Not on `main`, not deployed, no device check. |
| 2026-12-01 | Claude Code (Sonnet 5.5) | #67 merged into `main` (`e00bc17`). `main` then merged into `cursor/receipt-lot-parser-reuse-74ae` (#71, merged later that day as `6c0c8c8`). Not deployed, no device check. |
| 2026-11-30 | Claude Code (Sonnet 5.5) | `claude/otp-s2-request-verify` pushed and opened as PR #74 onto the #69 branch. Backend pytest 342 passed on `3e9f8bc`. Not merged or deployed. |
| 2026-11-30 | Claude Code (Sonnet 5.5) | Branch `claude/otp-s2-request-verify`: OTP slice S2 built, backend pytest 341 passed, local commit only. |
| 2026-11-30 | Grok 4.7, Cursor cloud | Branch `cursor/otp-s1-contract-a5dd`: Goat CTO trust and rate-limit rulings folded into the S1 contract and `0003_auth_otp`. `legacy_reset` revokes every token and clears device trust. Daily OTP cap default 500. |
| 2026-12-01 20:15 IST | Claude Code (Sonnet 5.5) | Local branch `claude/sync-push-fk` (not pushed): a mixed `/sync/push` now saves on Postgres 16. Backend pytest 204 passed. Not merged, not deployed. The 0005 migration test fix waits: that test is not on `main`. |
| 2026-12-01 15:18 IST | Antigravity (Gemini 4 Hydrogen) | Branch `docs/6r-staging-sync`: deployed `main` (`882100c`) to staging (`alembic` `0003_six_r_entries (head)`, 195 pytest + smoke test OK) and verified 6R sync (initial, dry-run, repeat, offline-to-online) on Redmi `d93c743`. `emandi-6r-autofill` stays failing (Settings dry-run subtitle bug, CheckOTP redirect wait, local-only `needs_6r_ids`, dark theme/real filing unverified). |
| 2026-11-30 | Claude Code (Sonnet 5.5) | Local branch `feat/emandi-6r-phase3` (not pushed): 6R finding 1 fixed, `jvmTest`, staging build and pytest 182 pass. No device run. |
| 2026-11-30 | Claude Code (Sonnet 5.5) | Local branch `feat/emandi-6r-phase3` (not pushed): eMandi 6R Tasks 11 and 12 built, `jvmTest` and staging build pass. No device run. |
| 2026-11-30 | Grok 4.7, Cursor cloud | Branch `cursor/receipt-lot-parser-reuse-74ae`: lab slips stay lab slips, and a failed multi-lot load does not rewrite the ledger until a lot field changes. No Redmi check. |
| 2026-11-30 | Grok 4.7, Cursor cloud | Branch `cursor/signup-refuse-existing-account-ab14`: signup refuses an existing phone and does not change the stored PIN. Check-phone treats any existing row as not new. Phone input is normalized before that check. Legacy SHA-256 login still verifies and locks. The owner accepted the account-exists copy. Support call and WhatsApp use one constant. Backend pytest 191 passed. `./gradlew jvmTest` 849 tests, 0 failures. No Redmi check. |
| 2026-11-30 | Antigravity | Branch `docs/emandi-6r-spec` (since merged to main): eMandi 6R Phase 1 (Tasks 1 to 6) built and verified. Models, fee calc, field map, SQLDelight table & repo, sync engine integration, backend models, alembic migration 0003, and fieldmap endpoint. `./gradlew jvmTest` exit 0, pytest 178 passed. Staging deploy pending Vivek approval. `emandi-6r-autofill` failing. |
| 2026-11-30 | Claude Code (Sonnet 5.5) | Branch `docs/emandi-6r-spec` (since merged to main): eMandi 6R spec approved and [plan](superpowers/plans/2026-11-30-emandi-6r.md) written for phases 1 to 3, then approved by Vivek. No code, no tests. `emandi-6r-autofill` failing. |
| 2026-11-30 | Grok 4.7, Cursor cloud | Branch `cursor/receipt-lot-validation-74ae`: receipt lots from remarks are accepted only when the JSON is bounded, the fields are real, and the lot gross matches the ledger. Blank shop phone omits `मो.:`. JVM tests green except a pre-existing close-day UI deadlock when the whole suite shares one process. No Redmi check. |
| 2026-11-30 | Grok 4.7, Cursor cloud | Branch `cursor/receipt-lots-phone-revised-a7b0` merged as PR #65 (`bc497b7`). |
| 2026-11-28 21:30 IST | Claude Code (Haiku 5.5) | Branch `feat/parchi-date` (since merged to main): parchi date built per plan. jvmTest exit 0 (837 test cases, 0 failures). `parchi-date` set to failing until the Redmi `d93c743` staging check passes. |
| 2026-11-28 IST | Claude Code (Sonnet 5.5) | Branch `feat/parchi-date`: parchi date spec approved. Plan not written yet, see [handoff](superpowers/plans/2026-11-28-parchi-date-handoff.md). No code changed, no tests run. |
| 2026-11-28 01:05 IST | Claude Code (Haiku 5.5) | Branch `fix/gaddi-counter-notes-only`: coins removed from close-day counter; gaps under Rs 10 close without reason. jvmTest 473/0 fail, staging assemble OK, Redmi d93c743 light-theme and gap checks done. Dark theme NOT verified, so `close-day-gaddi-counter` is set to failing. Draft PR open, not merged. |
| 2026-11-28 00:48 IST | Antigravity | PR #59 merged to `main`: close-day note counting revamp (Gaddi counter). 11 device checks passed on physical Redmi Note 7 (`d93c743`), contrast ≥ 5.8:1 verified, all jvmTests green. Branch deleted. |
| 2026-11-27 18:49 IST | Antigravity | PR #55 merged to `main` (`8519607`): smart party block for Buy and Sell slips. All 13 device checks passed on physical Redmi Note 7 (`d93c743`). Branch deleted. |
| 2026-11-27 18:49 IST | Antigravity | PR #55 merged to `main` (`8519607`): smart party block for Buy and Sell slips. All 13 device checks passed on physical Redmi Note 7 (`d93c743`). Branch deleted. |
| 2026-11-26 18:21 IST | Claude Code | Branch `mgr/2-backend-only-harden-post-api-v`: added a fixed-window assertion to the upload-limit expiry test. Backend pytest 178 passed. Not pushed, not deployed. |
| 2026-11-26 18:15 IST | Antigravity | Branch `mgr/2-backend-only-harden-post-api-v`: hardened `POST /api/v1/events` with per-shop rate limit (429) and shop existence check (409). Pytest was not run by me. |
| 2026-11-26 16:17 IST | Antigravity | Branch `fix/sentry-flavor-env`: flavor-tagged Sentry `environment` (`staging`/`prod`). Verified test crash on Redmi `d93c743` (`MANDISAMITI-ANDROID-1`), phone scrubbed, `:composeApp:jvmTest` and `:composeApp:installStagingDebug` passed. |
| 2026-11-26 15:24 IST | Claude Code | Branch `fix/deploy-local-files`: backend deploy packaging fix. pytest 172 passed. Staging deploy of `c26af63` ran clean. Production not deployed. |
| 2026-11-26 15:05 IST | Claude Code | PR #47 merged (`d4eec34`), deployed to staging, checked on Redmi `d93c743`. `clickstream-telemetry` passing. Deploy script needs a fix. |
| 2026-11-26 14:06 IST | Claude Code | Branch `feat/telemetry-pipeline`: clickstream telemetry. pytest 169 passed, jvmTest 660 passed, staging APK built. No device check, not deployed. |
| 2026-11-26 13:20 IST | Antigravity | Consolidated `fix/hide-voided-entries-from-ui` (`198dc31`) and `appworx/android-sentry-crash-reporting` (`7400a47`) into PR #45, merged to `main` (`eb35ced`). `./gradlew jvmTest :composeApp:assembleStagingDebug` passed (`BUILD SUCCESSFUL`). Deleted merged local branches. |
| 2026-11-25 IST | Claude Code (cloud) | Branch `appworx/android-sentry-crash-reporting`: opt-in Sentry crash reporting in the Android app. Backend pytest 140 passed. Gradle build and device check not run (no Android SDK in cloud). |
| 2026-11-19 23:10 IST | Antigravity (Claude Sonnet) | Integration branch `integration/open-prs-november` created from `main` (236f2c7). PRs #4, #5, #9, #10, #11 merged cleanly. FEATURES.json: 47 features, 42 passing, 5 failing. PROGRESS.md: all chronological session entries preserved. Plan: `docs/superpowers/plans/2026-11-20-mandi-open-prs-integration.md`. |
| 2026-11-19 21:05 IST | Gemini 3.8 Flash, Antigravity | Staging verification: main 236f2c7 deployed with deploy_staging.sh (pytest 140 passed, migrations and smoke tests passed), alembic current stamped 0001_baseline (head), health/ready confirmed ok. PR #3 (6ed6866) and PR #6 (29170e2) merged. Features alembic-single-baseline and staging-deploy-main-baseline marked passing. |
| 2026-11-19 20:55 IST | Gemini 3.8 Flash, Antigravity | Physical Redmi Note 7 (d93c743) checks passed against staging (http://64.227.142.180:8060). Features udhaar-round-trip-staging, buy-slip-advance-not-pesgi, flat-cards-dashboard-expense (PR #4), and flat-cards-lists (PR #5) verified on device at 392dp in Light + Dark themes and moved to passing. |
| 2026-11-19 18:35 IST | Gemini 3.8 Flash, Antigravity | PR #9 fixup: retook dark void dialog (audit-dark-buylist-void-390.png shasum differs from drawer), generated per-PR light & dark 390dp evidence for #4 (18dbde1) and #5 (33be63c) under throwaway shop 'Vivek Mandi Shop' with zero Omveer Singh & Brothers data. Moved merged #3 (6ed6866) out of Needs device check (noted evidence on e0557fa). Features stay failing until Redmi d93c743 check. |
| 2026-11-19 17:40 IST | Gemini 3.8 Flash, Antigravity | Device checks executed for #3 (e0557fa), #4 (18dbde1), #5 (33be63c) on Android 15 at 390dp in light + dark theme. Features remain failing until dated Redmi d93c743 check. |
| 2026-11-19 16:58 IST | Grok 4.7, Cursor cloud | `main` `f290971`. #7 is merged. Open PRs are #3–#6 and #8. `FEATURES.json`: 36 passing, 5 failing. |

## In flight

| Branch | PR | Agent | State |
| --- | --- | --- | --- |
| `cursor/otp-0005-dedupe-a5dd` | [#77](https://github.com/Iamvive/MandiSamiti/pull/77) | Cursor cloud (Grok 4.7) | Restores `0004_auth_otp` and adds `0005_webhook_dedupe` so a database already at 0004 gets the dedupe table and family backfill. Bad phones are 400. Claude Code added the fix for a database that already has the table. Pytest 351 passed, 1 skipped. Merged to `feature/otp-login` (`df2d326`) on 2026-12-01; not deployed. |
| `claude/otp-0006-six-r-other-serials` | [#82](https://github.com/Iamvive/MandiSamiti/pull/82) | Claude Code | Merged to `feature/otp-login` (`deb9180`) on 2026-12-01. Migration `0006_six_r_other_serials`. Pytest 369 passed, 1 skipped (SQLite). Postgres and server databases unverified. Not deployed. |
| `feature/otp-login` | — | Claude Code | Holds OTP S1 to S4 (#66, #70, #69, #74, #76, #77, #79, #83), #82 and `main` at `83cdf37`. Not on `main`, not deployed. Last backend run before the S4 merge: pytest 412 passed, 1 skipped. App screens not built. `OTP_MODE` stays `off`. |
| `claude/otp-s4` | [#83](https://github.com/Iamvive/MandiSamiti/pull/83) | Claude Code | Merged to `feature/otp-login` (`37d99ce`) on 2026-12-01. OTP S4 enforcement. Pytest 412 passed, 1 skipped (SQLite). Postgres, real Redis, real WhatsApp, device and deploy unverified. |
| `claude/otp-pre-s4-fixes` | [#79](https://github.com/Iamvive/MandiSamiti/pull/79) | Claude Code | Merged to `feature/otp-login` (`f10f3a9`) on 2026-12-01. Pre-S4 OTP fixes, Tasks 1 to 5. Pytest 364 passed, 1 skipped. Not deployed. Server observation for the per-IP limit pending. |
| `cursor/otp-s1-followups-a5dd` | [#76](https://github.com/Iamvive/MandiSamiti/pull/76) | Cursor cloud (Grok 4.7) | Merged to `feature/otp-login` on 2026-12-01. Follow-ups after #69: webhook dedupe on `0004_auth_otp`, bound refresh requires `device_id`, family backfill, check-phone 410 before the body, static OTP refused on staging and prod. Pytest 301 passed. |
| `cursor/otp-s1-contract-a5dd` | [#69](https://github.com/Iamvive/MandiSamiti/pull/69) | Cursor cloud (Grok 4.7) | Merged to `feature/otp-login`. OTP login S1 contract and migration. |
| `cursor/receipt-lot-parser-reuse-74ae` | [#71](https://github.com/Iamvive/MandiSamiti/pull/71) | Cursor cloud (Grok 4.7) | Merged to `main` (`6c0c8c8`) on 2026-12-01. Lot checks on edit forms and stock. Unavailable-detail note. composeApp test fork. Not deployed. No device check. |
| `feat/emandi-6r-phase3` | [#78](https://github.com/Iamvive/MandiSamiti/pull/78) | Antigravity / Claude Code | Merged to `main` via PR #78. Redmi `d93c743` dry-run checks done; `emandi-6r-autofill` stays failing until staging sync and live filing. |
| `cursor/signup-refuse-existing-account-ab14` | [#67](https://github.com/Iamvive/MandiSamiti/pull/67) | Cursor cloud (Grok 4.7) | Merged to `main` (`e00bc17`) on 2026-12-01. Signup returns `ACCOUNT_EXISTS` for a phone that already has an account and leaves the PIN hash, name, and shop unchanged. Check-phone says not new for any existing row. Phone forms are normalized. Legacy SHA-256 login still works and locks. App shows login plus WhatsApp and Call. The owner accepted the copy. Not deployed. No Redmi check. |
| `docs/emandi-6r-spec` | — | Unassigned | Phase 1 (Tasks 1 to 6) and Task 7 capture (issued list parked) merged to main on 2026-11-30. Tasks 8 to 10 not started; no 6R screens yet. Backend not deployed. |
| `cursor/receipt-lot-validation-74ae` | [#68](https://github.com/Iamvive/MandiSamiti/pull/68) | Cursor cloud (Grok 4.7) | Validated receipt-lot parser for buy and sell print and share. Blank shop phone test. No device check. |
| `mgr/2-backend-only-harden-post-api-v` | — | Antigravity | Hardened `POST /api/v1/events` with rate limit and shop existence check. Backend pytest 178 passed (Claude Code, 2026-11-26). Merged to main by pull request; not deployed. |
| `fix/sentry-flavor-env` | — | Antigravity | Ready for review. `android-crash-reporting` passing on Redmi `d93c743`. |
| `fix/deploy-local-files` | this PR | Claude Code | Open for review. `deploy-excludes-local-venv` passing; on staging. |
| `integration/open-prs-november` | — | Antigravity | Integration branch containing PRs #4, #5, #9, #10, #11. Ready for Vivek's review and merge to main. 42 passing / 5 failing. |
| `feat/parchi-date` | — | Claude Code | Built, local only. `parchi-date` failing until the owner-level check on Redmi `d93c743` against staging. |

### Merged into integration/open-prs-november

| Branch | PR | Agent | State |
| --- | --- | --- | --- |
| `cursor/flat-cards-dashboard-expense-4465` | [#4](https://github.com/Iamvive/MandiSamiti/pull/4) | Cursor cloud (Grok) | Merged into integration branch. Redmi evidence: `passing`. |
| `cursor/flat-cards-lists-4465` | [#5](https://github.com/Iamvive/MandiSamiti/pull/5) | Cursor cloud (Grok) | Merged into integration branch. Redmi evidence: `passing`. |
| `antigravity/device-audit-2026-11-19` | [#9](https://github.com/Iamvive/MandiSamiti/pull/9) | Antigravity | Merged into integration branch via PR #11 chain. |
| `antigravity/redmi-device-checks-2026-11-19` | [#10](https://github.com/Iamvive/MandiSamiti/pull/10) | Antigravity | Merged into integration branch via PR #11 chain. |
| `antigravity/staging-deploy-evidence-2026-11-19` | [#11](https://github.com/Iamvive/MandiSamiti/pull/11) | Antigravity | Merged into integration branch. |

## Waiting on Vivek

| Item | Owner | Link | Note |
| --- | --- | --- | --- |
| OTP S4: review and merge | Vivek | [#83](https://github.com/Iamvive/MandiSamiti/pull/83) | Decide on the open review points listed in the PR, then approve or reject the merge into `feature/otp-login`. |
| WhatsApp secrets before this deploy | Vivek | [#70](https://github.com/Iamvive/MandiSamiti/pull/70) | Staging and prod refuse to boot until `WHATSAPP_APP_SECRET` and `WHATSAPP_VERIFY_TOKEN` hold real values. Set them in the env file before deploying this branch. Do not reload `Caddyfile.mandi-api` on the live host until #70 is merged and that deploy is done. |
| eMandi 6R: whether the flow is final (Task 13) | Vivek | `PROGRESS.md` 2026-11-30 finding 1 | Keep dry run on until the device check. |
| Staging deploy script | Vivek | `backend/scripts/deploy_staging.sh` | Fails at migration: exclude `venv/` and add `backend/.dockerignore`. |
| Backend observability go-live | Vivek | [owner actions](product/observability-owner-actions.md) | Telegram ops bot, Sentry backend DSN (`appworkx/mandisamiti-backend`), UptimeRobot monitor on `/health/ready`, digest cron, prod deploy. Code is on `main`, off until set. |
| Merge integration branch to main | Vivek | `integration/open-prs-november` | Merge this branch to main. Contains PRs #4, #5, #9, #10, #11. All conflicts resolved. 42 passing / 5 failing. |
| Close PRs #4, #5, #9, #10, #11 on GitHub | Vivek | — | Once integration branch merges to main, close the individual PRs. |
| Khata filter chips | Vivek | `khata-chips-explained`, `khata-filter-explainer-card` | Both stay failing. The screen is unreachable since Parchi replaced Khata. No product decision yet. |

## Needs review

Owner of these rows: Claude. No review on any open PR.

| Item | Link | What to check |
| --- | --- | --- |
| Buy-slip अग्रिम | [#3](https://github.com/Iamvive/MandiSamiti/pull/3) | Slip cash stays linked. It is not a second way to create a pesgi. |
| Flat cards, Home and Expenses | [#4](https://github.com/Iamvive/MandiSamiti/pull/4) | `MandiCard` only. No new shadow token. |
| Flat cards, lists and drawer | [#5](https://github.com/Iamvive/MandiSamiti/pull/5) | Border replaces elevation. Long-press void still opens. |
| Alembic baseline | [#6](https://github.com/Iamvive/MandiSamiti/pull/6) | Empty database reaches today's schema. Existing databases need the stamp above. |
| Status board after the merge | [#8](https://github.com/Iamvive/MandiSamiti/pull/8) | Confirms #7 is on `main` and #3–#6 are still open. Docs only. |

## Needs device check

Owner of these rows: Antigravity.

Staging URL only. Throwaway shop ("Vivek Mandi Shop"). Light and dark at 390dp. No real user data. Never point a device at `10.0.2.2`. A feature stays failing until a dated Redmi `d93c743` check, or a test run when the feature is tests only.

All open device check features verified on physical Redmi Note 7 (`d93c743`) on 2026-11-19:
- `udhaar-round-trip-staging`: PASSING on Redmi `d93c743` (2026-11-19).
- `buy-slip-advance-not-pesgi`: PASSING on Redmi `d93c743` (2026-11-19).
- PR #4 (`flat-cards-dashboard-expense`, build `18dbde1`): PASSING on Redmi `d93c743` (2026-11-19) in Light and Dark themes (`pr4-home-*-redmi-390.png`, `pr4-expense-*-redmi-390.png`).
- PR #5 (`flat-cards-lists`, build `33be63c`): PASSING on Redmi `d93c743` (2026-11-19) across all 6 screens in Light and Dark themes (`pr5-*-redmi-390.png`).

| Today | Link | What to tap | Status |
| --- | --- | --- | --- |
| Flat cards, Home and Expenses | [#4](https://github.com/Iamvive/MandiSamiti/pull/4) | Flat surface and a 1dp border. No raised card. | Build commit `18dbde1`: PASSING on Redmi `d93c743` (2026-11-19). Home (`pr4-home-light-redmi-390.png`, `pr4-home-dark-redmi-390.png`) and Expenses (`pr4-expense-light-redmi-390.png`, `pr4-expense-dark-redmi-390.png`) verified at 392dp in Light + Dark themes with 1dp border and zero elevation shadows. |
| Flat cards, lists and drawer | [#5](https://github.com/Iamvive/MandiSamiti/pull/5) | Same on buy, sell, parchi, stock, and the drawer. Long-press a buy row: void still opens. | Build commit `33be63c`: PASSING on Redmi `d93c743` (2026-11-19). Buy list (`pr5-buylist-light-redmi-390.png`, `pr5-buylist-dark-redmi-390.png`), Void dialog (`pr5-void-dialog-light-redmi-390.png`, `pr5-void-dialog-dark-redmi-390.png`), Sell list (`pr5-selllist-light-redmi-390.png`, `pr5-selllist-dark-redmi-390.png`), Parchi (`pr5-parchi-light-redmi-390.png`, `pr5-parchi-dark-redmi-390.png`), Stock (`pr5-stock-light-redmi-390.png`, `pr5-stock-dark-redmi-390.png`), and Drawer summary (`pr5-drawer-light-redmi-390.png`, `pr5-drawer-dark-redmi-390.png`) verified at 392dp in Light + Dark themes. Long-press on buy row opens VoidEntryDialog cleanly. |

## Needs deploy

Owner: Vivek. Agents never touch the VPS.

| Item | Link | State |
| --- | --- | --- |
| Baseline stamp & deploy | [#6](https://github.com/Iamvive/MandiSamiti/pull/6) | Deployed on staging. `alembic stamp 0001_baseline` executed, `alembic current` confirms `0001_baseline (head)`. Main `236f2c7` active. Pytest 140 passed. |
| Udhaar sync schema | `udhaar-sync-and-backend-schema` | On `main`. Tests passed. Backend deployed to staging, production not deployed. |
| Offsite backup drill | `offsite-backup-restore-drill`, `backend/scripts/backup_offsite.sh`, `backend/scripts/restore_test.sh` | Scripts are in the repo. Not run on the VPS. Cron not installed. Stays failing. |

## Next up

Top of the list first. Deploy steps stay with Vivek. Name files and variables only. Never copy a secret value.

1. Phase 0, security cleanup.
   - Committed backend database: `backend/mandi_backend.db`.
   - `backend/docker-compose.yml` contains literal `DATABASE_URL`, `SECRET_KEY`, `OTP_STATIC_CODE`, and `POSTGRES_PASSWORD`.
   - `backend/docker-compose.staging.yml` sets `OTP_STATIC_ENABLED` and reads `SECRET_KEY`, `OTP_STATIC_CODE`, and `POSTGRES_PASSWORD` from the environment.
   - Static OTP: `OTP_STATIC_ENABLED` and `OTP_STATIC_CODE` in `backend/app/config.py` and `backend/app/core/otp_sender.py`. [Known issues](docs/pilot/KNOWN-ISSUES.md) already calls them dead code.
   - No CI on pull requests. The repo has no workflow files.
   - Staging is plain HTTP. The pilot needs HTTPS. Agents do not change the server.
2. Pilot, from [the product spec](docs/PRODUCT_SPEC.md).
   - Per-person login. The shop shares one account today.
   - Show who entered what.
   - A galla tally that points at the missing entry.

Still failing, and not in that order: `input-audit-medium-low` (Group A of the core trade screens is unfinished).

## Parked / dropped

| Item | Reason |
| --- | --- |
| Grain udhaar | Out of the money udhaar rewrite. `GrainLendEntry` and `LendEntryScreen` stay, and the new Udhaar screens do not link to them. [Plan](docs/superpowers/plans/2026-11-16-udhaar-rewrite-plan.md). |
| Taken pesgi | The add sheet has no taken pesgi. The toggle is only on उधार दिया. [Task 15 brief](docs/superpowers/plans/2026-11-19-udhaar-task15-pesgi-toggle-brief.md). |
| Create-pesgi on the buy slip | A buy-slip अग्रिम is slip cash, not a new pesgi. Pesgi is created only on the Udhaar add sheet. [#3](https://github.com/Iamvive/MandiSamiti/pull/3). |

## Known risks

- #3, #4, #5, and #6 conflict with each other, and with the status-board entry now on `main`, on `PROGRESS.md`. They also conflict with each other on `FEATURES.json`. Keep all new rows.
- A staging upgrade after #6, without `alembic stamp 0001_baseline`, tries to recreate tables that already exist.
- The backend database and compose secrets are in git. Do not print them. A history rewrite needs Vivek.
- Recent udhaar tasks were marked passing from emulator walks. The passing rule for a device feature is a dated Redmi `d93c743` check.
- `docs/PRODUCT_SPEC.md` sections 2 to 5 are still open.

## Last handover

Each agent owns only their block.

### Cursor cloud (Grok 4.7) — OTP S3 review fixes

Done: 2026-11-30, follow-up on `feature/otp-login` after #66 (`ea3decc`). The webhook rejects a missing or oversized body (256KB) before buffering. Caddy applies 256KB only to `/api/v1/webhooks/*` and 10MB to the rest of the site, so a sync push is not cut off. Staging and prod refuse to boot until `WHATSAPP_APP_SECRET` and `WHATSAPP_VERIFY_TOKEN` are real. Set those in the env file before deploying this branch. Do not reload `Caddyfile.mandi-api` on the live host until #70 is merged and that deploy is done. Staging sets `APP_ENV=staging` and an empty `WHATSAPP_SENDER`. A fake or console sender refuses to boot on staging or prod. Deployed envs also refuse placeholder webhook secrets, and a `whatsapp` sender needs a real token, phone number id, and template. Recipients must be `91[6-9]` plus 9 digits. Codes must be 6 digits. A malformed signature is 401. Callers must not auto-retry after a timeout.

Verify: `cd backend && PYTHONPATH=. pytest`. 259 passed on Python 3.12 and 3.11.

Next: leave [#70](https://github.com/Iamvive/MandiSamiti/pull/70) open against `feature/otp-login`. S4 still waits on Goat CTO.

### Cursor cloud (Grok 4.7) — OTP slice S3

Done: 2026-11-30, WhatsApp Cloud API sender (`app/core/whatsapp_sender.py`) and signed delivery webhook (`GET/POST /api/v1/webhooks/whatsapp`). Fake or console sender is selected with `WHATSAPP_SENDER` and is refused when `APP_ENV` is staging or prod. Not wired to login, tokens, or MPIN. No new table. `feature/otp-login` was created from `origin/main` `bc497b7b` and pushed with no commits of its own. This slice's PR is [#66](https://github.com/Iamvive/MandiSamiti/pull/66), targeting that branch.

Verify: `cd backend && PYTHONPATH=. pytest`. 216 passed on 2026-11-30.

Next: leave the PR open. S4 may call `whatsapp_sender_from_settings` after Goat CTO signs the auth model. Meta test-number steps are in the PR body.

### Cursor cloud (Grok 4.7)

Done on `cursor/otp-s1-followups-a5dd`: follow-ups after #69. Webhook dedupe is in `0004_auth_otp` (0003 is the 6R migration). A bound refresh without `device_id` is rejected. A null `family_id` is stamped on rotate and backfilled. `check-phone` returns 410 before reading the body. Staging and prod refuse `OTP_STATIC_ENABLED`. Backend pytest 301 passed.
Done on `cursor/signup-refuse-existing-account-ab14`: `POST /api/v1/auth/signup` refuses a phone that already has an account (`409`, code `ACCOUNT_EXISTS`) and does not change that user's PIN hash, name, or shop. Check-phone returns not-new for any existing row. `+91`, spaces, and other digit forms normalize to the same number. Login still accepts a legacy SHA-256 PIN and locks it after repeated wrong PINs. The register screen shows the accepted copy plus Login, WhatsApp, and Call. The support number lives in `MandiSupport`.

Verify: `cd backend && pytest` (191 passed) and `./gradlew jvmTest` (849 tests, 0 failures). Not deployed. No Redmi `d93c743` check.

Done on `cursor/receipt-lot-parser-reuse-74ae`: lab slips (lab value and base value, bags may be 0) pass the lot check and stay in lab mode on edit. If remarks lots fail validation, the form shows a flat line but does not rewrite gross, net, bags, weight, or remarks until a lot field changes, and that state is not an unsaved change. Stock still splits a valid sell `DATA` suffix by crop.

Verify: `./gradlew jvmTest`. 863 tests, 0 failures (composeApp 508, core-domain 132, core-data 210, core-database 13). No Redmi `d93c743` check.

PR #68 is on `main` (`fedc81f`).

Still open from earlier (not this branch): Parchi-to-Khata back navigation, committed `backend/mandi_backend.db`, compose secrets, static OTP, and pull-request CI.

### Claude

2026-11-30, `claude/otp-s2-request-verify`: S2 built and tested with the fake sender (341 passed). Sentry stack locals are off (342 passed). Pushed as PR #74 (merged into `feature/otp-login` on 2026-12-01), no real Redis or WhatsApp run. Before S4 ships: check per-IP limits behind Docker.

Done: 2026-11-30, eMandi 6R Tasks 11 and 12 on local `feat/emandi-6r-phase3` (`1443a1f`, `1cadb40`). Finding 2 and the login check fixed in `7b339a0`. Finding 1 fixed the same day. Next: Vivek decides whether the flow is final. Verify: `./gradlew jvmTest :composeApp:assembleStagingDebug`.

Done: 2026-11-18, Task 12. Udhaar direction, kind, receiver, and cash `lend_id` sync both ways (`0008_udhaar_fields`). Tests passed. Not deployed. `udhaar-sync-and-backend-schema` stays failing until Vivek deploys and a device sync is checked.

Done: 2026-11-26, clickstream telemetry on `feat/telemetry-pipeline`. Verify: `cd backend && pytest`, then `./gradlew jvmTest :composeApp:assembleStagingDebug`. Merged as PR #47, deployed to staging and checked on Redmi on 2026-11-26. Open follow-ups: deploy script fix, per-shop upload limit, 500 when the shop row is missing.

Done: 2026-11-26, deploy packaging fix on `fix/deploy-local-files`. Verify: `cd backend && pytest`. `deploy_staging.sh` ran end to end on staging. Next: review and merge.

Done: 2026-11-26, review fixes on `mgr/2-backend-only-harden-post-api-v`. Verify: `cd backend && pytest`. Accepted by Vivek and sent to main by pull request. Next: staging check.

Done: 2026-11-30, eMandi 6R plan on `docs/emandi-6r-spec`. Vivek approved the plan and its six choices the same day. Next: Antigravity builds from the plan index, stopping after each phase. Vivek's yes is still needed for the portal page capture (Task 7), the staging deploy after Task 6, and any real filing.

### Antigravity

Done: 2026-11-30, eMandi 6R Phase 2 (Tasks 8 to 10) on branch `feat/emandi-6r-phase2-tasks8-10`. Applied `ReceiptLotParser` check to `SixRLots.of`. Created `PortalPage.kt` and `FillStateMachine.kt` (Task 8), `engine.js` asset and `PortalHost` with WebView and session clear (Task 9), and `SixRViewModel.kt`, `SixRScreen.kt`, `SixRLotActions.kt`, `Screen.SixR` route and `BuyTransactionReceiptScreen` entry point (Task 10). Verified with `./gradlew :core-domain:jvmTest :core-data:jvmTest :composeApp:compileKotlinJvm :composeApp:compileStagingDebugKotlinAndroid :composeApp:assembleStagingDebug`. APK verified to contain `assets/emandi/engine.js`. Next: Task 11 and Phase 3 (findings 1 and 2 to be resolved before Task 11).

### Codex

Done: 2026-11-16, udhaar rewrite Tasks 0 and 1. No open Codex PRs. Udhaar model in `docs/decisions/2026-11-16-udhaar-model.md`.

### Antigravity

Done: 2026-11-30, eMandi 6R Phase 1 (Tasks 1 to 6) on `docs/emandi-6r-spec`:
- Built: models, draft builder, fee calculation, validator, field map model & safety checks, bundled field map, SQLite tables (`sixREntity`, `sixRLocalEntity`), `OfflineFirstSixRRepository`, sync client/engine integration, backend `SixREntry`, alembic migration `0003_six_r_entries`, backend sync push/pull, and `GET /api/v1/emandi/fieldmap`.
- Verification: `./gradlew jvmTest` exit 0; backend `PYTHONPATH=. .venv/bin/pytest` 178 passed (including `test_migrations.py`).
- Commits: `d6cbc01`, `1eaffef`, `d34d9f3`, `7973528`, `c688f4a`, `52ab941`.
- Next: Vivek logs in to the eMandi portal for Task 7 (portal page capture / selectors); Vivek runs staging deploy for backend migration 0003.

Done: 2026-11-26, on `mgr/2-backend-only-harden-post-api-v`: per-shop upload limit and the missing-shop 500 follow-ups from clickstream telemetry are addressed. Backend pytest 178 passed (Claude Code, 2026-11-26). Not checked on staging.

Done: 2026-11-19, Tasks 1-4 complete.
- PR #9 fixup: void dialog screenshot retaken, per-PR Redmi evidence organized, docs corrected (commit `ea5632d`).
- PR #10: Physical Redmi Note 7 (d93c743) audit — `udhaar-round-trip-staging`, `buy-slip-advance-not-pesgi`, flat cards #4/#5 all verified passing with 23 hardware screenshots (commit `a4cade9`).
- PR #11: Live staging deploy evidence, alembic baseline confirmed `0001_baseline (head)` (commit `a70a2fc`).
- Integration branch `integration/open-prs-november` created: PRs #4, #5, #9, #10, #11 merged, all conflicts resolved, 47 features (42 passing / 5 failing).

Next (Antigravity incharge while Grok is on leave):
1. Push `integration/open-prs-november` to remote for Vivek's review and merge.
2. Execute Grok's queue: navigation fix → security hygiene → CI workflow → pilot features.
3. Verify 725+ JVM tests and 140 Pytest tests pass on the integration branch before each PR.
