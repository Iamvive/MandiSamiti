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
