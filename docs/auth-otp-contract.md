# OTP login contract (slice S1)

This is the frozen API and data contract for OTP login. App slices S5 and S6, and backend slices S2 and S4, build against it.

S1 ships the schemas, the error codes, migration `0004_auth_otp`, and `OTP_MODE`. It does not send WhatsApp messages and it does not enforce pass tokens. A valid call to the new routes returns **501** `NOT_IMPLEMENTED` until the owning slice lands. `NOT_IMPLEMENTED` is not a production code.

`OTP_MODE` defaults to `off`, which keeps today's MPIN behaviour. Move to `optional` only after S4 is deployed and the rollout checks pass.

The WhatsApp sender and the webhook are slice S3. This contract does not define them.

## What changed

```mermaid
sequenceDiagram
    participant App
    participant API
    participant Redis
    participant WhatsApp
    App->>API: POST /otp/request
    Note over API: Same response whether or not the phone is registered
    API->>WhatsApp: send 6-digit code
    alt WhatsApp is down
        API-->>App: 503 OTP_DELIVERY_UNAVAILABLE
    else sent
        API-->>App: 202 resend_after_s and expires_in_s
    end
    App->>API: POST /otp/verify
    API->>Redis: compare HMAC, single use
    API-->>App: pass_token scoped to a purpose
    App->>API: signup, login, or mpin/reset with the pass and device_id
    API-->>App: refresh token bound to that device family, session ends 30 days after sign-in
```

```mermaid
sequenceDiagram
    participant Device
    participant API
    Device->>API: POST /refresh with an already-rotated token
    API->>API: revoke that device's token family
    API->>API: auth_event refresh_reuse
    API-->>Device: 401 REFRESH_REUSE
    Note over Device: If a live session ended, next login on this device is OTP plus MPIN
```

## Decisions applied

- OTP is required for signup, a new device (OTP and MPIN), forgot-MPIN, and a legacy-PIN reset. A known device sends MPIN only, while its trust window is open.
- With `OTP_MODE` not `off`, a session ends 30 days after sign-in (`SESSION_DAYS`), and rotation keeps that end. `off` keeps 90 days. The refresh JWT still expires after 90 days. Refresh tokens rotate on use and are bound to a device id. Reuse revokes that device's family. It clears trust on that device only when it ends a live session. Forgot-MPIN, legacy reset, and logout-everywhere each revoke every refresh token for the user and clear `trusted_at` on every device.
- An expired refresh is not replaced. The client calls login and passes a fresh MPIN. The server does not mint a refresh on its own.
- Access, refresh, and pass tokens carry `kid` in the JWT header and in the payload. Key rotation itself is slice S0. S1 still verifies with the single `SECRET_KEY`.
- `auth_events` stores phone and IP as HMAC-SHA256 with `AUTH_EVENT_PEPPER`. Retention is 180 days. The purge job is a later slice. The table never stores an OTP or an MPIN.
- Signup, new device, and both resets fail closed when WhatsApp is down. The Play-review number comes from `OTP_REVIEW_PHONE` only. `check-phone` stays for old builds until `OTP_MODE=required`.

## Deviations

1. Purposes are `signup`, `new_device`, `forgot_mpin`, and `legacy_reset`. The canvas used one `mpin_reset` purpose. `forgot_mpin` and `legacy_reset` share the same revoke-all rule. Refresh reuse revokes that device's family only. Forgot-MPIN, legacy reset, and logout-everywhere revoke every refresh token for the user.
2. `check-phone` is unchanged while `OTP_MODE` is `off` or `optional`. It returns 410 `CHECK_PHONE_RETIRED` only when mode is `required`. Old builds still call it. Enumeration resistance for new builds is the identical `otp/request` response, and `is_new_user` only after a correct code.
3. Client IP is taken from `X-Forwarded-For` only when the socket peer is in `TRUSTED_PROXY_IPS`. The address used is the right-most hop that is not itself a trusted proxy, because Caddy appends and a client can prepend a fake address. `X-Real-IP` is ignored. Per-IP limits are best-effort. The limits that matter are per phone and per device.
4. After a session ends, a known device calls login and passes a fresh MPIN. Trust lasts 30 days from `trusted_at` (`DEVICE_TRUST_DAYS`), the last OTP on that device. Past that, the next login is OTP plus MPIN in `required`. In `optional`, MPIN alone still works. S4 does not mint a refresh from an expired token.
5. Refresh reuse (family revoke, clear `trusted_at`, set `otp_required_at`, `auth_event`) is specified here and implemented in S4. S1 still answers a replay with 401 and the string detail `INVALID_REFRESH`, and it does not revoke sibling tokens.
6. There is no Play-review code in config. `OTP_REVIEW_PHONE` is an allowlisted number. It still has to pass OTP. WhatsApp down fails closed for that number too.
7. SMS is accepted in the schema and rejected with `CHANNEL_UNAVAILABLE` until slice S9.
8. S2 replaced `app/core/otp_service.py`. It enforces the limits below. They default on. Prod and staging reject 0.
9. `OTP_GLOBAL_DAILY_CAP` defaults to 500. That number is a placeholder pending owner decision.
10. In `off` mode a refresh replay still answers the string `INVALID_REFRESH`, nothing is revoked, and no `auth_events` row is written.
11. A device is trusted only when a pass was used (signup, new device, or reset). In `optional` mode a signup without a pass creates an untrusted device row.
12. `login_pass` is checked before the MPIN and consumed only after a correct MPIN. The fifth wrong MPIN on that device deletes it.
13. A successful `mpin/reset` clears the 24 hour `mpin_fail` lock for that phone.

## OTP_MODE

| Mode | signup / login | otp routes | check-phone |
| --- | --- | --- | --- |
| `off` (default) | Today's behaviour. `signup_pass` and `login_pass` are ignored. `device_id` is stored when the client sends it. | `otp/request`, `otp/verify`, and the S4 stubs return 501. | `is_new_user` as today. |
| `optional` | S4 enforces a pass when the client sends one. A missing pass still works, so old builds keep working. Signup refuses an existing phone in every mode. | S2 sends codes. | Unchanged. |
| `required` | Signup needs a `signup` pass. An unknown device needs a `new_device` pass and the MPIN. A known device needs the MPIN only. `device_id` is required. A legacy hash changes its MPIN only through `/mpin/reset`. | S2 sends codes. Delivery failure is 503. | 410 `CHECK_PHONE_RETIRED`. |

S1 implements the `check-phone` row now. Pass enforcement and the trust rules below are S4. Leave the flag `off` until S4 is deployed. Staging and prod boot with `optional` or `required` only when both peppers are set and differ.

## Known device

S4 decides this. S1 stores the columns.

A device is known, and login is MPIN only, when all of these hold:

- `trusted_at` is set
- `revoked_at` is null
- `otp_required_at` is null
- `trusted_at` is within `DEVICE_TRUST_DAYS` (30) of now

Anything else is OTP plus MPIN when `OTP_MODE=required`.

| Event | Effect |
| --- | --- |
| Signup, or OTP plus MPIN on this device | Set `trusted_at` and `last_login_at` to now. Set `mpin_fail_count` to 0 and clear `otp_required_at`. |
| MPIN success on a device that is already known | Set `last_login_at` to now and `mpin_fail_count` to 0. Leave `trusted_at` as it is. |
| 5 wrong MPINs on this device (`DEVICE_MPIN_FAILS_BEFORE_OTP`, column `mpin_fail_count`) | S4 counts each try in `mpin_fail_count` before the MPIN is checked, resets it to 0 on a successful login, and at the fifth wrong MPIN sets `otp_required_at`. The phone lock counts the same way, so parallel tries cannot pass either limit. A try with a valid pass is bounded by the phone lock only. The next login on that device is OTP plus MPIN. S4 ships behaviour tests for the increment, the reset, and the fifth failure. The Redis phone lock at 10 (`ACCOUNT_LOCKED`, 24 hours) stays as the account-wide lock. Both counters apply. |
| 30 days since `trusted_at` | Trust has ended. S4 clears `trusted_at` when it enforces this. The next login is OTP plus MPIN in `required`. |
| A pass is used on this device | Also clear `revoked_at` and `revoked_reason`. |
| Refresh token expires | Return `INVALID_REFRESH`. Do not mint a new refresh. The client calls `POST /login` and passes a fresh MPIN. OTP is required only when the device is no longer known. |
| Refresh-token reuse | Revoke that device's family (`revoked_reason` `reuse`). If that ended a live token, clear `trusted_at` on that device and set `otp_required_at`. Always write `auth_event` `refresh_reuse`. |
| Forgot-MPIN | Revoke every refresh token for the user (`revoked_reason` `forgot_mpin`). Clear `trusted_at` on every device. Then issue a new session for the device that finished the reset, and set `trusted_at` and `last_login_at` on that device only. |
| Legacy reset | Same as forgot-MPIN, with `revoked_reason` `legacy_reset`. Every existing refresh token is revoked. `trusted_at` is cleared on every device, then set again only on the device that completed the reset. |
| Logout everywhere | Revoke every refresh token (`revoked_reason` `logout_everywhere`). Clear `trusted_at` on every device. No new session. |
| Logout of one device | Revoke the presented token only (`revoked_reason` `logout`). Leave `trusted_at` so the next login on that device can be MPIN only. |

`REVOKE_ALL_REASONS` in `app/schemas/auth.py` is `forgot_mpin`, `legacy_reset`, and `logout_everywhere`.

## Phone and device id

Stored phones stay 10 digits, matching `^[6-9]\d{9}$`. Add `91` only when calling Meta. New OTP bodies accept `+91` and spaces and normalize to 10 digits. A bad phone, purpose, channel, code, or device id on the new routes is **422** (FastAPI validation), not a handler code.

`device_id` is generated once on the device. 8 to 64 characters, `[A-Za-z0-9_-]+`.

`is_new_user` keeps today's meaning: no user row, or the MPIN hash is not bcrypt. It is returned only from `otp/verify`, after the code is correct.

## Endpoints

Base path `/api/v1/auth`. Error bodies on the new routes are `{"detail": {"code": "...", "retry_after_s": 60, "attempts_left": 4, "message": "try again shortly", "slice": "S2"}}`. Omit fields that do not apply.

Existing login and signup keep their current shapes: `INVALID_PHONE` is a string detail, and `MPIN_INVALID` / `ACCOUNT_LOCKED` / `ACCOUNT_DISABLED` stay as they are today. Signup answers an existing phone with `ACCOUNT_EXISTS`.

### POST `/otp/request`

Body: `phone`, `purpose` (`signup` | `new_device` | `forgot_mpin` | `legacy_reset`), `channel` (`whatsapp` default, or `sms`), `device_id`, optional `app_version` (max 32).

Success **202**, same body whether or not the number is registered:

```json
{"resend_after_s": 60, "expires_in_s": 300}
```

| HTTP | code | When |
| --- | --- | --- |
| 202 | | Accepted. No account hint. |
| 400 | `CHANNEL_UNAVAILABLE` | `channel` is `sms`. S1 returns this now. S9 removes it. |
| 422 | | Bad phone, purpose, channel, or device id. |
| 429 | `OTP_RATE_LIMITED` | Phone cooldown, phone window, or per-IP window. Includes `retry_after_s`. |
| 429 | `OTP_DEVICE_RATE_LIMITED` | Device window. Includes `retry_after_s`. |
| 429 | `OTP_DAILY_CAP` | Global cap is set and reached. Includes `retry_after_s`. |
| 503 | `OTP_DELIVERY_UNAVAILABLE` | WhatsApp is down. `message` is `try again shortly`. Same body for every purpose and every number. |
| 501 | `NOT_IMPLEMENTED` | `OTP_MODE=off`, after validation. `slice` is `S2`. |

Rate-limit and delivery errors are identical for registered and unregistered numbers.

A refused (429) request counts against no limit. When several limits are over, the one with the longest `retry_after_s` is reported. A send that ends in 503 after reaching the sender still counts, because Meta may have accepted it, and it leaves any earlier live code usable. An unconfigured sender is 503 and counts nothing. A new request replaces only that device's code. Cooldown and phone windows are still shared by every device, so another device can use up a phone's sends and delay its owner.

### POST `/otp/verify`

Body: `phone`, `purpose`, `code` (6 digits), `device_id`.

A code works only for the `device_id` that requested it, so the app sends the same one on request and verify. Another device gets `OTP_EXPIRED`, writes nothing, and uses up none of the attempts.

Success **200**:

```json
{"pass_token": "<jwt>", "purpose": "signup", "expires_in_s": 600, "is_new_user": true}
```

The pass `purpose` may be narrowed when the code is correct and the account is legacy: a request for `signup`, `new_device`, or `forgot_mpin` returns `purpose: legacy_reset` and `is_new_user: true`, so the app does not spend a second message. Otherwise the returned purpose equals the request.

| Account | Requested purpose | Result |
| --- | --- | --- |
| No row | `signup` | 200, purpose `signup`, `is_new_user` true |
| No row | anything else | 404 `ACCOUNT_NOT_FOUND` |
| Legacy hash | `signup`, `new_device`, or `forgot_mpin` | 200, purpose `legacy_reset`, `is_new_user` true |
| Legacy hash | `legacy_reset` | 200, purpose `legacy_reset`, `is_new_user` true |
| Bcrypt user | `signup` | 409 `ACCOUNT_EXISTS` |
| Bcrypt user | `new_device` | 200, purpose `new_device`, `is_new_user` false |
| Bcrypt user | `forgot_mpin` | 200, purpose `forgot_mpin`, `is_new_user` false |
| Bcrypt user | `legacy_reset` | 409 `NOT_LEGACY` |

Wrong, expired, and locked codes do not reveal whether the number exists. Unknown numbers are sent a real code, so those three codes behave the same as for a registered number.

| HTTP | code | When |
| --- | --- | --- |
| 401 | `OTP_INVALID` | Wrong code. Includes `attempts_left`. |
| 401 | `OTP_EXPIRED` | No live code for this phone, purpose, and `device_id`. |
| 401 | `OTP_LOCKED` | Attempt limit reached. The code is burned. `attempts_left` is 0. |
| 404 | `ACCOUNT_NOT_FOUND` | Code was correct, and the purpose needs an account that is not there. |
| 409 | `ACCOUNT_EXISTS` | Code was correct. Signup against a bcrypt user. |
| 409 | `NOT_LEGACY` | Code was correct. `legacy_reset` against a bcrypt user. |
| 422 | | Bad phone, purpose, code, or device id. |
| 501 | `NOT_IMPLEMENTED` | `OTP_MODE=off`. `slice` is `S2`. |

### POST `/signup`

Existing body, plus optional `signup_pass` and optional `device_id`.

| Mode | Rule |
| --- | --- |
| `off` | Pass is ignored. An existing phone, including a legacy or null hash, is refused with `ACCOUNT_EXISTS`. Signup does not change the MPIN. |
| `optional` | S4 checks `signup_pass` when it is present (purpose `signup`, same phone, single use). A missing pass still creates a new account. An existing phone is refused. |
| `required` | `signup_pass` and `device_id` are required. Purpose must be `signup`. An existing phone, legacy hash included, is refused. |

| HTTP | code | When |
| --- | --- | --- |
| 400 | `DEVICE_ID_REQUIRED` | Mode `required` and `device_id` is missing. S4. |
| 401 | `PASS_REQUIRED` | Mode `required` and the pass is missing. S4. |
| 401 | `PASS_INVALID` | Bad or expired pass, or a `device_id` other than the one that did the OTP. S4. |
| 401 | `PASS_PURPOSE` | Purpose is not `signup`. S4. |
| 401 | `PASS_PHONE` | Pass phone does not match the body. S4. |
| 401 | `PASS_USED` | Pass `jti` was already consumed. S4. |
| 409 | `ACCOUNT_EXISTS` | Any existing account, legacy hash included. Signup never changes an MPIN. Body is `{"detail": {"code": "ACCOUNT_EXISTS"}}`. |
| 400 | `INVALID_PHONE` | Already live. String detail. |
| 422 | | Bad MPIN or bad `device_id`. |

### POST `/login`

Existing body, plus optional `login_pass` and optional `device_id`.

Known-device rules are in the section above. An expired refresh does not mint a token. The client calls this route and passes a fresh MPIN.

| Mode | Known device | Unknown device, or `otp_required_at` set |
| --- | --- | --- |
| `off` | MPIN only | MPIN only |
| `optional` | MPIN only | Pass enforced only if the client sent one |
| `required` | MPIN only | `login_pass` purpose `new_device`, then MPIN |

MPIN errors stay `MPIN_INVALID` (with `attempts_left`) and `ACCOUNT_LOCKED`.

| HTTP | code | When |
| --- | --- | --- |
| 400 | `DEVICE_ID_REQUIRED` | Mode `required` and `device_id` is missing. S4. |
| 401 | `PASS_REQUIRED` | Mode `required`, device is not known, pass missing. S4. |
| 401 | `PASS_INVALID` | Bad or expired pass, or a `device_id` other than the one that did the OTP. S4. |
| 401 | `PASS_PURPOSE` | Pass purpose is not `new_device`. S4. |
| 401 | `PASS_PHONE` | S4. |
| 401 | `PASS_USED` | S4. |
| 401 | `MPIN_INVALID` | Already live. |
| 401 | `ACCOUNT_LOCKED` | Already live. |
| 401 | `ACCOUNT_DISABLED` | Already live. |

### POST `/refresh`

Body: `refresh_token`, optional `device_id`.

S1 stores `device_id` and `family_id` on the new row. If the row or the token claim has a `device_id`, the request must send that same `device_id`. Omitting it is 401 `DEVICE_MISMATCH` and does not rotate or unbind the token. A token with no device id may still omit it.

`0005_webhook_dedupe` backfills one new family id onto every refresh row whose `family_id` is null. `0004_auth_otp` already shipped without that backfill, so a database stamped at 0004 only gets it by upgrading to 0005. On rotate, the server writes the child's family id onto the revoked row when that row's `family_id` was null, so a later reuse of that jti revokes the live child.

S4 note: a refresh that was already rotated before 0005 has a null family on both the revoked parent and the live child. The backfill gives each of those rows its own UUID, so they do not become one family. Reuse of that old parent does not revoke the child. Only a rotation after the stamp code shares one family.

An expired token is `INVALID_REFRESH`. S4 does not mint a replacement. The client calls login.

With `OTP_MODE` not `off`, the refresh row's `expires_at` is at most `SESSION_DAYS` (30) after sign-in, and a rotation keeps the parent's end. A token issued under `off` gets at most 30 days from its first rotation after the switch.

S4, when the presented jti is already revoked with reason `rotated` or `reuse`: revoke every live token in that `family_id`, write `auth_event` `refresh_reuse`, and return 401 `REFRESH_REUSE`. If at least one live, unexpired token was revoked, also clear `trusted_at` on that device and set `otp_required_at`. A later replay of the same family changes nothing on the device, so trust from a new OTP stays. A token revoked with `logout`, `forgot_mpin`, `legacy_reset`, or `logout_everywhere` stays 401 `INVALID_REFRESH`. A double-submitted refresh can look like reuse. The app should send one refresh at a time.

| HTTP | code | When |
| --- | --- | --- |
| 400 | `DEVICE_ID_REQUIRED` | Mode `required` and `device_id` is missing. S4. |
| 401 | `INVALID_REFRESH` | Bad, expired, or logged-out token. `off` returns a string detail. Otherwise `{"detail": {"code": "INVALID_REFRESH"}}` for the cases that are not reuse. |
| 401 | `DEVICE_MISMATCH` | `{"detail": {"code": "DEVICE_MISMATCH"}}`. S1 implements this. |
| 401 | `REFRESH_REUSE` | Family revoked. If that ended a live session, the next login on that device is OTP plus MPIN. S4. |

### POST `/mpin/reset`

Body: `phone`, `reset_pass`, `new_mpin` (4 digits), `device_id`.

The pass purpose is `forgot_mpin` or `legacy_reset`. Success is an `AuthSession` for this device.

`forgot_mpin` and `legacy_reset` both revoke every refresh token for the user and clear `trusted_at` on every device. The reason is `forgot_mpin` or `legacy_reset`. S4 then issues a new family for the device that finished the reset and sets `trusted_at` and `last_login_at` on that device only. Other devices stay untrusted until they complete OTP plus MPIN.

A legacy staff account that is not an active OWNER returns 403 `ACCOUNT_DISABLED`, matching today's signup rule.

| HTTP | code | When |
| --- | --- | --- |
| 401 | `PASS_REQUIRED` | S4. |
| 401 | `PASS_INVALID` | Bad or expired pass, or a `device_id` other than the one that did the OTP. S4. |
| 401 | `PASS_PURPOSE` | Purpose is not `forgot_mpin` or `legacy_reset`. S4. |
| 401 | `PASS_PHONE` | S4. |
| 401 | `PASS_USED` | S4. |
| 403 | `ACCOUNT_DISABLED` | S4. |
| 404 | `ACCOUNT_NOT_FOUND` | S4. |
| 422 | | Bad phone, MPIN, or device id. |
| 501 | `NOT_IMPLEMENTED` | `OTP_MODE=off`. `slice` is `S4`. |

### POST `/logout`

Unchanged request. Revokes the presented jti and sets `revoked_reason` to `logout`. A family has one live token, so this logs out the current device only.

### POST `/logout-everywhere`

Body: `refresh_token`. Success **204**. Revokes every refresh token for that user (`revoked_reason` `logout_everywhere`), sets `revoked_at` on every device, and clears `trusted_at` on every device. No new session.

| HTTP | code | When |
| --- | --- | --- |
| 401 | `INVALID_REFRESH` | S4. |
| 501 | `NOT_IMPLEMENTED` | `OTP_MODE=off`. `slice` is `S4`. |

### POST `/check-phone`

Kept for old builds. `OTP_MODE=required` returns 410 `CHECK_PHONE_RETIRED` before the body is read. New clients must not call it.

## Pass token

JWT claims:

| Claim | Value |
| --- | --- |
| `type` | `auth_pass` |
| `purpose` | `signup`, `new_device`, `forgot_mpin`, or `legacy_reset` |
| `phone` | 10 digits |
| `device_id` | the device that requested and verified the code |
| `jti` | single-use id |
| `exp` | unix seconds, 10 minutes (`AUTH_PASS_EXPIRE_MINUTES`) |
| `kid` | `JWT_KEY_ID` |

Only the device in `device_id` can use the pass. Signup, login and `mpin/reset` compare it with the request body. A different or missing `device_id`, or a pass without the claim, is 401 `PASS_INVALID`, and the pass stays unused. This applies in `optional` and `required`.

Header `kid` is the same value. S2 writes `auth_pass:{jti}` in Redis with the purpose and the remaining TTL. S4 deletes it. Only the deleter succeeds.

Refresh claims add `device_id` and `family_id` when they are set, plus `kid`. Access claims add `kid`. `type` stays `access` or `refresh`.

## Data model

Migration `0004_auth_otp` revises `0003_six_r_entries`. Downgrade drops the new table, the new columns, and the new indexes. Existing user and refresh rows are kept.

| Table | Columns |
| --- | --- |
| `users` | `phone_verified_at` BigInteger, null. Set when OTP proves the phone. |
| `refresh_tokens` | `device_id`, `family_id`, `last_used_at`, `revoked_reason`. `0004` adds the columns null. `0005` sets a family id on every row that still has a null `family_id`. `device_id`, `last_used_at`, and `revoked_reason` stay null on rows that never set them. |
| `devices` | `id`, `user_id`, `device_id`, `created_at`, `last_seen_at`, `last_login_at`, `mpin_fail_count` (default 0), `trusted_at`, `otp_required_at`, `revoked_at`, `revoked_reason`, `app_version`. Unique `(user_id, device_id)`. S4 increments `mpin_fail_count` on a wrong MPIN, resets it to 0 on success, and at 5 sets `otp_required_at`. |
| `whatsapp_webhook_dedupe` | `id`, `wamid`, `status`, `created_at` (indexed for a later purge). Unique `(wamid, status)`. Created by `0005_webhook_dedupe`, not by editing `0004`. The webhook commits this row before the delivery hook. A conflict skips the hook. |
| `auth_events` | `id`, `user_id` null, `phone_hash`, `event`, `purpose`, `channel`, `wamid`, `status`, `error_code`, `ip_hash`, `device_id`, `app_version`, `created_at`. |

`revoked_reason` is one of `rotated`, `logout`, `reuse`, `forgot_mpin`, `legacy_reset`, `logout_everywhere`. `forgot_mpin`, `legacy_reset`, and `logout_everywhere` each mean every token for that user. `reuse` means that device's family.

`event` is one of `otp_requested`, `otp_send_failed`, `otp_verified`, `otp_failed`, `signup`, `login`, `login_failed`, `refresh`, `refresh_reuse`, `mpin_reset`, `legacy_reset`, `logout`, `logout_everywhere`.

Timestamps are epoch milliseconds, matching the other tables. There are no money or weight columns.

## HMAC and client IP

```text
phone_hash = HMAC-SHA256(key=AUTH_EVENT_PEPPER, msg=<10 digit phone>) as lowercase hex
ip_hash    = HMAC-SHA256(key=AUTH_EVENT_PEPPER, msg=<client IP string>) as lowercase hex
code_hmac  = HMAC-SHA256(key=OTP_PEPPER, msg=<10 digit phone> + ":" + <purpose> + ":" + <6 digit code>) as lowercase hex
phone_key  = HMAC-SHA256(key=OTP_PEPPER, msg="phone:" + <10 digit phone>) as lowercase hex
```

Use `app.core.auth_hmac.hmac_sha256_hex`. It refuses an empty pepper. Do not store `SHA-256(phone)` or `SHA-256(pepper + phone)`.

`phone_hash` is null only when the event has no phone. `ip_hash` is null when `client_ip()` returns None. Redis per-IP keys use the HMAC, not the raw address.

`client_ip(peer, x_forwarded_for, trusted_proxies)`:

- Peer not trusted: ignore the header. Return the peer, unless it is empty or loopback, in which case return None.
- Peer trusted and header missing: return None. Do not bucket `127.0.0.1`.
- Peer trusted: split `X-Forwarded-For` on commas, walk from the right, skip trusted proxies, return the first other hop.

`TRUSTED_PROXY_IPS` defaults to `127.0.0.1,::1`. `docker-compose.prod.yml` pins its network and sets the value to the gateway (`172.30.85.1`), the address host Caddy is expected to arrive from. That has not been observed on a server yet.

## Redis keys (S2)

S2 stores `code_hmac` over `phone:purpose:code`, never the code alone. Redis keys use `phone_key`. They must not contain the raw phone number. Windows count across purposes.

| Key | Contents | TTL |
| --- | --- | --- |
| `otp:{purpose}:{phone_key}:{device_id}` | `code_hmac`, `fails`, `wamid` | `OTP_EXPIRE_SECONDS` (300) |
| `otp_cooldown:{phone_key}` | marker | 60 seconds |
| `otp_phone_15m:{phone_key}` | counter | 900 seconds |
| `otp_phone_1h:{phone_key}` | counter | 3600 seconds |
| `otp_phone_1d:{phone_key}` | counter | 86400 seconds |
| `otp_device_1h:{device_id}` | counter | 3600 seconds |
| `otp_device_1d:{device_id}` | counter | 86400 seconds |
| `otp_ip_1h:{ip_hash}` | counter, only when a client IP exists | 3600 seconds |
| `otp_global_1d` | counter, compared to `OTP_GLOBAL_DAILY_CAP` | until the UTC day ends |
| `auth_pass:{jti}` | purpose | remaining pass life |

## Limits

```policy
OTP_LENGTH=6
OTP_MAX_ATTEMPTS=5
OTP_RESEND_COOLDOWN_SECONDS=60
OTP_SEND_WINDOW_15MIN_SECONDS=900
OTP_SENDS_PER_PHONE_15MIN=3
OTP_SENDS_PER_PHONE_HOUR=5
OTP_SENDS_PER_PHONE_DAY=10
OTP_SENDS_PER_DEVICE_HOUR=5
OTP_SENDS_PER_DEVICE_DAY=10
OTP_SENDS_PER_IP_HOUR=30
OTP_EXPIRE_SECONDS=300
AUTH_PASS_EXPIRE_MINUTES=10
AUTH_EVENT_RETENTION_DAYS=180
OTP_GLOBAL_DAILY_CAP=500
DEVICE_TRUST_DAYS=30
SESSION_DAYS=30
DEVICE_MPIN_FAILS_BEFORE_OTP=5
```

`app/core/otp_policy.py` reads the live settings object on each lookup, not a copy of the Settings defaults taken at import. Callers must use `otp_policy.OTP_MAX_ATTEMPTS` and not `from otp_policy import OTP_MAX_ATTEMPTS`. `OTP_GLOBAL_DAILY_CAP=500` is a placeholder pending owner decision. Prod and staging reject 0 for every send cap, the global cap, the trust window, and the per-device MPIN fail count. Dev may set `OTP_GLOBAL_DAILY_CAP=0` to skip the global cap locally. S2 skips the global comparison only in that dev case.

## Config

| Variable | Default | Notes |
| --- | --- | --- |
| `OTP_MODE` | `off` | `off`, `optional`, or `required`. |
| `AUTH_EVENT_PEPPER` | empty | Required in prod and staging when mode is not `off`. At least 32 characters. `openssl rand -hex 32`. |
| `OTP_PEPPER` | empty | Same rule. In prod and staging it must differ from `AUTH_EVENT_PEPPER`. |
| `OTP_REVIEW_PHONE` | empty | 10-digit Indian mobile, or empty. Not a code. |
| `JWT_KEY_ID` | `k1` | The `kid` claim. Not a secret. |
| `TRUSTED_PROXY_IPS` | `127.0.0.1,::1` | Comma-separated. |
| `AUTH_EVENT_RETENTION_DAYS` | `180` | Purge is a later slice. |
| `OTP_SENDS_PER_PHONE_15MIN` | `3` | On by default. Prod and staging reject 0. |
| `OTP_SENDS_PER_PHONE_HOUR` | `5` | On by default. Prod and staging reject 0. |
| `OTP_SENDS_PER_PHONE_DAY` | `10` | On by default. Prod and staging reject 0. |
| `OTP_SENDS_PER_DEVICE_HOUR` | `5` | On by default. Prod and staging reject 0. |
| `OTP_SENDS_PER_DEVICE_DAY` | `10` | On by default. Prod and staging reject 0. |
| `OTP_SENDS_PER_IP_HOUR` | `30` | On by default. Prod and staging reject 0. Best-effort. |
| `OTP_RESEND_COOLDOWN_SECONDS` | `60` | On by default. Prod and staging reject 0. |
| `OTP_MAX_ATTEMPTS` | `5` | On by default. Prod and staging reject 0. |
| `OTP_GLOBAL_DAILY_CAP` | `500` | Placeholder pending owner decision. Prod and staging reject 0. |
| `DEVICE_TRUST_DAYS` | `30` | Trust ends this many days after `trusted_at`. |
| `SESSION_DAYS` | `30` | With `OTP_MODE` not `off`, a session ends this many days after sign-in. Prod and staging reject 0. |
| `DEVICE_MPIN_FAILS_BEFORE_OTP` | `5` | Sets `otp_required_at` on that device. |

No secret belongs in the repo. `.env.example` has empty peppers and an empty review number.

## S1 versus later slices

| Piece | Slice |
| --- | --- |
| Schemas, error codes, this document, migration, `OTP_MODE`, `kid`, device and family columns on new tokens, `DEVICE_MISMATCH`, `check-phone` retirement when required | S1, this branch |
| HMAC OTP storage, rate limits, pass `jti`, fake sender | S2 |
| WhatsApp sender and webhook | S3 |
| Pass checks, device rows, family revoke on reuse, `auth_events` writes, `mpin/reset`, logout-everywhere | S4 |
| SMS | S9 |
| `auth_events` purge | later |
