"""Slice S4: passes, device trust, refresh reuse, resets, and auth_events."""
import pytest
import pytest_asyncio
from sqlalchemy import select

from app.config import settings
from app.core import otp_service
from app.core.auth_hmac import hmac_sha256_hex
from app.core.redis_client import get_redis
from app.core.security import create_access_token, decode_token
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
