import jwt
import pytest

from app.config import settings
from app.core.security import create_access_token, create_refresh_token, create_pass_token, decode_token


def test_jwt_token_generation_and_decoding():
    token = create_access_token(subject="user_123", shop_id="shop_456", role="OWNER")
    payload = decode_token(token)
    assert payload["sub"] == "user_123"
    assert payload["shop_id"] == "shop_456"
    assert payload["role"] == "OWNER"
    assert payload["type"] == "access"
    assert payload["kid"] == settings.JWT_KEY_ID
    assert jwt.get_unverified_header(token)["kid"] == settings.JWT_KEY_ID


def test_refresh_and_pass_tokens_carry_unique_jti():
    t1, j1, exp_ms = create_refresh_token("u1", device_id="device-abc12345", family_id="fam-1")
    t2, j2, _ = create_refresh_token("u1")
    first = decode_token(t1)
    assert j1 != j2 and first["jti"] == j1 and first["type"] == "refresh"
    assert first["device_id"] == "device-abc12345" and first["family_id"] == "fam-1"
    assert first["kid"] == settings.JWT_KEY_ID
    assert "device_id" not in decode_token(t2)
    assert exp_ms == first["exp"] * 1000
    p, pj = create_pass_token("new_device", "9876512345", "device-abc12345")
    d = decode_token(p)
    assert d["type"] == "auth_pass" and d["purpose"] == "new_device"
    assert d["phone"] == "9876512345" and d["jti"] == pj and d["kid"] == settings.JWT_KEY_ID
    assert jwt.get_unverified_header(p)["kid"] == settings.JWT_KEY_ID


def test_pass_token_rejects_unknown_purpose():
    with pytest.raises(ValueError):
        create_pass_token("login_pass", "9876512345", "device-abc12345")
