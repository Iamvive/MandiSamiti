import re
import secrets
from ipaddress import ip_address, ip_network
from pathlib import Path

import pytest
from pydantic import ValidationError
from app.config import Settings, DEFAULT_SECRET_KEY
from app.core.client_ip import client_ip

_APP_SECRET = "app-secret-for-tests"
_VERIFY_TOKEN = "verify-token-for-tests"


def _deployed(**overrides):
    fields = dict(
        APP_ENV="prod",
        SECRET_KEY=secrets.token_hex(32),
        OTP_STATIC_ENABLED=False,
        WHATSAPP_SENDER="",
        WHATSAPP_APP_SECRET=_APP_SECRET,
        WHATSAPP_VERIFY_TOKEN=_VERIFY_TOKEN,
        _env_file=None,
    )
    fields.update(overrides)
    return Settings(**fields)


@pytest.mark.parametrize("key", [DEFAULT_SECRET_KEY, "change-me-64-hex-character-secret-key-for-jwt", "short-but-random-1234"])
def test_prod_refuses_default_placeholder_or_short_secret(key):
    with pytest.raises(ValueError, match="SECRET_KEY"):
        Settings(APP_ENV="prod", SECRET_KEY=key, _env_file=None)


def test_prod_accepts_strong_secret():
    s = _deployed()
    assert s.APP_ENV == "prod"


def test_dev_allows_default_secret():
    assert Settings(_env_file=None).SECRET_KEY == DEFAULT_SECRET_KEY


def test_prod_refuses_static_otp():
    with pytest.raises(ValueError, match="OTP_STATIC_ENABLED"):
        _deployed(OTP_STATIC_ENABLED=True)


def test_settings_strip_whatsapp_secret_and_verify_token():
    fresh = Settings(
        _env_file=None,
        WHATSAPP_APP_SECRET=f"  {_APP_SECRET}\n",
        WHATSAPP_VERIFY_TOKEN=f"\n{_VERIFY_TOKEN}  ",
    )
    assert fresh.WHATSAPP_APP_SECRET == _APP_SECRET
    assert fresh.WHATSAPP_VERIFY_TOKEN == _VERIFY_TOKEN


@pytest.mark.parametrize("env", ["staging", "prod", "production", "stage"])
@pytest.mark.parametrize("sender", ["fake", "console", "FAKE"])
def test_deployed_refuses_fake_sender_at_startup(env, sender):
    with pytest.raises(ValueError, match="WHATSAPP_SENDER"):
        _deployed(APP_ENV=env, WHATSAPP_SENDER=sender)


def test_staging_boots_with_empty_sender_and_real_webhook_secrets():
    fresh = _deployed(APP_ENV="staging", WHATSAPP_SENDER="  ")
    assert fresh.APP_ENV == "staging"
    assert fresh.WHATSAPP_SENDER == ""


@pytest.mark.parametrize("secret", ["", "   ", "replace-me", "change-me-token", "Placeholder"])
def test_deployed_rejects_placeholder_webhook_secrets(secret):
    with pytest.raises(ValueError, match="WHATSAPP_APP_SECRET"):
        _deployed(WHATSAPP_APP_SECRET=secret)
    with pytest.raises(ValueError, match="WHATSAPP_VERIFY_TOKEN"):
        _deployed(WHATSAPP_VERIFY_TOKEN=secret)


def test_deployed_whatsapp_sender_requires_real_template_credentials():
    with pytest.raises(ValueError, match="WHATSAPP_TOKEN") as exc:
        _deployed(WHATSAPP_SENDER="whatsapp")
    text = str(exc.value)
    for name in (
        "WHATSAPP_TOKEN",
        "WHATSAPP_PHONE_NUMBER_ID",
        "WHATSAPP_TEMPLATE_NAME",
        "WHATSAPP_TEMPLATE_LANG",
    ):
        assert name in text
    assert _APP_SECRET not in text


def test_deployed_whatsapp_sender_boots_when_credentials_are_real():
    fresh = _deployed(
        WHATSAPP_SENDER="whatsapp",
        WHATSAPP_TOKEN="cloud-token-for-tests",
        WHATSAPP_PHONE_NUMBER_ID="100000000000001",
        WHATSAPP_TEMPLATE_NAME="mandi_login_code",
        WHATSAPP_TEMPLATE_LANG="en_US",
    )
    assert fresh.WHATSAPP_SENDER == "whatsapp"


def test_dev_allows_empty_whatsapp_sender():
    assert Settings(_env_file=None).WHATSAPP_SENDER == ""


def test_compose_files_do_not_set_static_otp():
    root = Path(__file__).resolve().parents[1]
    compose_files = list(root.glob("docker-compose*.yml"))
    assert compose_files
    for path in compose_files:
        assert "OTP_STATIC_ENABLED" not in path.read_text(), path.name


def test_staging_files_set_app_env_and_do_not_default_sender_to_fake():
    staging_env = Path(".env.staging.example").read_text()
    compose = Path("docker-compose.staging.yml").read_text()
    assert "APP_ENV=staging" in staging_env
    assert "APP_ENV=staging" in compose
    assert "WHATSAPP_SENDER=${WHATSAPP_SENDER:-}" in compose
    assert ":-fake" not in compose


@pytest.mark.parametrize("env", [" PROD ", "production", "Prod", "prod "])
def test_prod_env_is_normalised(env):
    with pytest.raises(ValueError, match="SECRET_KEY"):
        Settings(APP_ENV=env, SECRET_KEY=DEFAULT_SECRET_KEY, _env_file=None)


def test_otp_mode_defaults_off_and_peppers_empty():
    s = Settings(_env_file=None)
    assert s.OTP_MODE == "off"
    assert s.AUTH_EVENT_PEPPER == ""
    assert s.OTP_PEPPER == ""
    assert s.OTP_REVIEW_PHONE == ""
    assert s.JWT_KEY_ID == "k1"
    assert s.AUTH_EVENT_RETENTION_DAYS == 180
    assert s.OTP_GLOBAL_DAILY_CAP == 500
    assert s.OTP_SENDS_PER_PHONE_15MIN > 0
    assert s.OTP_SENDS_PER_PHONE_HOUR > 0
    assert s.OTP_SENDS_PER_PHONE_DAY > 0
    assert s.OTP_SENDS_PER_DEVICE_HOUR > 0
    assert s.OTP_SENDS_PER_DEVICE_DAY > 0
    assert s.OTP_SENDS_PER_IP_HOUR > 0
    assert s.DEVICE_TRUST_DAYS == 30
    assert s.DEVICE_MPIN_FAILS_BEFORE_OTP == 5
    assert s.trusted_proxy_ips() == {"127.0.0.1", "::1"}


@pytest.mark.parametrize("mode", ["off", "optional", "required", " OFF "])
def test_otp_mode_accepts_three_values(mode):
    s = Settings(_env_file=None, OTP_MODE=mode)
    assert s.OTP_MODE in {"off", "optional", "required"}


def test_otp_mode_rejects_unknown():
    with pytest.raises(ValidationError):
        Settings(_env_file=None, OTP_MODE="always")


def test_review_phone_is_empty_or_indian_mobile():
    assert Settings(_env_file=None, OTP_REVIEW_PHONE="").OTP_REVIEW_PHONE == ""
    assert Settings(_env_file=None, OTP_REVIEW_PHONE="9876543210").OTP_REVIEW_PHONE == "9876543210"
    with pytest.raises(ValidationError):
        Settings(_env_file=None, OTP_REVIEW_PHONE="1234567890")


def test_dev_allows_a_zero_global_cap():
    assert Settings(_env_file=None, OTP_GLOBAL_DAILY_CAP=0).OTP_GLOBAL_DAILY_CAP == 0


def test_deployed_env_rejects_zero_rate_limits():
    key = secrets.token_hex(32)
    base = dict(_env_file=None, APP_ENV="prod", SECRET_KEY=key, OTP_STATIC_ENABLED=False)
    for name in (
        "OTP_GLOBAL_DAILY_CAP",
        "OTP_SENDS_PER_PHONE_HOUR",
        "OTP_SENDS_PER_IP_HOUR",
        "OTP_SENDS_PER_DEVICE_DAY",
    ):
        with pytest.raises(ValueError, match=name):
            Settings(**base, **{name: 0})
    with pytest.raises(ValidationError):
        Settings(_env_file=None, OTP_GLOBAL_DAILY_CAP=-1)


@pytest.mark.parametrize("env", ["staging", "prod"])
def test_deployed_env_rejects_zero_session_days(env):
    with pytest.raises(ValidationError, match="SESSION_DAYS must be at least 1"):
        _deployed(APP_ENV=env, SESSION_DAYS=0)


def test_session_days_zero_is_dev_only_and_negative_is_refused():
    assert Settings(_env_file=None, SESSION_DAYS=0).SESSION_DAYS == 0
    with pytest.raises(ValidationError, match="SESSION_DAYS must be 0 or greater"):
        Settings(_env_file=None, SESSION_DAYS=-1)


def test_prod_requires_peppers_when_otp_mode_is_on():
    with pytest.raises(ValueError, match="AUTH_EVENT_PEPPER"):
        _deployed(OTP_MODE="required")
    event_pepper = secrets.token_hex(32)
    otp_pepper = secrets.token_hex(32)
    with pytest.raises(ValueError, match="must differ"):
        _deployed(
            OTP_MODE="required",
            AUTH_EVENT_PEPPER=event_pepper,
            OTP_PEPPER=event_pepper,
        )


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


_OTP_DEPLOY_NAMES = ("OTP_MODE", "AUTH_EVENT_PEPPER", "OTP_PEPPER", "TRUSTED_PROXY_IPS")


def test_staging_compose_passes_the_otp_settings():
    compose = Path("docker-compose.staging.yml").read_text()
    for line in (
        "- OTP_MODE=${OTP_MODE:-off}",
        "- AUTH_EVENT_PEPPER=${AUTH_EVENT_PEPPER:-}",
        "- OTP_PEPPER=${OTP_PEPPER:-}",
        "- TRUSTED_PROXY_IPS=${TRUSTED_PROXY_IPS:-127.0.0.1,::1}",
    ):
        assert line in compose


@pytest.mark.parametrize("filename", [".env.staging.example", ".env.prod.example"])
def test_env_examples_list_the_otp_settings_with_empty_peppers(filename):
    lines = Path(filename).read_text().splitlines()
    for name in _OTP_DEPLOY_NAMES:
        assert any(line.startswith(f"{name}=") for line in lines), name
    assert "OTP_MODE=off" in lines
    assert "AUTH_EVENT_PEPPER=" in lines and "OTP_PEPPER=" in lines


def test_prod_example_leaves_static_otp_off():
    lines = Path(".env.prod.example").read_text().splitlines()
    assert "OTP_STATIC_ENABLED=false" in lines


def test_prod_compose_trusts_its_own_network_gateway():
    compose = Path("docker-compose.prod.yml").read_text()
    subnet = re.search(r"- subnet: (\S+)", compose)
    gateway = re.search(r"gateway: (\S+)", compose)
    trusted = re.search(r"- TRUSTED_PROXY_IPS=(\S+)", compose)
    assert subnet and gateway and trusted
    assert trusted.group(1) == gateway.group(1)
    assert ip_address(gateway.group(1)) in ip_network(subnet.group(1))
    # Caddy appends the real client, so a hop the client prepended is ignored.
    proxies = Settings(_env_file=None, TRUSTED_PROXY_IPS=trusted.group(1)).trusted_proxy_ips()
    assert client_ip(gateway.group(1), "198.51.100.7, 203.0.113.5", proxies) == "203.0.113.5"
