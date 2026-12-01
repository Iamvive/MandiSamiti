# OTP S4: Enforcement Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build backend slice S4 of OTP login: single-use passes, device trust, refresh reuse, `mpin/reset`, logout everywhere and `auth_events`.

**Architecture:** Four small modules under `backend/app/core/` (events, pass, device trust, session revoke) hold the rules, and the existing auth routes call them. Redis already holds `auth_pass:{jti}` (S2), and the `devices`, `auth_events` and `refresh_tokens` columns already exist (`0004`), so there is no migration.

**Tech Stack:** FastAPI, SQLAlchemy async, Redis, pytest with SQLite and fakeredis.

Spec: [`docs/auth-otp-contract.md`](../../auth-otp-contract.md). Branch: `claude/otp-s4` from `feature/otp-login` (`aaae4cf`). The PR targets `feature/otp-login`.

## Global Constraints

- `OTP_MODE=off` keeps today's behaviour. The default stays `off`.
- New error bodies are `{"detail": {"code": "..."}}`. Existing `INVALID_PHONE` stays a string.
- Never store or log a phone number, IP address, OTP or MPIN. `auth_events` uses `hmac_sha256_hex(AUTH_EVENT_PEPPER, value)`.
- Timestamps are epoch milliseconds.
- No new dependency and no new Alembic revision. One head stays `0006_six_r_other_serials`.
- Do not edit `0001` to `0006`.
- Backend only. No app code, no deploy, no server access.
- Test runner (Python 3.11 venv from the main checkout), from `backend/`:
  `PYTHONPATH=. /Users/appworx/Desktop/Vivek-K/projects/MandiSamiti/backend/.venv/bin/python -m pytest`
- Baseline: 369 passed, 1 skipped.

## Choices this plan makes (all four confirmed by Vivek, 2026-12-01)

The contract is silent or loose on these. The tasks below follow them.

| # | Choice | Reason |
|---|---|---|
| 1 | In `off` mode a refresh replay still answers the string `INVALID_REFRESH`, nothing is revoked, and no `auth_events` row is written. | `off` is today's behaviour, and the staging pilot runs `off`. |
| 2 | A device is trusted only when a pass was used (signup, new device, reset). In `optional` mode a signup without a pass creates an untrusted device row. | Trust should follow an OTP proof. In `required` mode this matches the contract exactly. |
| 3 | `login_pass` is checked before the MPIN and consumed only after a correct MPIN. The fifth wrong MPIN on that device deletes it. | A mistyped MPIN should not cost a second WhatsApp message. |
| 4 | A successful `mpin/reset` clears the 24 hour `mpin_fail` lock for that phone. | The owner has just proved the phone by OTP. |

## Requirement: one month session (Task 7)

Vivek, 2026-12-01: after the pilot, with OTP on, a user stays signed in for 1 month and is then logged out automatically.

Tasks 1 to 6 alone do not do this: the 90 day refresh token is renewed on each rotation, and the 180 day device trust counts from the last login. Task 7 changes both. In `optional` mode a sign-in without a pass is still allowed after day 30; OTP plus MPIN is enforced in `required`.

- Decided (Vivek, 2026-12-01): 30 days from sign-in, not 30 days without use. A rotated token then keeps its parent's `expires_at`, only when `OTP_MODE` is not `off`.
- Decided (Vivek, 2026-12-01): signing in again needs OTP plus MPIN. Device trust counts 30 days from `trusted_at`.
- Checked (code read, not run): on a rejected refresh the app stops sync, sets `needs_login` and shows a banner. It does not wipe local entries.
- Decided (Vivek, 2026-12-01): lock to the sign-in screen only when the server rejects the session. No client-side date check, so an offline user keeps working. All local entries are kept and sync after sign-in. This is app work, outside this backend slice.
- The contract's 90 day and 180 day rules change with it (Task 8).

## File structure

| File | Responsibility |
|---|---|
| `backend/app/core/auth_events.py` (new) | Write `auth_events` rows and delivery status |
| `backend/app/core/auth_pass.py` (new) | Check and consume passes, require `device_id` |
| `backend/app/core/device_trust.py` (new) | Device rows, known-device rule, MPIN fail counter |
| `backend/app/core/session_revoke.py` (new) | Family revoke on reuse, revoke all sessions |
| `backend/app/core/client_ip.py` | Gains `request_ip(request)` |
| `backend/app/api/v1/endpoints/auth.py` | Signup, login, refresh, logout rules |
| `backend/app/api/v1/endpoints/auth_otp.py` | OTP events, `mpin/reset`, logout everywhere |
| `backend/app/api/v1/endpoints/webhooks.py` | Record delivery status |
| `backend/app/config.py` | `SESSION_DAYS`, 30 day device trust, stop refusing non-`off` modes when deployed |
| `backend/tests/test_auth_s4.py` (new) | All S4 behaviour tests |

---

## Task 1: `auth_events` for the OTP routes

**Files:**
- Create: `backend/app/core/auth_events.py`, `backend/tests/test_auth_s4.py`
- Modify: `backend/app/core/client_ip.py`, `backend/app/core/otp_service.py`, `backend/app/api/v1/endpoints/auth_otp.py`

**Interfaces:**
- Produces: `add_event(db, event: str, *, phone: str | None = None, ip: str | None = None, **columns) -> None` (caller commits); `request_ip(request) -> str | None`; `otp_service.request_code(...) -> str` (the wamid).

- [x] **Step 1: Write the failing tests** in `backend/tests/test_auth_s4.py`

```python
"""Slice S4: passes, device trust, refresh reuse, resets, and auth_events."""
import pytest
import pytest_asyncio
from sqlalchemy import select

from app.config import settings
from app.core import otp_service
from app.core.auth_hmac import hmac_sha256_hex
from app.core.redis_client import get_redis
from app.core.security import decode_token
from app.core.whatsapp_sender import FakeWhatsAppSender, WhatsAppSendError
from app.main import app
from app.models.auth_event import AuthEvent
from app.models.device import Device
from app.models.refresh_token import RefreshToken
from app.models.user import User

URL = "/api/v1/auth"
PHONE = "9876500001"
DEVICE = "device-abc12345"
OTHER = "other-device-999"
OTP_PEPPER = "test-otp-pepper-" + "o" * 32
EVENT_PEPPER = "test-event-pepper-" + "e" * 32


@pytest.fixture(autouse=True)
def otp_required(monkeypatch):
    monkeypatch.setattr(settings, "OTP_MODE", "required")
    monkeypatch.setattr(settings, "OTP_PEPPER", OTP_PEPPER)
    monkeypatch.setattr(settings, "AUTH_EVENT_PEPPER", EVENT_PEPPER)


@pytest.fixture
def sender(monkeypatch):
    fake = FakeWhatsAppSender()
    monkeypatch.setattr(otp_service, "whatsapp_sender_from_settings", lambda: fake)
    return fake


@pytest_asyncio.fixture
async def redis(client):
    return app.dependency_overrides[get_redis]()


async def _rows(db_sessionmaker, model):
    async with db_sessionmaker() as session:
        return list((await session.execute(select(model))).scalars().all())


async def _event_names(db_sessionmaker):
    return sorted(e.event for e in await _rows(db_sessionmaker, AuthEvent))


async def _otp(client, step, **body):
    base = {"phone": PHONE, "purpose": "signup", "device_id": DEVICE}
    return await client.post(f"{URL}/otp/{step}", json={**base, **body})


@pytest.mark.asyncio
async def test_otp_events_are_hashed(client, sender, db_sessionmaker):
    assert (await _otp(client, "request")).status_code == 202
    code = sender.sent[-1][1]
    wrong = f"{(int(code) + 1) % 10**6:06d}"
    assert (await _otp(client, "verify", code=wrong)).status_code == 401
    assert (await _otp(client, "verify", code=code)).status_code == 200

    assert await _event_names(db_sessionmaker) == ["otp_failed", "otp_requested", "otp_verified"]
    rows = await _rows(db_sessionmaker, AuthEvent)
    for row in rows:
        assert row.phone_hash == hmac_sha256_hex(EVENT_PEPPER, PHONE)
        values = [str(getattr(row, c.name)) for c in AuthEvent.__table__.columns]
        assert PHONE not in values and code not in values
    requested = next(r for r in rows if r.event == "otp_requested")
    assert requested.wamid and requested.channel == "whatsapp" and requested.device_id == DEVICE


@pytest.mark.asyncio
async def test_failed_send_writes_an_event(client, monkeypatch, db_sessionmaker):
    class Down:
        async def send(self, phone, code):
            raise WhatsAppSendError("timeout")

    monkeypatch.setattr(otp_service, "whatsapp_sender_from_settings", lambda: Down())
    assert (await _otp(client, "request")).status_code == 503
    assert await _event_names(db_sessionmaker) == ["otp_send_failed"]


@pytest.mark.asyncio
async def test_expired_code_writes_no_event(client, db_sessionmaker):
    assert (await _otp(client, "verify", code="123456")).status_code == 401
    assert await _event_names(db_sessionmaker) == []
```

- [x] **Step 2: Run them and see them fail**

Run: `... -m pytest tests/test_auth_s4.py -q`
Expected: the first two FAIL on the event list (`[] != [...]`). The third passes.

- [x] **Step 3: Create `backend/app/core/auth_events.py`**

```python
"""Write auth_events rows. Phone and IP are stored only as HMACs. Never an OTP or an MPIN.

No row is written while OTP_MODE=off, so off keeps today's behaviour and needs no pepper.
The caller commits.
"""
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import settings
from app.core.auth_hmac import hmac_sha256_hex
from app.models.auth_event import AuthEvent


def add_event(
    db: AsyncSession, event: str, *, phone: str | None = None, ip: str | None = None, **columns
) -> None:
    if settings.OTP_MODE == "off":
        return
    pepper = settings.AUTH_EVENT_PEPPER
    db.add(AuthEvent(
        event=event,
        phone_hash=hmac_sha256_hex(pepper, phone) if phone else None,
        ip_hash=hmac_sha256_hex(pepper, ip) if ip else None,
        **columns,
    ))
```

- [x] **Step 4: Move the IP helper.** Add to `backend/app/core/client_ip.py` (below the module docstring, with the imports):

```python
from starlette.requests import Request

from app.config import settings


def request_ip(request: Request) -> str | None:
    # Every X-Forwarded-For header, in order: a client's own header must not hide the proxy's.
    return client_ip(
        request.client.host if request.client else None,
        ",".join(request.headers.getlist("x-forwarded-for")),
        settings.trusted_proxy_ips(),
    )
```

In `auth_otp.py` delete `_request_ip`, import `request_ip` instead of `client_ip`, and import `add_event` from `app.core.auth_events`.

- [x] **Step 5: Return the wamid.** In `otp_service.py` change `request_code`'s return type from `-> None` to `-> str` and add `return sent.wamid` as its last line.

- [x] **Step 6: Write the events.** In `auth_otp.py` the two route bodies become:

```python
async def request_otp(
    req: OtpRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    """Same 202 for a registered and an unregistered number. The user table is not read."""
    if req.channel == "sms":
        raise HTTPException(status.HTTP_400_BAD_REQUEST, detail={"code": "CHANNEL_UNAVAILABLE"})
    _require_otp_enabled()
    ip = request_ip(request)
    event = dict(
        phone=req.phone, ip=ip, purpose=req.purpose, channel=req.channel,
        device_id=req.device_id, app_version=req.app_version,
    )
    try:
        wamid = await otp_service.request_code(
            redis, phone=req.phone, purpose=req.purpose, device_id=req.device_id, ip=ip,
        )
    except HTTPException as err:
        if err.status_code == status.HTTP_503_SERVICE_UNAVAILABLE:
            add_event(db, "otp_send_failed", error_code=err.detail["code"], **event)
            await db.commit()
        raise
    add_event(db, "otp_requested", wamid=wamid, **event)
    await db.commit()
    return OtpRequestResponse(
        resend_after_s=settings.OTP_RESEND_COOLDOWN_SECONDS,
        expires_in_s=settings.OTP_EXPIRE_SECONDS,
    )
```

```python
async def verify_otp(
    req: OtpVerifyRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    """A correct code is used up, whatever the account answer is."""
    _require_otp_enabled()
    event = dict(phone=req.phone, ip=request_ip(request), purpose=req.purpose, device_id=req.device_id)
    try:
        await otp_service.check_code(
            redis, phone=req.phone, purpose=req.purpose, device_id=req.device_id, code=req.code,
        )
    except HTTPException as err:
        # No live code writes nothing, as the contract says for another device.
        if err.detail["code"] != "OTP_EXPIRED":
            add_event(db, "otp_failed", error_code=err.detail["code"], **event)
            await db.commit()
        raise
    user = await _user_for_phone(db, req.phone)
    add_event(db, "otp_verified", user_id=user.id if user else None, **event)
    await db.commit()
    purpose, is_new_user = _resolve_pass(user, req.purpose)
    if user is not None:
        user.phone_verified_at = int(time.time() * 1000)
        await db.commit()
    token, lifetime = await otp_service.issue_pass(redis, purpose=purpose, phone=req.phone)
    return OtpVerifyResponse(
        pass_token=token, purpose=purpose, expires_in_s=lifetime, is_new_user=is_new_user,
    )
```

- [x] **Step 7: Run the new file and the OTP tests**

Run: `... -m pytest tests/test_auth_s4.py tests/test_otp_service.py tests/test_auth_otp_contract.py -q`
Expected: all pass.
If a concurrency test now errors with a SQLite transaction message, the shared `:memory:` connection is the cause. Override the fixture in `test_otp_service.py` with a file database:

```python
@pytest_asyncio.fixture
async def db_sessionmaker(tmp_path):
    engine = create_async_engine(f"sqlite+aiosqlite:///{tmp_path}/otp.db")
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    yield async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)
    await engine.dispose()
```

with `from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession` and `from app.database import Base`.

- [x] **Step 8: Commit** `feat(otp): record auth events for OTP request and verify`

---

## Task 2: pass checks and signup

**Files:**
- Create: `backend/app/core/auth_pass.py`
- Modify: `backend/app/api/v1/endpoints/auth.py` (`signup`)
- Test: `backend/tests/test_auth_s4.py`

**Interfaces:**
- Consumes: `add_event`, `request_ip`, `otp_service.issue_pass`.
- Produces: `require_device_id(device_id: str | None) -> None`; `check_pass(redis, token, *, phone, purposes) -> tuple[str, str]` (jti, purpose); `consume_pass(redis, jti) -> None`; `pass_for_route(redis, token, *, phone, purposes, needed: bool) -> str | None` (jti to consume).

- [x] **Step 1: Write the failing tests** (append)

```python
async def _pass(redis, purpose="signup", phone=PHONE) -> str:
    token, _ = await otp_service.issue_pass(redis, purpose=purpose, phone=phone)
    return token


def _signup_body(**extra):
    return {
        "phone": PHONE, "shop_name": "Shop", "owner_name": "Owner",
        "mandi_name": "Mandi", "mpin": "1234", **extra,
    }


async def _signup(client, redis, device_id=DEVICE):
    body = _signup_body(device_id=device_id, signup_pass=await _pass(redis))
    response = await client.post(f"{URL}/signup", json=body)
    assert response.status_code == 200, response.text
    return response.json()


def _code(response):
    return response.status_code, response.json()["detail"]["code"]


@pytest.mark.asyncio
async def test_signup_requires_device_and_pass(client, redis):
    response = await client.post(f"{URL}/signup", json=_signup_body())
    assert _code(response) == (400, "DEVICE_ID_REQUIRED")
    response = await client.post(f"{URL}/signup", json=_signup_body(device_id=DEVICE))
    assert _code(response) == (401, "PASS_REQUIRED")


@pytest.mark.asyncio
@pytest.mark.parametrize("case, code", [
    ("garbage", "PASS_INVALID"),
    ("access_token", "PASS_INVALID"),
    ("purpose", "PASS_PURPOSE"),
    ("phone", "PASS_PHONE"),
    ("used", "PASS_USED"),
])
async def test_bad_signup_pass(client, redis, case, code):
    token = {
        "garbage": "not-a-token",
        "access_token": create_access_token(subject="x"),
        "purpose": await _pass(redis, "new_device"),
        "phone": await _pass(redis, phone="9876500002"),
        "used": await _pass(redis),
    }[case]
    if case == "used":
        await redis.delete(f"auth_pass:{decode_token(token)['jti']}")
    body = _signup_body(device_id=DEVICE, signup_pass=token)
    assert _code(await client.post(f"{URL}/signup", json=body)) == (401, code)


@pytest.mark.asyncio
async def test_signup_consumes_the_pass_once(client, redis, db_sessionmaker):
    token = await _pass(redis)
    body = _signup_body(device_id=DEVICE, signup_pass=token)
    assert (await client.post(f"{URL}/signup", json=body)).status_code == 200
    assert not await redis.exists(f"auth_pass:{decode_token(token)['jti']}")
    assert (await _rows(db_sessionmaker, User))[0].phone_verified_at
    assert "signup" in await _event_names(db_sessionmaker)


@pytest.mark.asyncio
async def test_optional_mode_signup_without_pass_still_works(client, monkeypatch):
    monkeypatch.setattr(settings, "OTP_MODE", "optional")
    assert (await client.post(f"{URL}/signup", json=_signup_body())).status_code == 200
```

Add `create_access_token` to the `app.core.security` import.

- [x] **Step 2: Run and see them fail** (`DEVICE_ID_REQUIRED` and `PASS_*` tests get 200).

- [x] **Step 3: Create `backend/app/core/auth_pass.py`**

```python
"""Pass tokens: check them, then consume the jti once. S2 wrote auth_pass:{jti} to Redis."""
from fastapi import HTTPException

from app.config import settings
from app.core.security import decode_token


def _refuse(status_code: int, code: str) -> HTTPException:
    return HTTPException(status_code, detail={"code": code})


def require_device_id(device_id: str | None) -> None:
    if settings.OTP_MODE == "required" and not device_id:
        raise _refuse(400, "DEVICE_ID_REQUIRED")


def _key(jti: str) -> str:
    return f"auth_pass:{jti}"


async def check_pass(redis, token: str, *, phone: str, purposes: tuple[str, ...]) -> tuple[str, str]:
    """(jti, purpose) for a live pass that fits this phone and route. Consumes nothing."""
    try:
        claims = decode_token(token)
    except HTTPException:
        raise _refuse(401, "PASS_INVALID") from None
    jti = claims.get("jti")
    if claims.get("type") != "auth_pass" or not jti:
        raise _refuse(401, "PASS_INVALID")
    if claims.get("purpose") not in purposes:
        raise _refuse(401, "PASS_PURPOSE")
    if claims.get("phone") != phone:
        raise _refuse(401, "PASS_PHONE")
    if not await redis.exists(_key(jti)):
        raise _refuse(401, "PASS_USED")
    return jti, claims["purpose"]


async def consume_pass(redis, jti: str) -> None:
    """Only the caller that deletes the key succeeds."""
    if await redis.delete(_key(jti)) != 1:
        raise _refuse(401, "PASS_USED")


async def discard_pass(redis, jti: str) -> None:
    await redis.delete(_key(jti))


async def pass_for_route(
    redis, token: str | None, *, phone: str, purposes: tuple[str, ...], needed: bool
) -> str | None:
    """The jti to consume, or None when no pass applies. off ignores the field."""
    if settings.OTP_MODE == "off":
        return None
    if not token:
        if needed and settings.OTP_MODE == "required":
            raise _refuse(401, "PASS_REQUIRED")
        return None
    jti, _ = await check_pass(redis, token, phone=phone, purposes=purposes)
    return jti
```

- [x] **Step 4: Rewrite `signup` in `auth.py`.** Add imports `import time` (already there), `from app.core.auth_events import add_event`, `from app.core.auth_pass import consume_pass, pass_for_route, require_device_id`, `from app.core.client_ip import request_ip`.

```python
@router.post("/signup", response_model=AuthSession)
async def signup(
    req: SignupRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    require_device_id(req.device_id)
    phone = _clean_phone(req.phone)
    jti = await pass_for_route(redis, req.signup_pass, phone=phone, purposes=("signup",), needed=True)
    existing = await _user_for_phone(db, phone)
    if existing:
        raise _account_exists()
    if jti:
        await consume_pass(redis, jti)
    shop = ShopProfile(
        id=str(uuid.uuid4()), shop_name=req.shop_name, owner_name=req.owner_name,
        mandi_name=req.mandi_name, phone_number=phone,
    )
    user = User(
        phone_number=phone, name=req.owner_name, role="OWNER", shop_id=shop.id,
        mpin_hash=await run_in_threadpool(get_password_hash, req.mpin),
        phone_verified_at=int(time.time() * 1000) if jti else None,
    )
    db.add(shop)
    await db.flush()
    db.add(user)
    try:
        await db.flush()
    except IntegrityError:
        await db.rollback()
        raise _account_exists()
    add_event(
        db, "signup", phone=phone, ip=request_ip(request),
        user_id=user.id, device_id=req.device_id,
    )
    return await _issue_session(db, user, shop, device_id=req.device_id)
```

- [x] **Step 5: Run** `... -m pytest tests/test_auth_s4.py tests/test_auth_flow.py tests/test_auth_otp_contract.py -q`. Expected: all pass.

- [x] **Step 6: Commit** `feat(otp): enforce the signup pass`

---

## Task 3: device trust and login

**Files:**
- Create: `backend/app/core/device_trust.py`
- Modify: `backend/app/api/v1/endpoints/auth.py` (`signup`, `login`)
- Test: `backend/tests/test_auth_s4.py`

**Interfaces:**
- Consumes: `pass_for_route`, `consume_pass`, `discard_pass`, `add_event`.
- Produces: `find_device(db, user_id, device_id) -> Device | None`; `get_or_create_device(db, user, device_id) -> Device`; `is_known(device, now_ms) -> bool`; `expire_trust(device, now_ms) -> bool`; `trust(device, now_ms)`; `logged_in(device, now_ms)`; `record_failed_mpin(db, device) -> bool` (true on the failure that reaches the limit).

- [x] **Step 1: Write the failing tests** (append)

```python
async def _login(client, device_id=DEVICE, mpin="1234", **extra):
    body = {"phone": PHONE, "mpin": mpin, "device_id": device_id, **extra}
    return await client.post(f"{URL}/login", json=body)


async def _device(db_sessionmaker, device_id=DEVICE) -> Device:
    return next(d for d in await _rows(db_sessionmaker, Device) if d.device_id == device_id)


async def _set_device(db_sessionmaker, **values):
    async with db_sessionmaker() as session:
        device = (await session.execute(select(Device).where(Device.device_id == DEVICE))).scalar_one()
        for name, value in values.items():
            setattr(device, name, value)
        await session.commit()


@pytest.mark.asyncio
async def test_signup_device_is_known(client, redis, db_sessionmaker):
    await _signup(client, redis)
    device = await _device(db_sessionmaker)
    assert device.trusted_at and device.last_login_at
    assert (await _login(client)).status_code == 200


@pytest.mark.asyncio
async def test_new_device_needs_pass_then_mpin(client, redis, db_sessionmaker):
    await _signup(client, redis)
    assert _code(await _login(client, OTHER)) == (401, "PASS_REQUIRED")
    token = await _pass(redis, "new_device")
    assert (await _login(client, OTHER, login_pass=token)).status_code == 200
    assert (await _device(db_sessionmaker, OTHER)).trusted_at
    assert (await _login(client, OTHER)).status_code == 200


@pytest.mark.asyncio
async def test_unknown_phone_answers_like_a_new_device(client):
    assert _code(await _login(client)) == (401, "PASS_REQUIRED")


@pytest.mark.asyncio
async def test_wrong_mpin_keeps_the_pass(client, redis):
    await _signup(client, redis)
    token = await _pass(redis, "new_device")
    assert _code(await _login(client, OTHER, mpin="0000", login_pass=token)) == (401, "MPIN_INVALID")
    assert (await _login(client, OTHER, login_pass=token)).status_code == 200


@pytest.mark.asyncio
async def test_fifth_wrong_mpin_forces_otp(client, redis, db_sessionmaker):
    await _signup(client, redis)
    for _ in range(4):
        await _login(client, mpin="0000")
    assert (await _device(db_sessionmaker)).otp_required_at is None
    await _login(client, mpin="0000")
    assert (await _device(db_sessionmaker)).otp_required_at
    assert _code(await _login(client)) == (401, "PASS_REQUIRED")
    token = await _pass(redis, "new_device")
    assert (await _login(client, login_pass=token)).status_code == 200
    device = await _device(db_sessionmaker)
    assert device.mpin_fail_count == 0 and device.otp_required_at is None


@pytest.mark.asyncio
async def test_fifth_wrong_mpin_burns_the_pass(client, redis):
    await _signup(client, redis)
    token = await _pass(redis, "new_device")
    for _ in range(5):
        await _login(client, OTHER, mpin="0000", login_pass=token)
    assert _code(await _login(client, OTHER, login_pass=token)) == (401, "PASS_USED")


@pytest.mark.asyncio
async def test_success_resets_the_fail_count(client, redis, db_sessionmaker):
    await _signup(client, redis)
    await _login(client, mpin="0000")
    assert (await _device(db_sessionmaker)).mpin_fail_count == 1
    assert (await _login(client)).status_code == 200
    assert (await _device(db_sessionmaker)).mpin_fail_count == 0


@pytest.mark.asyncio
async def test_trust_ends_after_180_days(client, redis, db_sessionmaker):
    await _signup(client, redis)
    old = (await _device(db_sessionmaker)).last_login_at - 181 * 86_400_000
    await _set_device(db_sessionmaker, last_login_at=old)
    assert _code(await _login(client)) == (401, "PASS_REQUIRED")
    assert (await _device(db_sessionmaker)).trusted_at is None


@pytest.mark.asyncio
async def test_optional_mode_mpin_only_login_does_not_trust(client, monkeypatch, db_sessionmaker):
    monkeypatch.setattr(settings, "OTP_MODE", "optional")
    assert (await client.post(f"{URL}/signup", json=_signup_body(device_id=DEVICE))).status_code == 200
    assert (await _login(client, OTHER)).status_code == 200
    for row in await _rows(db_sessionmaker, Device):
        assert row.trusted_at is None and row.last_login_at
```

- [x] **Step 2: Run and see them fail** (no device rows exist).

- [x] **Step 3: Create `backend/app/core/device_trust.py`**

```python
"""Device rows and the known-device rule from docs/auth-otp-contract.md. Callers commit."""
import time

from sqlalchemy import select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import settings
from app.models.device import Device
from app.models.user import User

DAY_MS = 86_400_000


def _now() -> int:
    return int(time.time() * 1000)


def _query(user_id: str, device_id: str):
    return select(Device).where(Device.user_id == user_id, Device.device_id == device_id)


async def find_device(db: AsyncSession, user_id: str, device_id: str) -> Device | None:
    return (await db.execute(_query(user_id, device_id))).scalars().first()


async def get_or_create_device(db: AsyncSession, user: User, device_id: str) -> Device:
    """Commits a new row at once, so two logins cannot both insert it."""
    user_id = user.id
    device = await find_device(db, user_id, device_id)
    if device:
        return device
    device = Device(user_id=user_id, device_id=device_id, mpin_fail_count=0)
    db.add(device)
    try:
        await db.commit()
    except IntegrityError:
        await db.rollback()
        await db.refresh(user)
        device = (await db.execute(_query(user_id, device_id))).scalar_one()
    return device


def _expired(device: Device, now_ms: int) -> bool:
    return (
        device.last_login_at is None
        or now_ms - device.last_login_at > settings.DEVICE_TRUST_DAYS * DAY_MS
    )


def is_known(device: Device | None, now_ms: int) -> bool:
    return bool(
        device
        and device.trusted_at is not None
        and device.revoked_at is None
        and device.otp_required_at is None
        and not _expired(device, now_ms)
    )


def expire_trust(device: Device, now_ms: int) -> bool:
    """Clear trust that has run out. True when the row changed."""
    if device.trusted_at is None or not _expired(device, now_ms):
        return False
    device.trusted_at = None
    return True


def trust(device: Device, now_ms: int) -> None:
    """An OTP proved this device."""
    device.trusted_at = now_ms
    device.otp_required_at = None
    device.revoked_at = None
    device.revoked_reason = None


def logged_in(device: Device, now_ms: int) -> None:
    device.last_login_at = now_ms
    device.last_seen_at = now_ms
    device.mpin_fail_count = 0


async def record_failed_mpin(db: AsyncSession, device: Device) -> bool:
    """Count one wrong MPIN. True on the failure that reaches the limit."""
    now = _now()
    await db.execute(
        update(Device)
        .where(Device.id == device.id)
        .values(mpin_fail_count=Device.mpin_fail_count + 1, last_seen_at=now)
    )
    await db.refresh(device)
    limit = settings.DEVICE_MPIN_FAILS_BEFORE_OTP
    if device.mpin_fail_count >= limit and device.otp_required_at is None:
        device.otp_required_at = now
    return device.mpin_fail_count == limit
```

- [x] **Step 4: Add the signup device row.** In `signup`, before `add_event`:

```python
    if req.device_id:
        now = int(time.time() * 1000)
        device = Device(user_id=user.id, device_id=req.device_id)
        if jti:
            trust(device, now)
        logged_in(device, now)
        db.add(device)
```

- [x] **Step 5: Rewrite `login`.** Import `Device` from `app.models.device`, `discard_pass` from `app.core.auth_pass`, and `expire_trust, find_device, get_or_create_device, is_known, logged_in, record_failed_mpin, trust` from `app.core.device_trust`.

```python
@router.post("/login", response_model=AuthSession)
async def login(
    req: LoginRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    require_device_id(req.device_id)
    phone = _clean_phone(req.phone)

    # Check if account is already locked
    fail_key = f"mpin_fail:{phone}"
    current_fails = int(await redis.get(fail_key) or 0)
    if current_fails >= MAX_MPIN_FAILS_PER_PHONE:
        raise _unauthorized({"code": "ACCOUNT_LOCKED"})

    user = await _user_for_phone(db, phone)
    usable = bool(user and user.is_active and user.mpin_hash)
    now = int(time.time() * 1000)
    device = None
    if usable and req.device_id:
        device = await find_device(db, user.id, req.device_id)
        if device and settings.OTP_MODE != "off" and expire_trust(device, now):
            await db.commit()
    # An unknown phone is never a known device, so both get the same answer.
    jti = await pass_for_route(
        redis, req.login_pass, phone=phone, purposes=("new_device",),
        needed=not is_known(device, now),
    )

    event = dict(phone=phone, ip=request_ip(request), device_id=req.device_id)
    if not usable:
        add_event(db, "login_failed", user_id=user.id if user else None, **event)
        await db.commit()
        raise _unauthorized({"code": "MPIN_INVALID", "attempts_left": max(0, MAX_MPIN_FAILS_PER_PHONE - current_fails)})

    if req.device_id and device is None:
        device = await get_or_create_device(db, user, req.device_id)

    is_valid = await run_in_threadpool(_pin_matches, req.mpin, user.mpin_hash)
    if not is_valid:
        user_fails = await redis.incr(fail_key)
        await redis.expire(fail_key, PHONE_LOCK_S, nx=True)
        if device and await record_failed_mpin(db, device) and jti:
            await discard_pass(redis, jti)
        add_event(db, "login_failed", user_id=user.id, **event)
        await db.commit()
        if user_fails >= MAX_MPIN_FAILS_PER_PHONE:
            raise _unauthorized({"code": "ACCOUNT_LOCKED"})
        raise _unauthorized({"code": "MPIN_INVALID", "attempts_left": max(0, MAX_MPIN_FAILS_PER_PHONE - user_fails)})

    await redis.delete(fail_key)
    shop = (await db.execute(select(ShopProfile).where(ShopProfile.id == user.shop_id))).scalars().first()
    if not shop:
        raise _unauthorized()
    if jti:
        await consume_pass(redis, jti)
        user.phone_verified_at = now
    if device:
        if jti:
            trust(device, now)
        logged_in(device, now)
    add_event(db, "login", user_id=user.id, **event)
    return await _issue_session(db, user, shop, device_id=req.device_id)
```

- [x] **Step 6: Run** the same three files as Task 2. Expected: all pass.

- [x] **Step 7: Commit** `feat(otp): device trust and new-device login`

---

## Task 4: refresh, reuse and logout

**Files:**
- Create: `backend/app/core/session_revoke.py`
- Modify: `backend/app/api/v1/endpoints/auth.py` (`refresh`, `logout`)
- Test: `backend/tests/test_auth_s4.py`

**Interfaces:**
- Consumes: `add_event`, `require_device_id`.
- Produces: `revoke_family_on_reuse(db, jti: str, ip: str | None) -> bool` (commits when true); `revoke_all_sessions(db, user_id: str, reason: str, now_ms: int) -> None` (caller commits).

- [ ] **Step 1: Write the failing tests** (append)

```python
async def _refresh(client, token, device_id=DEVICE):
    return await client.post(f"{URL}/refresh", json={"refresh_token": token, "device_id": device_id})


@pytest.mark.asyncio
async def test_reuse_revokes_that_family_only(client, redis, db_sessionmaker):
    first = (await _signup(client, redis))["refresh_token"]
    token = await _pass(redis, "new_device")
    other = (await _login(client, OTHER, login_pass=token)).json()["refresh_token"]
    child = (await _refresh(client, first)).json()["refresh_token"]

    assert _code(await _refresh(client, first)) == (401, "REFRESH_REUSE")
    assert _code(await _refresh(client, child)) == (401, "REFRESH_REUSE")
    assert (await _refresh(client, other, OTHER)).status_code == 200
    device = await _device(db_sessionmaker)
    assert device.trusted_at is None and device.otp_required_at
    assert (await _device(db_sessionmaker, OTHER)).trusted_at
    assert "refresh_reuse" in await _event_names(db_sessionmaker)
    assert _code(await _login(client)) == (401, "PASS_REQUIRED")


@pytest.mark.asyncio
async def test_logged_out_token_is_invalid_not_reuse(client, redis, db_sessionmaker):
    token = (await _signup(client, redis))["refresh_token"]
    assert (await client.post(f"{URL}/logout", json={"refresh_token": token})).status_code == 204
    assert _code(await _refresh(client, token)) == (401, "INVALID_REFRESH")
    assert "logout" in await _event_names(db_sessionmaker)
    assert (await _login(client)).status_code == 200  # logout keeps trust


@pytest.mark.asyncio
async def test_refresh_requires_device_id(client, redis):
    token = (await _signup(client, redis))["refresh_token"]
    response = await client.post(f"{URL}/refresh", json={"refresh_token": token})
    assert _code(response) == (400, "DEVICE_ID_REQUIRED")
    assert _code(await _refresh(client, "junk")) == (401, "INVALID_REFRESH")
```

- [ ] **Step 2: Run and see them fail.**

- [ ] **Step 3: Create `backend/app/core/session_revoke.py`**

```python
"""Revoke refresh tokens and device trust."""
import time

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.auth_events import add_event
from app.models.device import Device
from app.models.refresh_token import RefreshToken
from app.models.user import User

_REUSE_REASONS = ("rotated", "reuse")


async def revoke_family_on_reuse(db: AsyncSession, jti: str, ip: str | None) -> bool:
    """False when this jti was not rotated away. Otherwise revoke its family and commit."""
    row = (await db.execute(
        select(RefreshToken)
        .where(RefreshToken.jti == jti)
        .execution_options(populate_existing=True)
    )).scalars().first()
    if not row or row.revoked_reason not in _REUSE_REASONS:
        return False
    now = int(time.time() * 1000)
    user = await db.get(User, row.user_id)
    if row.family_id:
        await db.execute(
            update(RefreshToken)
            .where(RefreshToken.family_id == row.family_id, RefreshToken.revoked_at.is_(None))
            .values(revoked_at=now, revoked_reason="reuse")
        )
    if row.device_id:
        await db.execute(
            update(Device)
            .where(Device.user_id == row.user_id, Device.device_id == row.device_id)
            .values(trusted_at=None, otp_required_at=now)
        )
    add_event(
        db, "refresh_reuse", phone=user.phone_number if user else None, ip=ip,
        user_id=row.user_id, device_id=row.device_id,
    )
    await db.commit()
    return True


async def revoke_all_sessions(db: AsyncSession, user_id: str, reason: str, now_ms: int) -> None:
    """Every refresh token and every device's trust. logout_everywhere also revokes the devices."""
    await db.execute(
        update(RefreshToken)
        .where(RefreshToken.user_id == user_id, RefreshToken.revoked_at.is_(None))
        .values(revoked_at=now_ms, revoked_reason=reason)
    )
    values: dict = {"trusted_at": None}
    if reason == "logout_everywhere":
        values.update(revoked_at=now_ms, revoked_reason=reason)
    await db.execute(update(Device).where(Device.user_id == user_id).values(**values))
```

- [ ] **Step 4: Change `refresh` and `logout` in `auth.py`.** Add a helper:

```python
def _invalid_refresh() -> HTTPException:
    # off keeps the string detail that builds in the field already receive.
    if settings.OTP_MODE == "off":
        return _unauthorized("INVALID_REFRESH")
    return _unauthorized({"code": "INVALID_REFRESH"})
```

In `refresh`:
- Signature: `async def refresh(req: RefreshRequest, request: Request, db: AsyncSession = Depends(get_db)):`
- First line: `require_device_id(req.device_id)`
- Replace all four `raise _unauthorized("INVALID_REFRESH")` with `raise _invalid_refresh()`.
- Replace the `rowcount` block with:

```python
    if res.rowcount != 1:
        await db.rollback()
        if settings.OTP_MODE != "off" and await revoke_family_on_reuse(db, payload["jti"], request_ip(request)):
            raise HTTPException(status.HTTP_401_UNAUTHORIZED, detail={"code": "REFRESH_REUSE"})
        raise _invalid_refresh()
```

- Before the final `await db.commit()`:

```python
    add_event(
        db, "refresh", phone=user.phone_number, ip=request_ip(request),
        user_id=user.id, device_id=device_id,
    )
```

`logout` becomes:

```python
@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(req: LogoutRequest, request: Request, db: AsyncSession = Depends(get_db)):
    try:
        payload = decode_token(req.refresh_token)
    except HTTPException:
        return Response(status_code=status.HTTP_204_NO_CONTENT)
    if payload.get("type") == "refresh" and payload.get("jti"):
        res = await db.execute(
            update(RefreshToken)
            .where(RefreshToken.jti == payload["jti"], RefreshToken.revoked_at.is_(None))
            .values(revoked_at=int(time.time() * 1000), revoked_reason="logout")
        )
        if res.rowcount == 1:
            add_event(
                db, "logout", ip=request_ip(request),
                user_id=payload.get("sub"), device_id=payload.get("device_id"),
            )
        await db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)
```

- [ ] **Step 5: Run** the three files. Expected: all pass, including the existing `off` mode replay assertion in `test_auth_otp_contract.py`.

- [ ] **Step 6: Commit** `feat(otp): revoke the token family on refresh reuse`

---

## Task 5: `mpin/reset` and logout everywhere

**Files:**
- Modify: `backend/app/api/v1/endpoints/auth_otp.py`
- Test: `backend/tests/test_auth_s4.py`

**Interfaces:**
- Consumes: `check_pass`, `consume_pass`, `find_device`, `trust`, `logged_in`, `revoke_all_sessions`, `add_event`, and from `auth.py`: `_issue_session`, `_is_bcrypt`, `_user_for_phone`.

- [ ] **Step 1: Write the failing tests** (append)

```python
async def _reset(client, token, device_id=OTHER, mpin="9999"):
    body = {"phone": PHONE, "reset_pass": token, "new_mpin": mpin, "device_id": device_id}
    return await client.post(f"{URL}/mpin/reset", json=body)


@pytest.mark.asyncio
@pytest.mark.parametrize("purpose, event", [
    ("forgot_mpin", "mpin_reset"), ("legacy_reset", "legacy_reset"),
])
async def test_reset_revokes_all_and_trusts_one_device(client, redis, db_sessionmaker, purpose, event):
    old = (await _signup(client, redis))["refresh_token"]
    await redis.set(f"mpin_fail:{PHONE}", 10)
    response = await _reset(client, await _pass(redis, purpose))
    assert response.status_code == 200, response.text

    assert _code(await _refresh(client, old)) == (401, "INVALID_REFRESH")
    assert (await _device(db_sessionmaker)).trusted_at is None
    assert (await _device(db_sessionmaker, OTHER)).trusted_at
    assert (await _login(client, OTHER, mpin="9999")).status_code == 200  # lock cleared
    assert (await _refresh(client, response.json()["refresh_token"], OTHER)).status_code == 200
    reasons = {t.revoked_reason for t in await _rows(db_sessionmaker, RefreshToken) if t.device_id == DEVICE}
    assert reasons == {purpose}
    assert event in await _event_names(db_sessionmaker)


@pytest.mark.asyncio
async def test_reset_refusals(client, redis, db_sessionmaker):
    assert _code(await _reset(client, await _pass(redis, "new_device"))) == (401, "PASS_PURPOSE")
    assert _code(await _reset(client, await _pass(redis, "forgot_mpin"))) == (404, "ACCOUNT_NOT_FOUND")
    async with db_sessionmaker() as session:
        session.add(User(phone_number=PHONE, name="Staff", role="MUNIM", mpin_hash=None))
        await session.commit()
    assert _code(await _reset(client, await _pass(redis, "legacy_reset"))) == (403, "ACCOUNT_DISABLED")


@pytest.mark.asyncio
async def test_reset_pass_works_once(client, redis):
    await _signup(client, redis)
    token = await _pass(redis, "forgot_mpin")
    assert (await _reset(client, token)).status_code == 200
    assert _code(await _reset(client, token)) == (401, "PASS_USED")


@pytest.mark.asyncio
async def test_logout_everywhere(client, redis, db_sessionmaker):
    first = (await _signup(client, redis))["refresh_token"]
    token = await _pass(redis, "new_device")
    second = (await _login(client, OTHER, login_pass=token)).json()["refresh_token"]

    url = f"{URL}/logout-everywhere"
    assert (await client.post(url, json={"refresh_token": first})).status_code == 204
    assert _code(await client.post(url, json={"refresh_token": first})) == (401, "INVALID_REFRESH")
    assert _code(await _refresh(client, second, OTHER)) == (401, "INVALID_REFRESH")
    for device in await _rows(db_sessionmaker, Device):
        assert device.trusted_at is None and device.revoked_at
    assert "logout_everywhere" in await _event_names(db_sessionmaker)

    again = await _pass(redis, "new_device")
    assert (await _login(client, login_pass=again)).status_code == 200
    assert (await _login(client)).status_code == 200
```

- [ ] **Step 2: Run and see them fail** with 501.

- [ ] **Step 3: Implement both routes** in `auth_otp.py`. New imports: `_issue_session` with the other `auth` imports; `get_password_hash, decode_token` from `app.core.security`; `check_pass, consume_pass` from `app.core.auth_pass`; `find_device, logged_in, trust` from `app.core.device_trust`; `revoke_all_sessions` from `app.core.session_revoke`; `select` from `sqlalchemy`; `run_in_threadpool` from `starlette.concurrency`; `Device`, `RefreshToken`, `ShopProfile` models; `AuthSession` is already a response schema import (add it if missing). Add `(501, "NOT_IMPLEMENTED while OTP_MODE=off")` text to both route `responses` in place of "until S4".

```python
def _require_s4() -> None:
    if settings.OTP_MODE == "off":
        _not_implemented("S4")


async def reset_mpin(
    req: MpinResetRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    """Set a new MPIN, revoke every session, and trust this device only."""
    _require_s4()
    jti, purpose = await check_pass(
        redis, req.reset_pass, phone=req.phone, purposes=("forgot_mpin", "legacy_reset"),
    )
    user = await _user_for_phone(db, req.phone)
    if user is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, detail={"code": "ACCOUNT_NOT_FOUND"})
    legacy_staff = not _is_bcrypt(user.mpin_hash) and user.role != "OWNER"
    shop = (await db.execute(select(ShopProfile).where(ShopProfile.id == user.shop_id))).scalars().first()
    # The refusal for a missing shop keeps the pass: nothing was changed.
    if not user.is_active or legacy_staff or (shop is None):
        raise HTTPException(status.HTTP_403_FORBIDDEN, detail={"code": "ACCOUNT_DISABLED"})
    new_hash = await run_in_threadpool(get_password_hash, req.new_mpin)
    await consume_pass(redis, jti)

    now = int(time.time() * 1000)
    user.mpin_hash = new_hash
    user.phone_verified_at = now
    await revoke_all_sessions(db, user.id, purpose, now)
    device = await find_device(db, user.id, req.device_id)
    if device is None:
        device = Device(user_id=user.id, device_id=req.device_id)
        db.add(device)
    trust(device, now)
    logged_in(device, now)
    add_event(
        db, "legacy_reset" if purpose == "legacy_reset" else "mpin_reset",
        phone=req.phone, ip=request_ip(request), purpose=purpose,
        user_id=user.id, device_id=req.device_id,
    )
    session = await _issue_session(db, user, shop, device_id=req.device_id)  # commits
    await redis.delete(f"mpin_fail:{req.phone}")
    return session
```

`test_reset_refusals` creates a user with no shop and expects 403, which this covers.

```python
async def logout_everywhere(
    req: LogoutEverywhereRequest, request: Request, db: AsyncSession = Depends(get_db),
):
    """Revoke every session and every device. No new session."""
    _require_s4()
    invalid = HTTPException(status.HTTP_401_UNAUTHORIZED, detail={"code": "INVALID_REFRESH"})
    try:
        payload = decode_token(req.refresh_token)
    except HTTPException:
        raise invalid from None
    if payload.get("type") != "refresh" or not payload.get("jti"):
        raise invalid
    now = int(time.time() * 1000)
    row = (await db.execute(
        select(RefreshToken).where(
            RefreshToken.jti == payload["jti"],
            RefreshToken.revoked_at.is_(None),
            RefreshToken.expires_at > now,
        )
    )).scalars().first()
    if row is None:
        raise invalid
    user = await db.get(User, row.user_id)
    await revoke_all_sessions(db, row.user_id, "logout_everywhere", now)
    add_event(
        db, "logout_everywhere", phone=user.phone_number if user else None,
        ip=request_ip(request), user_id=row.user_id, device_id=row.device_id,
    )
    await db.commit()
```

- [ ] **Step 4: Run** the three files. Expected: all pass. The contract test still sees 501 in `off` mode.

- [ ] **Step 5: Commit** `feat(otp): mpin reset and logout everywhere`

---

## Task 6: delivery status on `auth_events`

The `(wamid, status)` pair is already persisted by `0005_webhook_dedupe`. This task copies the latest status onto the `otp_requested` row.

**Files:**
- Modify: `backend/app/core/auth_events.py`, `backend/app/api/v1/endpoints/webhooks.py`
- Test: `backend/tests/test_auth_s4.py`

**Interfaces:**
- Produces: `record_delivery(db, wamid: str, status: str, error_code: int | None) -> None` (commits).

- [ ] **Step 1: Write the failing test** (append; add `import hashlib, hmac, json` at the top)

```python
async def _webhook(client, wamid, name, errors=None):
    status_row = {"id": wamid, "status": name, **({"errors": errors} if errors else {})}
    body = json.dumps({"entry": [{"changes": [{"value": {"statuses": [status_row]}}]}]}).encode()
    signature = "sha256=" + hmac.new(b"test-app-secret", body, hashlib.sha256).hexdigest()
    return await client.post(
        "/api/v1/webhooks/whatsapp", content=body, headers={"x-hub-signature-256": signature},
    )


@pytest.mark.asyncio
async def test_delivery_status_lands_on_the_request_event(client, sender, monkeypatch, db_sessionmaker):
    monkeypatch.setattr(settings, "WHATSAPP_APP_SECRET", "test-app-secret")
    await _otp(client, "request")
    wamid = (await _rows(db_sessionmaker, AuthEvent))[0].wamid
    for name in ("delivered", "sent"):  # Meta does not promise order
        assert (await _webhook(client, wamid, name)).status_code == 200
    row = (await _rows(db_sessionmaker, AuthEvent))[0]
    assert row.status == "delivered" and row.error_code is None

    await _webhook(client, wamid, "failed", errors=[{"code": 131026}])
    row = (await _rows(db_sessionmaker, AuthEvent))[0]
    assert row.status == "failed" and row.error_code == "131026"
```

- [ ] **Step 2: Run and see it fail** (`status` is None).

- [ ] **Step 3: Add to `auth_events.py`** (imports: `from sqlalchemy import or_, update`)

```python
_STATUS_ORDER = ("sent", "delivered", "read", "failed")


async def record_delivery(db: AsyncSession, wamid: str, status: str, error_code: int | None) -> None:
    """Move the otp_requested row forward. A late, earlier status changes nothing."""
    if settings.OTP_MODE == "off" or status not in _STATUS_ORDER:
        return
    earlier = _STATUS_ORDER[: _STATUS_ORDER.index(status)]
    await db.execute(
        update(AuthEvent)
        .where(
            AuthEvent.wamid == wamid,
            AuthEvent.event == "otp_requested",
            or_(AuthEvent.status.is_(None), AuthEvent.status.in_(earlier)),
        )
        .values(status=status, error_code=None if error_code is None else str(error_code))
    )
    await db.commit()
```

- [ ] **Step 4: Call it.** In `webhooks.py`, right after `hook.record(update)`:

```python
        await record_delivery(db, update.wamid, update.status, update.error_code)
```

- [ ] **Step 5: Run** `... -m pytest tests/test_auth_s4.py tests/test_whatsapp_webhook.py -q`. Expected: all pass.

- [ ] **Step 6: Commit** `feat(otp): keep WhatsApp delivery status on the request event`

---

## Task 7: one month session

**Files:**
- Modify: `backend/app/config.py`, `backend/app/core/device_trust.py`, `backend/app/api/v1/endpoints/auth.py` (`_issue_session`, `refresh`), `backend/app/models/device.py` (docstring), `backend/.env.example`, `backend/tests/test_config.py`
- Test: `backend/tests/test_auth_s4.py`

**Interfaces:**
- Consumes: `DAY_MS` from `app.core.device_trust` (Task 3).
- Produces: `settings.SESSION_DAYS = 30`; `_session_expiry(exp_ms: int, parent_ms: int | None = None) -> int`.

The `refresh_tokens.expires_at` row decides when a session ends, because `refresh` already requires `expires_at > now`. The JWT `exp` stays at 90 days.

- [ ] **Step 1: Write the failing tests** (append; add `time`, `sqlalchemy.update` and `RefreshToken` imports if missing). In the same file, replace `test_trust_ends_after_180_days` with the first test below.

```python
DAY = 86_400_000


async def _expiries(db_sessionmaker):
    return [row.expires_at for row in await _rows(db_sessionmaker, RefreshToken)]


@pytest.mark.asyncio
async def test_trust_ends_30_days_after_the_otp(client, redis, db_sessionmaker):
    await _signup(client, redis)
    old = (await _device(db_sessionmaker)).trusted_at - 31 * DAY
    await _set_device(db_sessionmaker, trusted_at=old)  # last_login_at stays recent
    assert _code(await _login(client)) == (401, "PASS_REQUIRED")
    assert (await _device(db_sessionmaker)).trusted_at is None


@pytest.mark.asyncio
async def test_rotation_keeps_the_sign_in_expiry(client, redis, db_sessionmaker):
    before = int(time.time() * 1000)
    token = (await _signup(client, redis))["refresh_token"]
    [first] = await _expiries(db_sessionmaker)
    assert before + 30 * DAY - 1000 <= first <= int(time.time() * 1000) + 30 * DAY
    assert (await _refresh(client, token)).status_code == 200
    assert await _expiries(db_sessionmaker) == [first, first]


@pytest.mark.asyncio
async def test_session_past_its_end_cannot_refresh(client, redis, db_sessionmaker):
    token = (await _signup(client, redis))["refresh_token"]
    async with db_sessionmaker() as session:
        await session.execute(update(RefreshToken).values(expires_at=int(time.time() * 1000) - 1))
        await session.commit()
    assert _code(await _refresh(client, token)) == (401, "INVALID_REFRESH")


@pytest.mark.asyncio
async def test_off_mode_session_keeps_90_days(client, monkeypatch, db_sessionmaker):
    monkeypatch.setattr(settings, "OTP_MODE", "off")
    assert (await client.post(f"{URL}/signup", json=_signup_body())).status_code == 200
    [expires] = await _expiries(db_sessionmaker)
    assert expires - int(time.time() * 1000) > 89 * DAY
```

- [ ] **Step 2: Run and see them fail.** The first three fail; the `off` test passes already.

- [ ] **Step 3: Settings.** In `config.py` replace the `DEVICE_TRUST_DAYS` comment and value, and add `SESSION_DAYS`:

```python
    # Days after trusted_at (the last OTP) before a device must do OTP and MPIN again.
    DEVICE_TRUST_DAYS: int = 30
    # With OTP_MODE not off, a session ends this many days after sign-in.
    SESSION_DAYS: int = 30
```

In `.env.example` set `DEVICE_TRUST_DAYS=30` and add `SESSION_DAYS=30`. In `tests/test_config.py` change the `DEVICE_TRUST_DAYS` assertion to 30. Update the `models/device.py` docstring from `last_login_at` to `trusted_at` for the trust window.

- [ ] **Step 4: In `device_trust.py`** count trust from the OTP:

```python
def _expired(device: Device, now_ms: int) -> bool:
    return (
        device.trusted_at is None
        or now_ms - device.trusted_at > settings.DEVICE_TRUST_DAYS * DAY_MS
    )
```

- [ ] **Step 5: In `auth.py`** import `DAY_MS` from `app.core.device_trust` and add:

```python
def _session_expiry(exp_ms: int, parent_ms: int | None = None) -> int:
    """off: the token's own 90 days. Otherwise 30 days from sign-in; a rotation never extends it."""
    if settings.OTP_MODE == "off":
        return exp_ms
    cap = int(time.time() * 1000) + settings.SESSION_DAYS * DAY_MS
    return min(exp_ms, cap, parent_ms or cap)
```

In `_issue_session` store `expires_at=_session_expiry(exp_ms)`. In `refresh` store `expires_at=_session_expiry(exp_ms, existing.expires_at)`. A token issued under `off` gets at most 30 days from its first rotation after the switch.

- [ ] **Step 6: Run** the full suite. Expected: all pass.

- [ ] **Step 7: Commit** `feat(otp): end a session 30 days after sign-in`

---

## Task 8: allow the modes when deployed, and record

**Files:**
- Modify: `backend/app/config.py`, `backend/tests/test_config.py`, `docs/auth-otp-contract.md`, `PROGRESS.md`, `FEATURES.json`, `docs/STATUS.md`

- [ ] **Step 1: Change the config test.** Replace `test_deployed_env_refuses_otp_mode_until_s4` with:

```python
@pytest.mark.parametrize("env", ["staging", "prod"])
@pytest.mark.parametrize("mode", ["optional", "required"])
def test_deployed_env_accepts_otp_mode_with_peppers(env, mode):
    s = _deployed(
        APP_ENV=env,
        OTP_MODE=mode,
        AUTH_EVENT_PEPPER=secrets.token_hex(32),
        OTP_PEPPER=secrets.token_hex(32),
    )
    assert s.OTP_MODE == mode
```

- [ ] **Step 2: Run and see it fail** with the S4 `ValueError`.

- [ ] **Step 3: In `config.py`** delete only the last `raise ValueError(... "Pass-token enforcement ships in slice S4. Keep OTP_MODE=off until then.")`. The pepper checks above it stay.

- [ ] **Step 4: Update `docs/auth-otp-contract.md`.**
  - Line 7 becomes: `OTP_MODE` defaults to `off`, which keeps today's MPIN behaviour. Move to `optional` only after S4 is deployed and the rollout checks pass.
  - Under "OTP_MODE", replace "Staging and prod refuse to boot with `optional` or `required` until S4 ships. Development loads all three." with "Staging and prod boot with `optional` or `required` only when both peppers are set and differ."
  - Under "Known device", add the rows' missing rule: "A pass on this device also clears `revoked_at` and `revoked_reason`."
  - Add the four confirmed choices from this plan to "Deviations".
  - One month session: with `OTP_MODE` not `off`, a session ends 30 days after sign-in and rotation keeps that end; `off` keeps 90 days. Device trust is 30 days from `trusted_at`, replacing 180 days from `last_login_at`, in the flow diagram, the rules, deviation 4, the trust table and the env tables (add `SESSION_DAYS`).
  - In "S1 versus later slices" nothing changes.

- [ ] **Step 5: Run the full suite and check the head**

Run: `... -m pytest -q` then `PYTHONPATH=. /Users/appworx/Desktop/Vivek-K/projects/MandiSamiti/backend/.venv/bin/python -m alembic heads`
Expected: 0 failures (369 baseline plus the new tests, 1 skipped); one head `0006_six_r_other_serials`.

- [ ] **Step 6: Record.** Append a `PROGRESS.md` entry (changes, the real pytest numbers, unverified list below), add or update the OTP entry at the end of `FEATURES.json` with status `failing`, and update the `feature/otp-login` row in `docs/STATUS.md`.

- [ ] **Step 7: Commit** `feat(otp): allow optional and required modes when deployed`. Do not push without Vivek's yes.

---

## Not covered by this plan

- Unverified after the build: Postgres, real Redis, real WhatsApp, device, deploy.
- Before any deploy with a mode other than `off`: the read-only server check of the client address behind Docker (`TRUSTED_PROXY_IPS`), with Vivek's yes.
- Access tokens already issued stay valid until they expire after a revoke.
- A refresh that is in flight during a revoke-all could still store its new token.
- `auth_events.wamid` has no index. Add one with the purge job.
- App screens, `device_id` generation, the purge job, SMS and key rotation.
- App slice: when the server rejects the session, lock to the sign-in screen (OTP plus MPIN). No client-side date check. Keep every local entry and sync after sign-in.
