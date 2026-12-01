import hashlib
import hmac
import re
from pathlib import Path

import pytest
from pydantic import ValidationError
from sqlalchemy import select

from app.config import Settings, settings
from app.core.auth_hmac import hmac_sha256_hex
from app.core.client_ip import client_ip
from app.core.otp_policy import (
    DEVICE_MPIN_FAILS_BEFORE_OTP,
    DEVICE_TRUST_DAYS,
    OTP_GLOBAL_DAILY_CAP,
    OTP_LENGTH,
    OTP_MAX_ATTEMPTS,
    OTP_RESEND_COOLDOWN_SECONDS,
    OTP_SEND_WINDOW_15MIN_SECONDS,
    OTP_SENDS_PER_DEVICE_DAY,
    OTP_SENDS_PER_DEVICE_HOUR,
    OTP_SENDS_PER_IP_HOUR,
    OTP_SENDS_PER_PHONE_15MIN,
    OTP_SENDS_PER_PHONE_DAY,
    OTP_SENDS_PER_PHONE_HOUR,
)
from app.models.refresh_token import RefreshToken
from app.schemas.auth import (
    AUTH_EVENT_NAMES,
    OTP_ERROR_CODES,
    REVOKE_ALL_REASONS,
    REVOKED_REASONS,
    OtpRequest,
    OtpVerifyRequest,
)

DOC = Path(__file__).resolve().parents[2] / "docs" / "auth-otp-contract.md"
URL = "/api/v1/auth"
DEVICE = "device-abc12345"
OTHER = "other-device-999"


def _policy_block() -> dict[str, str]:
    text = DOC.read_text()
    match = re.search(r"```policy\n(.*?)```", text, re.S)
    assert match, "docs/auth-otp-contract.md is missing the policy block"
    return dict(line.split("=", 1) for line in match.group(1).strip().splitlines())


def test_contract_doc_lists_error_codes_events_and_reasons():
    text = DOC.read_text()
    for code in OTP_ERROR_CODES:
        assert code in text, code
    for name in AUTH_EVENT_NAMES:
        assert name in text, name
    for reason in REVOKED_REASONS:
        assert reason in text, reason
    assert set(REVOKE_ALL_REASONS) <= set(REVOKED_REASONS)
    assert "legacy_reset" in REVOKE_ALL_REASONS
    assert "last_login_at" in text and "mpin_fail_count" in text
    assert "placeholder pending owner decision" in text


def test_contract_policy_block_matches_code():
    got = _policy_block()
    expected = {
        "OTP_LENGTH": OTP_LENGTH,
        "OTP_MAX_ATTEMPTS": OTP_MAX_ATTEMPTS,
        "OTP_RESEND_COOLDOWN_SECONDS": OTP_RESEND_COOLDOWN_SECONDS,
        "OTP_SEND_WINDOW_15MIN_SECONDS": OTP_SEND_WINDOW_15MIN_SECONDS,
        "OTP_SENDS_PER_PHONE_15MIN": OTP_SENDS_PER_PHONE_15MIN,
        "OTP_SENDS_PER_PHONE_HOUR": OTP_SENDS_PER_PHONE_HOUR,
        "OTP_SENDS_PER_PHONE_DAY": OTP_SENDS_PER_PHONE_DAY,
        "OTP_SENDS_PER_DEVICE_HOUR": OTP_SENDS_PER_DEVICE_HOUR,
        "OTP_SENDS_PER_DEVICE_DAY": OTP_SENDS_PER_DEVICE_DAY,
        "OTP_SENDS_PER_IP_HOUR": OTP_SENDS_PER_IP_HOUR,
        "OTP_EXPIRE_SECONDS": settings.OTP_EXPIRE_SECONDS,
        "AUTH_PASS_EXPIRE_MINUTES": settings.AUTH_PASS_EXPIRE_MINUTES,
        "AUTH_EVENT_RETENTION_DAYS": settings.AUTH_EVENT_RETENTION_DAYS,
        "OTP_GLOBAL_DAILY_CAP": OTP_GLOBAL_DAILY_CAP,
        "DEVICE_TRUST_DAYS": DEVICE_TRUST_DAYS,
        "SESSION_DAYS": settings.SESSION_DAYS,
        "DEVICE_MPIN_FAILS_BEFORE_OTP": DEVICE_MPIN_FAILS_BEFORE_OTP,
    }
    fresh = Settings(_env_file=None)
    assert fresh.OTP_GLOBAL_DAILY_CAP == 500
    assert fresh.OTP_SENDS_PER_PHONE_HOUR == OTP_SENDS_PER_PHONE_HOUR
    assert fresh.OTP_SENDS_PER_IP_HOUR == OTP_SENDS_PER_IP_HOUR
    assert fresh.OTP_SENDS_PER_DEVICE_DAY == OTP_SENDS_PER_DEVICE_DAY
    assert {key: int(value) for key, value in got.items()} == expected


def test_otp_schemas_normalize_phone_and_reject_bad_shape():
    req = OtpRequest(phone="+91 9876543210", purpose="forgot_mpin", device_id=DEVICE)
    assert req.phone == "9876543210"
    assert req.channel == "whatsapp"
    assert req.purpose == "forgot_mpin"
    OtpVerifyRequest(phone="9876543210", purpose="legacy_reset", code="482913", device_id=DEVICE)
    with pytest.raises(ValidationError):
        OtpRequest(phone="9876543210", purpose="mpin_reset", device_id=DEVICE)
    with pytest.raises(ValidationError):
        OtpRequest(phone="12345", purpose="signup", device_id=DEVICE)
    with pytest.raises(ValidationError):
        OtpVerifyRequest(phone="9876543210", purpose="signup", code="12345", device_id=DEVICE)
    with pytest.raises(ValidationError):
        OtpRequest(phone="9876543210", purpose="signup", device_id="short")


def test_hmac_is_peppered_sha256_and_refuses_an_empty_pepper():
    pepper = "test-pepper-not-a-secret"
    phone = "9876543210"
    digest = hmac_sha256_hex(pepper, phone)
    assert digest == hmac.new(pepper.encode(), phone.encode(), hashlib.sha256).hexdigest()
    assert digest != hashlib.sha256(phone.encode()).hexdigest()
    assert digest != hashlib.sha256((pepper + phone).encode()).hexdigest()
    assert len(digest) == 64
    with pytest.raises(ValueError):
        hmac_sha256_hex("", phone)


def test_client_ip_trusts_forwarded_for_only_from_the_proxy():
    trusted = {"127.0.0.1", "::1"}
    assert client_ip("127.0.0.1", "203.0.113.5", trusted) == "203.0.113.5"
    # Caddy appends. A client-supplied prefix is the left-most hop and is ignored.
    assert client_ip("127.0.0.1", "198.51.100.4, 203.0.113.5", trusted) == "203.0.113.5"
    assert client_ip("198.51.100.9", "1.2.3.4", trusted) == "198.51.100.9"
    assert client_ip("127.0.0.1", None, trusted) is None
    assert client_ip("127.0.0.1", "127.0.0.1", trusted) is None
    assert client_ip(None, "203.0.113.5", trusted) is None


@pytest.mark.asyncio
async def test_otp_stubs_are_wired_and_validate(client):
    bad = await client.post(f"{URL}/otp/request", json={
        "phone": "9876543210", "purpose": "mpin_reset", "device_id": DEVICE,
    })
    assert bad.status_code == 422

    sms = await client.post(f"{URL}/otp/request", json={
        "phone": "+91 9876543210", "purpose": "signup", "channel": "sms", "device_id": DEVICE,
    })
    assert sms.status_code == 400 and sms.json()["detail"] == {"code": "CHANNEL_UNAVAILABLE"}

    requested = await client.post(f"{URL}/otp/request", json={
        "phone": "9876543210", "purpose": "new_device", "device_id": DEVICE,
    })
    assert requested.status_code == 501
    assert requested.json()["detail"] == {"code": "NOT_IMPLEMENTED", "slice": "S2"}

    verified = await client.post(f"{URL}/otp/verify", json={
        "phone": "9876543210", "purpose": "forgot_mpin", "code": "482913", "device_id": DEVICE,
    })
    assert verified.status_code == 501
    assert verified.json()["detail"]["slice"] == "S2"

    reset = await client.post(f"{URL}/mpin/reset", json={
        "phone": "9876543210", "reset_pass": "pass", "new_mpin": "4826", "device_id": DEVICE,
    })
    assert reset.status_code == 501 and reset.json()["detail"]["slice"] == "S4"

    everywhere = await client.post(f"{URL}/logout-everywhere", json={"refresh_token": "token"})
    assert everywhere.status_code == 501 and everywhere.json()["detail"]["slice"] == "S4"


@pytest.mark.asyncio
async def test_openapi_lists_otp_routes(client):
    spec = (await client.get("/openapi.json")).json()
    paths = spec["paths"]
    for path in (
        "/api/v1/auth/otp/request",
        "/api/v1/auth/otp/verify",
        "/api/v1/auth/mpin/reset",
        "/api/v1/auth/logout-everywhere",
    ):
        assert path in paths
    purpose = spec["components"]["schemas"]["OtpRequest"]["properties"]["purpose"]
    assert set(purpose["enum"]) == {"signup", "new_device", "forgot_mpin", "legacy_reset"}
    signup = spec["components"]["schemas"]["SignupRequest"]["properties"]
    assert "signup_pass" in signup and "device_id" in signup
    login = spec["components"]["schemas"]["LoginRequest"]["properties"]
    assert "login_pass" in login and "device_id" in login
    refresh = spec["components"]["schemas"]["RefreshRequest"]["properties"]
    assert "device_id" in refresh


@pytest.mark.asyncio
async def test_device_family_is_stored_and_mismatch_does_not_rotate(client, db_sessionmaker):
    from app.core.security import decode_token

    created = await client.post(f"{URL}/signup", json={
        "phone": "9876500091", "shop_name": "Shop", "owner_name": "Owner",
        "mandi_name": "Mandi", "mpin": "4826", "device_id": DEVICE,
        "signup_pass": "ignored-until-s4",
    })
    assert created.status_code == 200
    first_token = created.json()["refresh_token"]
    first = decode_token(first_token)
    assert first["device_id"] == DEVICE and first["kid"] == settings.JWT_KEY_ID

    rotated = await client.post(f"{URL}/refresh", json={"refresh_token": first_token, "device_id": DEVICE})
    assert rotated.status_code == 200
    second_token = rotated.json()["refresh_token"]
    second = decode_token(second_token)
    assert second["family_id"] == first["family_id"]
    assert second["device_id"] == DEVICE

    async with db_sessionmaker() as session:
        old = (await session.execute(
            select(RefreshToken).where(RefreshToken.jti == first["jti"])
        )).scalar_one()
        assert old.revoked_reason == "rotated"
        assert old.family_id == first["family_id"]
        assert old.revoked_at is not None

    mismatch = await client.post(f"{URL}/refresh", json={"refresh_token": second_token, "device_id": OTHER})
    assert mismatch.status_code == 401
    assert mismatch.json()["detail"] == {"code": "DEVICE_MISMATCH"}

    again = await client.post(f"{URL}/refresh", json={"refresh_token": second_token, "device_id": DEVICE})
    assert again.status_code == 200

    replay = await client.post(f"{URL}/refresh", json={"refresh_token": second_token, "device_id": DEVICE})
    assert replay.status_code == 401
    assert replay.json()["detail"] == "INVALID_REFRESH"


@pytest.mark.asyncio
async def test_logout_marks_reason(client, db_sessionmaker):
    from app.core.security import decode_token

    created = await client.post(f"{URL}/signup", json={
        "phone": "9876500092", "shop_name": "Shop", "owner_name": "Owner",
        "mandi_name": "Mandi", "mpin": "4826",
    })
    token = created.json()["refresh_token"]
    assert (await client.post(f"{URL}/logout", json={"refresh_token": token})).status_code == 204
    async with db_sessionmaker() as session:
        row = (await session.execute(
            select(RefreshToken).where(RefreshToken.jti == decode_token(token)["jti"])
        )).scalar_one()
        assert row.revoked_reason == "logout"


@pytest.mark.asyncio
async def test_check_phone_retires_only_when_otp_mode_required(client, monkeypatch):
    body = {"phone": "9876543210"}
    assert (await client.post(f"{URL}/check-phone", json=body)).status_code == 200
    monkeypatch.setattr(settings, "OTP_MODE", "optional")
    assert (await client.post(f"{URL}/check-phone", json=body)).status_code == 200
    monkeypatch.setattr(settings, "OTP_MODE", "required")
    retired = await client.post(f"{URL}/check-phone", json=body)
    assert retired.status_code == 410
    assert retired.json()["detail"] == {"code": "CHECK_PHONE_RETIRED"}


@pytest.mark.asyncio
async def test_check_phone_required_with_no_body_is_410(client, monkeypatch):
    monkeypatch.setattr(settings, "OTP_MODE", "required")
    retired = await client.post(f"{URL}/check-phone")
    assert retired.status_code == 410
    assert retired.json()["detail"] == {"code": "CHECK_PHONE_RETIRED"}
    for content, content_type in ((b"not-json", "text/plain"), (b"{", "application/json")):
        bad = await client.post(
            f"{URL}/check-phone",
            content=content,
            headers={"content-type": content_type},
        )
        assert bad.status_code == 410
        assert bad.json()["detail"] == {"code": "CHECK_PHONE_RETIRED"}


@pytest.mark.asyncio
async def test_bound_refresh_rejects_omitted_device_id(client):
    from app.core.security import decode_token

    created = await client.post(f"{URL}/signup", json={
        "phone": "9876500093", "shop_name": "Shop", "owner_name": "Owner",
        "mandi_name": "Mandi", "mpin": "4826", "device_id": DEVICE,
    })
    token = created.json()["refresh_token"]
    missing = await client.post(f"{URL}/refresh", json={"refresh_token": token})
    assert missing.status_code == 401
    assert missing.json()["detail"] == {"code": "DEVICE_MISMATCH"}
    kept = await client.post(f"{URL}/refresh", json={"refresh_token": token, "device_id": DEVICE})
    assert kept.status_code == 200
    assert decode_token(kept.json()["refresh_token"])["device_id"] == DEVICE


@pytest.mark.asyncio
async def test_rotate_writes_family_id_onto_a_null_row(client, db_sessionmaker):
    from app.core.security import decode_token

    created = await client.post(f"{URL}/signup", json={
        "phone": "9876500094", "shop_name": "Shop", "owner_name": "Owner",
        "mandi_name": "Mandi", "mpin": "4826", "device_id": DEVICE,
    })
    token = created.json()["refresh_token"]
    old_jti = decode_token(token)["jti"]
    async with db_sessionmaker() as session:
        row = (await session.execute(select(RefreshToken).where(RefreshToken.jti == old_jti))).scalar_one()
        row.family_id = None
        await session.commit()
    rotated = await client.post(f"{URL}/refresh", json={"refresh_token": token, "device_id": DEVICE})
    assert rotated.status_code == 200
    family_id = decode_token(rotated.json()["refresh_token"])["family_id"]
    async with db_sessionmaker() as session:
        row = (await session.execute(select(RefreshToken).where(RefreshToken.jti == old_jti))).scalar_one()
        assert row.family_id == family_id
        assert row.revoked_reason == "rotated"


def test_otp_policy_reads_live_settings(monkeypatch):
    import app.core.otp_policy as policy
    monkeypatch.setattr(settings, "OTP_SENDS_PER_PHONE_HOUR", 11)
    assert policy.OTP_SENDS_PER_PHONE_HOUR == 11
