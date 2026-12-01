# OTP: fixes before S4 (2026-12-01)

Base: `feature/otp-login` at `60d9d18` (backend pytest 342 passed). All five findings must be closed before `OTP_MODE` leaves `off`. Backend only. No deploy is part of this plan.

Run tests with `cd backend && PYTHONPATH=. pytest` on Python 3.11.

## Step 0: PR #76 first

Done 2026-12-01: merged into `feature/otp-login` as `3b90daf` (347 tests on the merged tree). Merge `origin/feature/otp-login` into this branch before Task 1.

[#76](https://github.com/Iamvive/MandiSamiti/pull/76) (Cursor, onto `feature/otp-login`) edits the same config, staging compose, contract and `0004_auth_otp` files. Merge it first, with Vivek's yes.

- Checked: trial merge with `60d9d18` conflicts only in `docs/STATUS.md`. On that tree 346 tests passed and the 1 failure (a fixture left out of the export) passed once the fixture was added. One Alembic head.
- Not done: a full code review of #76.
- It closes none of the five findings.
- Its contract text says codes are HMACed over `phone:purpose:code` and Redis keys use `phone_key`. The S2 code does neither. Task 4 adds both.
- It makes staging and prod refuse `OTP_STATIC_ENABLED=true`, and removes it from the staging compose. Before any deploy, check on the server whether that variable is set (yes or no only).
- It edits `0004_auth_otp` in place. Safe only if no database has applied `0004`; the status board shows no deploy.

## Task 1: refuse OTP_MODE before S4 (finding 5)

Done 2026-12-01 (`e9a5732`).

Today `required` only logs a warning, so `check-phone` returns 410 while passes are not enforced.

- Test first (`tests/test_config.py`): staging and prod settings with `optional` or `required` raise. Update the existing cases that expect them to load. Dev keeps loading all three modes.
- `app/config.py`, `_check_prod_secrets`: replace the final `logger.warning` in the `OTP_MODE != "off"` block with `raise ValueError`. Keep the pepper checks above it, so S4 only deletes the raise.

## Task 2: pass the OTP settings to staging (finding 2)

Done 2026-12-01 (`21ef2b5`). The server `.env.prod` check is still pending.

- Test first: the four names appear in `docker-compose.staging.yml` and in both env examples.
- Compose `api.environment`: `OTP_MODE=${OTP_MODE:-off}`, `AUTH_EVENT_PEPPER=${AUTH_EVENT_PEPPER:-}`, `OTP_PEPPER=${OTP_PEPPER:-}`, `TRUSTED_PROXY_IPS=${TRUSTED_PROXY_IPS:-127.0.0.1,::1}`.
- `.env.staging.example` and `.env.prod.example`: add the four names, peppers empty. Real peppers go only in the server env file.
- From the #76 review: `.env.prod.example` still has `OTP_STATIC_ENABLED=true`, which #76 refuses at boot. Set it to `false`, and check the server `.env.prod` before the first prod deploy.

## Task 3: per-IP limit behind Docker (finding 1)

Code and test done 2026-12-01 (`3577258`). The server observation and the staging access log check are still pending and need Vivek's OK.

Prod publishes `127.0.0.1:8050` behind host Caddy, so the API's peer should be the Docker gateway. It is not trusted, so every user would share one per-IP bucket. This is read from config and not yet observed.

- Observe first (read-only, needs Vivek's OK): the client address in the prod API access log for a request through Caddy, and the subnets already used by `docker network inspect` on the host.
- `docker-compose.prod.yml`: pin the default network, for example subnet `172.30.85.0/24` with gateway `172.30.85.1` (change it if the host already uses it), and set `TRUSTED_PROXY_IPS=172.30.85.1` on `api`.
- Test: the compose gateway equals `TRUSTED_PROXY_IPS`, and `client_ip()` returns the forwarded address when the peer is that gateway.
- Staging publishes `8060` directly with no proxy. Keep the default there and confirm its access log shows real client addresses.
- Deploy note: changing the network needs `docker compose down` then `up` (short outage; keep volumes, never pass `-v`).

## Task 4: bind codes to the device (finding 4) and match #76's key format

Done 2026-12-01.

Today `otp/verify` ignores `device_id`, so anyone who knows a phone number can burn its live code with 5 wrong guesses.

- Design: one live code per device, key `otp:{purpose}:{phone_key}:{device_id}`. A wrong device finds no key, gets `OTP_EXPIRED` and writes nothing. Another device's request no longer replaces the owner's code.
- Rejected: storing `device_id` inside the existing hash. It stops the guessing but another device's resend would still overwrite the owner's code.
- `phone_key = HMAC(OTP_PEPPER, "phone:" + phone)`, used in the code, cooldown and per-phone counter keys. `code_hmac = HMAC(OTP_PEPPER, phone + ":" + purpose + ":" + code)`.
- Files: `app/core/otp_service.py` (`_code_key`, `_send_limits`, `_reserve_send`, `request_code`, `check_code`), `app/api/v1/endpoints/auth_otp.py` (pass `req.device_id` to `check_code`).
- Tests first (`tests/test_otp_service.py`): 5 wrong guesses from device B leave device A's code usable; B's request leaves A's code usable; no Redis key contains the raw phone.
- Guessing stays bounded because every live code costs a send against the per-phone caps.
- Still open: someone can use up a phone's send cap and delay its owner.
- For S4 and the app: send the same `device_id` on request and verify. S4 decides whether the pass is bound to it too.

## Task 5: correct the contract (finding 3)

Done 2026-12-01 (`c571827`).

`docs/auth-otp-contract.md`:

- Signup table, `off` row: "Pass is ignored. An existing phone, legacy hash included, is refused with `ACCOUNT_EXISTS`."
- Redis table and `otp/verify`: new key shape, and a code works only for the `device_id` that requested it.

## Done when

- Full backend pytest passes and `alembic heads` shows one head.
- `PROGRESS.md`, `FEATURES.json` and `docs/STATUS.md` record the evidence.
- PR opened onto `feature/otp-login`. Not merged or deployed without Vivek's yes.
