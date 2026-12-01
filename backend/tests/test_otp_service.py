"""Contract tests for POST /otp/request and /otp/verify (slice S2). See docs/auth-otp-contract.md."""
import asyncio
import re

import pytest
import pytest_asyncio
from sqlalchemy import select

from app.config import settings
from app.core import otp_service
from app.core.auth_hmac import hmac_sha256_hex
from app.core.redis_client import get_redis
from app.core.security import decode_token, get_password_hash
from app.core.whatsapp_sender import FakeWhatsAppSender, WhatsAppSendError
from app.main import app
from app.models.user import User

URL = "/api/v1/auth/otp"
PHONE = "9876500001"
DEVICE = "device-abc12345"
PURPOSES = ("signup", "new_device", "forgot_mpin", "legacy_reset")
OTP_PEPPER = "test-otp-pepper-" + "o" * 32
EVENT_PEPPER = "test-event-pepper-" + "e" * 32
# Spelled out here, not imported, so the tests pin the contract's key format.
PHONE_KEY = hmac_sha256_hex(OTP_PEPPER, "phone:" + PHONE)
OTHER_DEVICE = "other-device-999"
DOWN = {"detail": {"code": "OTP_DELIVERY_UNAVAILABLE", "message": "try again shortly"}}


@pytest.fixture(autouse=True)
def otp_on(monkeypatch):
    monkeypatch.setattr(settings, "OTP_MODE", "optional")
    monkeypatch.setattr(settings, "OTP_PEPPER", OTP_PEPPER)
    monkeypatch.setattr(settings, "AUTH_EVENT_PEPPER", EVENT_PEPPER)
    monkeypatch.setattr(settings, "TRUSTED_PROXY_IPS", "127.0.0.1,::1")


@pytest.fixture
def sender(monkeypatch):
    fake = FakeWhatsAppSender()
    monkeypatch.setattr(otp_service, "whatsapp_sender_from_settings", lambda: fake)
    return fake


@pytest_asyncio.fixture
async def redis(client):
    return app.dependency_overrides[get_redis]()


async def _request(client, phone=PHONE, purpose="signup", device_id=DEVICE, headers=None, **extra):
    body = {"phone": phone, "purpose": purpose, "device_id": device_id, **extra}
    return await client.post(f"{URL}/request", json=body, headers=headers)


async def _verify(client, code, phone=PHONE, purpose="signup", device_id=DEVICE):
    body = {"phone": phone, "purpose": purpose, "code": code, "device_id": device_id}
    return await client.post(f"{URL}/verify", json=body)


async def _issue(client, sender, phone=PHONE, purpose="signup") -> str:
    response = await _request(client, phone=phone, purpose=purpose)
    assert response.status_code == 202, response.text
    return sender.sent[-1][1]


def _live_key(purpose: str, device_id: str = DEVICE) -> str:
    return f"otp:{purpose}:{PHONE_KEY}:{device_id}"


def _wrong(code: str) -> str:
    return f"{(int(code) + 1) % 10**6:06d}"


async def _add_user(db_sessionmaker, mpin_hash, phone=PHONE):
    async with db_sessionmaker() as session:
        session.add(User(phone_number=phone, name="Owner", mpin_hash=mpin_hash))
        await session.commit()


# --- OTP_MODE and shape ---

@pytest.mark.asyncio
async def test_off_mode_keeps_the_stub_and_sends_nothing(client, sender, redis, monkeypatch):
    monkeypatch.setattr(settings, "OTP_MODE", "off")
    for response in (await _request(client), await _verify(client, "482913")):
        assert response.status_code == 501
        assert response.json()["detail"] == {"code": "NOT_IMPLEMENTED", "slice": "S2"}
    assert sender.sent == [] and await redis.keys("*") == []


@pytest.mark.asyncio
@pytest.mark.parametrize("mode", ["optional", "required"])
async def test_sms_is_refused_and_spends_nothing(client, sender, redis, monkeypatch, mode):
    monkeypatch.setattr(settings, "OTP_MODE", mode)
    response = await _request(client, channel="sms")
    assert response.status_code == 400
    assert response.json() == {"detail": {"code": "CHANNEL_UNAVAILABLE"}}
    assert sender.sent == [] and await redis.keys("*") == []


# --- POST /otp/request ---

@pytest.mark.asyncio
async def test_request_stores_only_the_hmac(client, sender, redis):
    response = await _request(client, phone="+91 98765 00001")
    assert response.status_code == 202
    assert response.json() == {"resend_after_s": 60, "expires_in_s": 300}
    [(phone, code)] = sender.sent
    assert phone == PHONE and len(code) == 6 and code.isdigit()
    key = _live_key("signup")
    assert await redis.hgetall(key) == {
        "code_hmac": hmac_sha256_hex(OTP_PEPPER, f"{PHONE}:signup:{code}"), "fails": "0", "wamid": "wamid.fake.1",
    }
    assert 0 < await redis.ttl(key) <= 300
    assert 0 < await redis.ttl(f"otp_cooldown:{PHONE_KEY}") <= 60
    for name, window in (
        (f"otp_phone_15m:{PHONE_KEY}", 900), (f"otp_phone_1h:{PHONE_KEY}", 3600), (f"otp_phone_1d:{PHONE_KEY}", 86400),
        (f"otp_device_1h:{DEVICE}", 3600), (f"otp_device_1d:{DEVICE}", 86400), ("otp_global_1d", 86400),
    ):
        assert await redis.get(name) == "1", name
        assert 0 < await redis.ttl(name) <= window, name
    # No forwarded address came with the request, so there is no per-IP bucket.
    assert await redis.keys("otp_ip_1h:*") == []


@pytest.mark.asyncio
@pytest.mark.parametrize("purpose", PURPOSES)
async def test_request_answers_the_same_for_registered_and_unknown(client, sender, db_sessionmaker, purpose):
    await _add_user(db_sessionmaker, get_password_hash("4826"))
    known = await _request(client, purpose=purpose)
    unknown = await _request(client, phone="9876500002", purpose=purpose, device_id="other-device-999")
    assert known.status_code == unknown.status_code == 202
    assert known.content == unknown.content
    assert len(sender.sent) == 2


@pytest.mark.asyncio
async def test_resend_inside_the_cooldown_is_refused(client, sender, redis):
    await _issue(client, sender)
    response = await _request(client, purpose="forgot_mpin")
    assert response.status_code == 429
    detail = response.json()["detail"]
    assert detail["code"] == "OTP_RATE_LIMITED" and 0 < detail["retry_after_s"] <= 60
    assert len(sender.sent) == 1 and await redis.get(f"otp_phone_15m:{PHONE_KEY}") == "1"


@pytest.mark.asyncio
async def test_phone_window_counts_across_purposes(client, sender, redis):
    for purpose in PURPOSES[:3]:
        await _issue(client, sender, purpose=purpose)
        await redis.delete(f"otp_cooldown:{PHONE_KEY}")
    refused = await _request(client, purpose="legacy_reset")
    assert refused.status_code == 429 and refused.json()["detail"]["code"] == "OTP_RATE_LIMITED"
    assert 60 < refused.json()["detail"]["retry_after_s"] <= 900
    # A refused request spends nothing and leaves no cooldown behind.
    assert await redis.get(f"otp_phone_15m:{PHONE_KEY}") == "3"
    assert await redis.get(f"otp_phone_1h:{PHONE_KEY}") == "3"
    assert await redis.exists(f"otp_cooldown:{PHONE_KEY}") == 0
    assert len(sender.sent) == 3


@pytest.mark.asyncio
@pytest.mark.parametrize("key, cap, ttl, code", [
    (f"otp_phone_15m:{PHONE_KEY}", 3, 900, "OTP_RATE_LIMITED"),
    (f"otp_phone_1h:{PHONE_KEY}", 5, 3600, "OTP_RATE_LIMITED"),
    (f"otp_phone_1d:{PHONE_KEY}", 10, 86400, "OTP_RATE_LIMITED"),
    (f"otp_device_1h:{DEVICE}", 5, 3600, "OTP_DEVICE_RATE_LIMITED"),
    (f"otp_device_1d:{DEVICE}", 10, 86400, "OTP_DEVICE_RATE_LIMITED"),
    ("otp_ip_1h:" + hmac_sha256_hex(EVENT_PEPPER, "203.0.113.5"), 30, 3600, "OTP_RATE_LIMITED"),
    ("otp_global_1d", 500, 86400, "OTP_DAILY_CAP"),
])
async def test_each_limit(client, sender, redis, key, cap, ttl, code):
    headers = {"X-Forwarded-For": "203.0.113.5"}
    await redis.set(key, cap - 1, ex=ttl)
    assert (await _request(client, headers=headers)).status_code == 202
    await redis.delete(f"otp_cooldown:{PHONE_KEY}")
    refused = await _request(client, headers=headers)
    assert refused.status_code == 429, refused.text
    assert refused.json()["detail"]["code"] == code
    assert 0 < refused.json()["detail"]["retry_after_s"] <= ttl
    assert await redis.get(key) == str(cap)
    assert len(sender.sent) == 1


@pytest.mark.asyncio
async def test_the_longest_wait_is_the_one_reported(client, sender, redis):
    await redis.set(f"otp_phone_15m:{PHONE_KEY}", 3, ex=900)
    await redis.set(f"otp_device_1d:{DEVICE}", 10, ex=50_000)
    detail = (await _request(client)).json()["detail"]
    assert detail["code"] == "OTP_DEVICE_RATE_LIMITED" and detail["retry_after_s"] > 900


@pytest.mark.asyncio
async def test_global_key_expires_by_the_end_of_the_utc_day(client, sender, redis, monkeypatch):
    monkeypatch.setattr(otp_service.time, "time", lambda: 86400 * 20_000 + 86400 - 100)
    await _issue(client, sender)
    assert 0 < await redis.ttl("otp_global_1d") <= 100


@pytest.mark.asyncio
async def test_a_zero_global_cap_skips_the_global_check(client, sender, redis, monkeypatch):
    monkeypatch.setattr(settings, "OTP_GLOBAL_DAILY_CAP", 0)
    await _issue(client, sender)
    assert await redis.exists("otp_global_1d") == 0


@pytest.mark.asyncio
@pytest.mark.parametrize("headers", [
    [("X-Forwarded-For", "198.51.100.4, 203.0.113.5")],
    # A client's own header arrives first. It must not choose the bucket.
    [("X-Forwarded-For", "198.51.100.4"), ("X-Forwarded-For", "203.0.113.5")],
])
async def test_ip_bucket_is_the_hashed_right_most_hop(client, sender, redis, headers):
    assert (await _request(client, headers=headers)).status_code == 202
    assert await redis.keys("otp_ip_1h:*") == ["otp_ip_1h:" + hmac_sha256_hex(EVENT_PEPPER, "203.0.113.5")]


@pytest.mark.asyncio
async def test_concurrent_requests_send_one_code(client, sender):
    responses = await asyncio.gather(*[_request(client) for _ in range(8)])
    assert sorted(r.status_code for r in responses) == [202] + [429] * 7
    assert len(sender.sent) == 1


class _DownSender:
    def __init__(self, kind):
        self.kind = kind
        self.calls = 0

    async def send(self, phone, code):
        self.calls += 1
        raise WhatsAppSendError(self.kind)


@pytest.mark.asyncio
@pytest.mark.parametrize("kind", ["timeout", "transport", "server_error", "undeliverable", "rate_limited"])
async def test_delivery_failure_is_503_with_one_attempt(client, redis, monkeypatch, kind):
    down = _DownSender(kind)
    monkeypatch.setattr(otp_service, "whatsapp_sender_from_settings", lambda: down)
    response = await _request(client)
    assert response.status_code == 503 and response.json() == DOWN
    assert down.calls == 1
    assert await redis.exists(_live_key("signup")) == 0
    # Meta may have accepted it, so the send is still counted.
    assert await redis.get(f"otp_phone_15m:{PHONE_KEY}") == "1"


@pytest.mark.asyncio
async def test_a_failed_resend_keeps_the_earlier_code(client, sender, redis, monkeypatch):
    code = await _issue(client, sender)
    await redis.delete(f"otp_cooldown:{PHONE_KEY}")
    monkeypatch.setattr(otp_service, "whatsapp_sender_from_settings", lambda: _DownSender("timeout"))
    assert (await _request(client)).status_code == 503
    assert (await _verify(client, code)).status_code == 200


@pytest.mark.asyncio
async def test_unconfigured_sender_is_503_and_spends_nothing(client, redis, monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_SENDER", "")
    response = await _request(client)
    assert response.status_code == 503 and response.json() == DOWN
    assert await redis.keys("*") == []


@pytest.mark.asyncio
async def test_the_configured_fake_sender_is_used(client, monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_SENDER", "fake")
    monkeypatch.setattr(settings, "APP_ENV", "dev")
    assert (await _request(client)).status_code == 202


@pytest.mark.asyncio
async def test_the_code_is_not_logged(client, sender, caplog):
    caplog.set_level("DEBUG")
    code = await _issue(client, sender)
    await _verify(client, _wrong(code))
    await _verify(client, code)
    assert re.search(rf"(?<!\d){code}(?!\d)", caplog.text) is None


# --- POST /otp/verify ---

LEGACY = "a" * 64


@pytest.mark.asyncio
@pytest.mark.parametrize("account, requested, status, result", [
    (None, "signup", 200, ("signup", True)),
    (None, "new_device", 404, "ACCOUNT_NOT_FOUND"),
    (None, "forgot_mpin", 404, "ACCOUNT_NOT_FOUND"),
    (None, "legacy_reset", 404, "ACCOUNT_NOT_FOUND"),
    (LEGACY, "signup", 200, ("legacy_reset", True)),
    (LEGACY, "new_device", 200, ("legacy_reset", True)),
    (LEGACY, "forgot_mpin", 200, ("legacy_reset", True)),
    (LEGACY, "legacy_reset", 200, ("legacy_reset", True)),
    ("", "forgot_mpin", 200, ("legacy_reset", True)),
    ("bcrypt", "signup", 409, "ACCOUNT_EXISTS"),
    ("bcrypt", "new_device", 200, ("new_device", False)),
    ("bcrypt", "forgot_mpin", 200, ("forgot_mpin", False)),
    ("bcrypt", "legacy_reset", 409, "NOT_LEGACY"),
])
async def test_account_table(client, sender, redis, db_sessionmaker, account, requested, status, result):
    if account is not None:
        await _add_user(db_sessionmaker, get_password_hash("4826") if account == "bcrypt" else account)
    code = await _issue(client, sender, purpose=requested)
    response = await _verify(client, code, purpose=requested)
    assert response.status_code == status, response.text
    # The code is spent whatever the account answer is.
    assert await redis.exists(_live_key(requested)) == 0
    if status != 200:
        assert response.json() == {"detail": {"code": result}}
        assert await redis.keys("auth_pass:*") == []
        return
    purpose, is_new_user = result
    body = response.json()
    assert body == {
        "pass_token": body["pass_token"], "purpose": purpose,
        "expires_in_s": 600, "is_new_user": is_new_user,
    }
    claims = decode_token(body["pass_token"])
    assert (claims["type"], claims["purpose"], claims["phone"]) == ("auth_pass", purpose, PHONE)
    key = f"auth_pass:{claims['jti']}"
    assert await redis.get(key) == purpose and 0 < await redis.ttl(key) <= 600
    if account is not None:
        async with db_sessionmaker() as session:
            user = (await session.execute(select(User).where(User.phone_number == PHONE))).scalar_one()
            assert user.phone_verified_at > 0
            # Verify proves the phone. It never changes an MPIN.
            assert user.mpin_hash.startswith("$2") if account == "bcrypt" else user.mpin_hash == account


@pytest.mark.asyncio
@pytest.mark.parametrize("registered", [False, True])
async def test_wrong_codes_count_down_then_lock(client, sender, redis, db_sessionmaker, registered):
    if registered:
        await _add_user(db_sessionmaker, get_password_hash("4826"))
    code = await _issue(client, sender, purpose="forgot_mpin")
    key = _live_key("forgot_mpin")
    for left in (4, 3, 2, 1):
        response = await _verify(client, _wrong(code), purpose="forgot_mpin")
        assert response.status_code == 401
        assert response.json() == {"detail": {"code": "OTP_INVALID", "attempts_left": left}}
        assert 0 < await redis.ttl(key) <= 300
    locked = await _verify(client, _wrong(code), purpose="forgot_mpin")
    assert locked.status_code == 401
    assert locked.json() == {"detail": {"code": "OTP_LOCKED", "attempts_left": 0}}
    after = await _verify(client, code, purpose="forgot_mpin")
    assert after.status_code == 401 and after.json() == {"detail": {"code": "OTP_EXPIRED"}}
    assert await redis.exists(key) == 0


@pytest.mark.asyncio
async def test_no_live_code_is_expired_and_writes_nothing(client, redis):
    response = await _verify(client, "482913")
    assert response.status_code == 401 and response.json() == {"detail": {"code": "OTP_EXPIRED"}}
    assert await redis.keys("*") == []


@pytest.mark.asyncio
async def test_a_code_works_once(client, sender):
    code = await _issue(client, sender)
    assert (await _verify(client, code)).status_code == 200
    assert (await _verify(client, code)).json() == {"detail": {"code": "OTP_EXPIRED"}}


@pytest.mark.asyncio
async def test_a_code_is_bound_to_its_purpose_and_phone(client, sender):
    code = await _issue(client, sender)
    assert (await _verify(client, code, purpose="forgot_mpin")).json()["detail"]["code"] == "OTP_EXPIRED"
    assert (await _verify(client, code, phone="9876500002")).json()["detail"]["code"] == "OTP_EXPIRED"


@pytest.mark.asyncio
async def test_a_new_code_replaces_the_old_one_and_resets_attempts(client, sender, redis):
    first = await _issue(client, sender)
    await _verify(client, _wrong(first))
    await redis.delete(f"otp_cooldown:{PHONE_KEY}")
    second = await _issue(client, sender)
    assert await redis.hget(_live_key("signup"), "fails") == "0"
    if first != second:
        assert (await _verify(client, first)).json()["detail"]["code"] == "OTP_INVALID"
    assert (await _verify(client, second)).status_code == 200


@pytest.mark.asyncio
async def test_concurrent_correct_codes_give_one_pass(client, sender, redis):
    code = await _issue(client, sender)
    responses = await asyncio.gather(*[_verify(client, code) for _ in range(8)])
    assert sorted(r.status_code for r in responses) == [200] + [401] * 7
    assert len(await redis.keys("auth_pass:*")) == 1


@pytest.mark.asyncio
async def test_concurrent_guesses_cannot_outrun_the_lock(client, sender):
    code = await _issue(client, sender)
    responses = await asyncio.gather(*[_verify(client, _wrong(code)) for _ in range(20)])
    codes = sorted(r.json()["detail"]["code"] for r in responses)
    assert codes == ["OTP_EXPIRED"] * 15 + ["OTP_INVALID"] * 4 + ["OTP_LOCKED"]
    assert (await _verify(client, code)).status_code == 401


# --- a code belongs to the device that asked for it ---

@pytest.mark.asyncio
async def test_another_device_cannot_burn_a_live_code(client, sender, redis):
    code = await _issue(client, sender)
    for _ in range(settings.OTP_MAX_ATTEMPTS):
        response = await _verify(client, _wrong(code), device_id=OTHER_DEVICE)
        assert response.json() == {"detail": {"code": "OTP_EXPIRED"}}
    assert await redis.hget(_live_key("signup"), "fails") == "0"
    assert await redis.exists(_live_key("signup", OTHER_DEVICE)) == 0
    assert (await _verify(client, code)).status_code == 200


@pytest.mark.asyncio
async def test_the_right_code_from_another_device_is_expired(client, sender):
    code = await _issue(client, sender)
    response = await _verify(client, code, device_id=OTHER_DEVICE)
    assert response.json() == {"detail": {"code": "OTP_EXPIRED"}}
    assert (await _verify(client, code)).status_code == 200


@pytest.mark.asyncio
async def test_another_devices_request_keeps_the_owners_code(client, sender, redis):
    first = await _issue(client, sender)
    await redis.delete(f"otp_cooldown:{PHONE_KEY}")
    assert (await _request(client, device_id=OTHER_DEVICE)).status_code == 202
    second = sender.sent[-1][1]
    assert (await _verify(client, first)).status_code == 200
    assert (await _verify(client, second, device_id=OTHER_DEVICE)).status_code == 200


@pytest.mark.asyncio
async def test_no_redis_key_holds_the_raw_phone(client, sender, redis):
    code = await _issue(client, sender)
    await _verify(client, _wrong(code))
    keys = await redis.keys("*")
    assert _live_key("signup") in keys
    assert [key for key in keys if PHONE in key] == []
    assert (await _verify(client, code)).status_code == 200
    assert [key for key in await redis.keys("*") if PHONE in key] == []
