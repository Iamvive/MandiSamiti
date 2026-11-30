# OTP login with WhatsApp: finish plan (2026-11-30)

Status: outline. Expand each slice into task steps before building it. API and data rules are in `docs/auth-otp-contract.md`.

## Where it stands
| Slice | What | State |
| --- | --- | --- |
| S1 | Contract, schemas, migration `0004_auth_otp`, `OTP_MODE` | PR #69, review fixes pushed (`9cacc1e`) |
| S3 | WhatsApp Cloud API sender and signed webhook | On `feature/otp-login` (#66, #70). Never called Meta live |
| S2 | Code storage, rate limits, pass token, `otp/request` and `otp/verify` | Not built (routes return 501) |
| S4 | Pass checks, device trust, refresh reuse, `mpin/reset`, logout everywhere, `auth_events` | Not built |
| App | Phone, code and MPIN screens, `device_id`, forgot MPIN | Not built. The contract names these S5 and S6; their split is not in the repo |
| Later | S0 key rotation, S9 SMS, `auth_events` purge | Out of scope |

## Order
Base every branch on `feature/otp-login` after #69 is merged into it.

1. **S2** (`backend/app/core/otp_service.py` rewritten, `endpoints/auth_otp.py`): Redis keys and limits exactly as the contract tables; store `code_hmac` only; send through `whatsapp_sender_from_settings`; same response for registered and unknown numbers; 503 when delivery fails. Done when contract tests for both routes pass with the fake sender.
2. **S4** (`endpoints/auth.py`, `auth_otp.py`): single-use pass, `devices` rows and 180-day trust, 5 wrong MPINs force OTP, refresh reuse revokes the family, `mpin/reset`, `logout-everywhere`, `auth_events`, and persist webhook `(wamid, status)`. Check per-IP limiting behind Docker (`TRUSTED_PROXY_IPS`).
3. **App**: screens and error handling for every contract code. `ACCOUNT_EXISTS` leads to login or forgot MPIN. `legacy_reset` goes to the new-MPIN screen. UI follows NGDL, both themes and 390dp.
4. **Rollout**: deploy staging with `OTP_MODE=optional`, test on `d93c743` against the staging URL with a real WhatsApp message, release the app, then `required`. Old builds break only at `required`.

## Needed from Vivek (Meta side)
- Meta app with WhatsApp, a business phone number and its phone number id
- An approved authentication template (name and language code)
- A permanent system-user token, the app secret and a verify token of your choice
- Put them in the server env file only. Staging and prod refuse to start without a real app secret and verify token.

Meta's free test number is enough for development (see PR #66).

## Risk to check before deploying #67
Signup no longer resets a PIN. An account with an empty or unusable hash cannot get a new one until `mpin/reset` (S4) is live. Count such rows in production first.
