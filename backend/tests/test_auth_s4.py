"""Slice S4: passes, device trust, refresh reuse, resets, and auth_events."""
import asyncio
import hashlib
import hmac
import json
import time

import pytest
import pytest_asyncio
from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.api.v1.endpoints import auth as auth_routes
from app.config import settings
from app.core import otp_service
from app.core.auth_hmac import hmac_sha256_hex
from app.core.redis_client import get_redis
from app.core.security import create_access_token, decode_token
from app.core.whatsapp_sender import FakeWhatsAppSender, WhatsAppSendError
from app.database import Base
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


@pytest_asyncio.fixture
async def db_sessionmaker(tmp_path):
    """A file database: parallel requests need one connection each."""
    engine = create_async_engine(f"sqlite+aiosqlite:///{tmp_path}/s4.db")
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    yield async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)
    await engine.dispose()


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


async def _pass(redis, purpose="signup", phone=PHONE, device_id=DEVICE) -> str:
    token, _ = await otp_service.issue_pass(redis, purpose=purpose, phone=phone, device_id=device_id)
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
    token = await _pass(redis, "new_device", device_id=OTHER)
    assert (await _login(client, OTHER, login_pass=token)).status_code == 200
    assert (await _device(db_sessionmaker, OTHER)).trusted_at
    assert (await _login(client, OTHER)).status_code == 200


@pytest.mark.asyncio
async def test_unknown_phone_answers_like_a_new_device(client):
    assert _code(await _login(client)) == (401, "PASS_REQUIRED")


@pytest.mark.asyncio
async def test_wrong_mpin_keeps_the_pass(client, redis):
    await _signup(client, redis)
    token = await _pass(redis, "new_device", device_id=OTHER)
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
    token = await _pass(redis, "new_device", device_id=OTHER)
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
async def test_optional_mode_mpin_only_login_does_not_trust(client, monkeypatch, db_sessionmaker):
    monkeypatch.setattr(settings, "OTP_MODE", "optional")
    assert (await client.post(f"{URL}/signup", json=_signup_body(device_id=DEVICE))).status_code == 200
    assert (await _login(client, OTHER)).status_code == 200
    for row in await _rows(db_sessionmaker, Device):
        assert row.trusted_at is None and row.last_login_at


async def _refresh(client, token, device_id=DEVICE):
    return await client.post(f"{URL}/refresh", json={"refresh_token": token, "device_id": device_id})


@pytest.mark.asyncio
async def test_reuse_revokes_that_family_only(client, redis, db_sessionmaker):
    first = (await _signup(client, redis))["refresh_token"]
    token = await _pass(redis, "new_device", device_id=OTHER)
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
    response = await _reset(client, await _pass(redis, purpose, device_id=OTHER))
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
    assert _code(await _reset(client, await _pass(redis, "new_device", device_id=OTHER))) == (401, "PASS_PURPOSE")
    assert _code(await _reset(client, await _pass(redis, "forgot_mpin", device_id=OTHER))) == (404, "ACCOUNT_NOT_FOUND")
    async with db_sessionmaker() as session:
        session.add(User(phone_number=PHONE, name="Staff", role="MUNIM", mpin_hash=None))
        await session.commit()
    assert _code(await _reset(client, await _pass(redis, "legacy_reset", device_id=OTHER))) == (403, "ACCOUNT_DISABLED")


@pytest.mark.asyncio
async def test_reset_pass_works_once(client, redis):
    await _signup(client, redis)
    token = await _pass(redis, "forgot_mpin", device_id=OTHER)
    assert (await _reset(client, token)).status_code == 200
    assert _code(await _reset(client, token)) == (401, "PASS_USED")


@pytest.mark.asyncio
async def test_logout_everywhere(client, redis, db_sessionmaker):
    first = (await _signup(client, redis))["refresh_token"]
    token = await _pass(redis, "new_device", device_id=OTHER)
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


@pytest.fixture
def pin_checks(monkeypatch):
    """Count the MPIN comparisons that really run."""
    calls = []
    real = auth_routes._pin_matches

    def counted(plain, stored):
        calls.append(plain)
        return real(plain, stored)

    monkeypatch.setattr(auth_routes, "_pin_matches", counted)
    return calls


async def _burst(client, count, **extra):
    responses = await asyncio.gather(*(_login(client, mpin="0000", **extra) for _ in range(count)))
    return [_code(r) for r in responses]


@pytest.mark.asyncio
async def test_parallel_guesses_stop_at_the_device_limit(client, redis, db_sessionmaker, pin_checks):
    await _signup(client, redis)
    codes = await _burst(client, 8)
    assert len(pin_checks) == 5
    assert codes.count((401, "PASS_REQUIRED")) == 3
    assert (await _device(db_sessionmaker)).otp_required_at


@pytest.mark.asyncio
async def test_parallel_guesses_stop_at_the_phone_lock(client, redis, monkeypatch, pin_checks):
    monkeypatch.setattr(settings, "OTP_MODE", "optional")
    await _signup(client, redis)
    codes = await _burst(client, 15)
    assert len(pin_checks) == 10
    assert codes.count((401, "MPIN_INVALID")) == 9
    assert codes.count((401, "ACCOUNT_LOCKED")) == 6


async def _verified_pass(client, sender, purpose="signup", device_id=DEVICE) -> str:
    """A pass from the real routes, for the device that did the OTP."""
    assert (await _otp(client, "request", purpose=purpose, device_id=device_id)).status_code == 202
    code = sender.sent[-1][1]
    response = await _otp(client, "verify", purpose=purpose, device_id=device_id, code=code)
    assert response.status_code == 200, response.text
    return response.json()["pass_token"]


@pytest.mark.asyncio
async def test_signup_pass_works_only_on_the_otp_device(client, sender):
    token = await _verified_pass(client, sender)
    body = _signup_body(signup_pass=token)
    response = await client.post(f"{URL}/signup", json={**body, "device_id": OTHER})
    assert _code(response) == (401, "PASS_INVALID")
    response = await client.post(f"{URL}/signup", json={**body, "device_id": DEVICE})
    assert response.status_code == 200, response.text


@pytest.mark.asyncio
async def test_login_pass_works_only_on_the_otp_device(client, redis, sender, db_sessionmaker):
    await _signup(client, redis)
    token = await _verified_pass(client, sender, "new_device", OTHER)
    response = await _login(client, "third-device-0001", login_pass=token)
    assert _code(response) == (401, "PASS_INVALID")
    assert [d.device_id for d in await _rows(db_sessionmaker, Device)] == [DEVICE]
    assert (await _login(client, OTHER, login_pass=token)).status_code == 200


@pytest.mark.asyncio
async def test_reset_pass_works_only_on_the_otp_device(client, redis, sender):
    await _signup(client, redis)
    token = await _verified_pass(client, sender, "forgot_mpin", OTHER)
    assert _code(await _reset(client, token, DEVICE)) == (401, "PASS_INVALID")
    assert (await _reset(client, token, OTHER)).status_code == 200


@pytest.mark.asyncio
async def test_optional_mode_pass_needs_the_device_id(client, sender, monkeypatch):
    monkeypatch.setattr(settings, "OTP_MODE", "optional")
    token = await _verified_pass(client, sender)
    response = await client.post(f"{URL}/signup", json=_signup_body(signup_pass=token))
    assert _code(response) == (401, "PASS_INVALID")


@pytest.mark.asyncio
async def test_later_replay_does_not_remove_new_trust(client, redis, db_sessionmaker):
    first = (await _signup(client, redis))["refresh_token"]
    assert (await _refresh(client, first)).status_code == 200
    assert _code(await _refresh(client, first)) == (401, "REFRESH_REUSE")
    token = await _pass(redis, "new_device")
    fresh = (await _login(client, login_pass=token)).json()["refresh_token"]

    assert _code(await _refresh(client, first)) == (401, "REFRESH_REUSE")
    device = await _device(db_sessionmaker)
    assert device.trusted_at and device.otp_required_at is None
    assert (await _refresh(client, fresh)).status_code == 200
    assert (await _login(client)).status_code == 200
    assert (await _event_names(db_sessionmaker)).count("refresh_reuse") == 2


@pytest.mark.asyncio
async def test_replay_with_only_an_expired_session_keeps_trust(client, redis, db_sessionmaker):
    first = (await _signup(client, redis))["refresh_token"]
    assert (await _refresh(client, first)).status_code == 200
    async with db_sessionmaker() as session:
        await session.execute(
            update(RefreshToken).where(RefreshToken.revoked_at.is_(None)).values(expires_at=1)
        )
        await session.commit()
    assert _code(await _refresh(client, first)) == (401, "REFRESH_REUSE")
    assert (await _device(db_sessionmaker)).trusted_at
