# OTP login with WhatsApp: finish plan (2026-11-30)

Status: outline. Expand each slice into task steps before building it. API and data rules are in `docs/auth-otp-contract.md`.

## Where it stands
| Slice | What | State |
| --- | --- | --- |
| S1 | Contract, schemas, migration `0004_auth_otp`, `OTP_MODE` | Merged as #69, then #76. Dedupe and family backfill are `0005_webhook_dedupe` because `0004` had already landed |
| S3 | WhatsApp Cloud API sender and signed webhook | On `feature/otp-login` (#66, #70). Never called Meta live |
| S2 | Code storage, rate limits, pass token, `otp/request` and `otp/verify` | Built on `claude/otp-s2-request-verify`, tests with the fake sender, not pushed |
| S4 | Pass checks, device trust, refresh reuse, `mpin/reset`, logout everywhere, `auth_events` | Not built |
| App | Phone, code and MPIN screens, `device_id`, forgot MPIN | Not built. The contract names these S5 and S6; their split is not in the repo |
| Later | S0 key rotation, S9 SMS, `auth_events` purge | Out of scope |

## Order
Base every branch on `feature/otp-login` after #69 is merged into it.

1. **S2** (`backend/app/core/otp_service.py` rewritten, `endpoints/auth_otp.py`): Redis keys and limits exactly as the contract tables; store `code_hmac` only; send through `whatsapp_sender_from_settings`; same response for registered and unknown numbers; 503 when delivery fails. Done when contract tests for both routes pass with the fake sender.
2. **S4** (`endpoints/auth.py`, `auth_otp.py`): single-use pass, `devices` rows and 180-day trust, 5 wrong MPINs force OTP, refresh reuse revokes the family, `mpin/reset`, `logout-everywhere`, `auth_events`, and persist webhook `(wamid, status)`. Check per-IP limiting behind Docker (`TRUSTED_PROXY_IPS`).
3. **App**: screens and error handling for every contract code. `ACCOUNT_EXISTS` leads to login or forgot MPIN. `legacy_reset` goes to the new-MPIN screen. UI follows NGDL, both themes and 390dp.
4. **Rollout**: deploy staging with `OTP_MODE=optional`, test on `d93c743` against the staging URL with a real WhatsApp message, release the app, then `required`. Old builds break only at `required`.

## S2 task steps

Both routes keep returning 501 `NOT_IMPLEMENTED` while `OTP_MODE=off`. `channel=sms` stays 400 in every mode.

- [x] 1. Write route tests first in `backend/tests/test_otp_service.py` (replaces the old `OtpService` tests). Cover both contract error tables, the account table, every limit key, and concurrency. Run them and see them fail on the 501 stubs.
- [x] 2. `otp_service.request_code`: build the sender (unavailable means 503, nothing spent), take `otp_cooldown:{phone}` with `SET NX`, then increment every window counter in one transaction. If any is over its cap, undo the increments and the cooldown and answer 429 with the code and `retry_after_s` of the limit that lasts longest.
- [x] 3. Send one 6-digit code with no retry. On `WhatsAppSendError` answer 503 and store nothing, so an earlier live code still works. The cooldown and counters stay spent, because Meta may have accepted the message.
- [x] 4. After a send, replace `otp:{purpose}:{phone}` with `code_hmac`, `fails=0`, `wamid`, TTL `OTP_EXPIRE_SECONDS`.
- [x] 5. `otp_service.check_code`: `WATCH` the code key, compare HMACs in constant time, then delete (match or last attempt) or add one to `fails`. No key means `OTP_EXPIRED` and nothing is written.
- [x] 6. `auth_otp.py`: client IP from `client_ip()` over every `X-Forwarded-For` header. `request` never reads the database. `verify` applies the account table after the code is correct, sets `phone_verified_at` on an existing user, and stores `auth_pass:{jti}`.
- [x] 7. Run the full backend pytest. Update the contract notes, `PROGRESS.md`, `FEATURES.json`, `docs/STATUS.md`. Commit locally.

Not in S2: `auth_events` writes, pass consumption, device rows (all S4).

Done 2026-11-30: `cd backend && PYTHONPATH=. pytest` 341 passed.

## Needed from Vivek (Meta side)
- Meta app with WhatsApp, a business phone number and its phone number id
- An approved authentication template (name and language code)
- A permanent system-user token, the app secret and a verify token of your choice
- Put them in the server env file only. Staging and prod refuse to start without a real app secret and verify token.

Meta's free test number is enough for development (see PR #66).

## Risk to check before deploying #67
Signup no longer resets a PIN. An account with an empty or unusable hash cannot get a new one until `mpin/reset` (S4) is live. Count such rows in production first.
