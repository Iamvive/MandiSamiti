import logging
import re
import secrets
from typing import List, Literal
from pydantic import ValidationInfo, field_validator, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

logger = logging.getLogger(__name__)

DEFAULT_SECRET_KEY = "mandisamiti-super-secure-production-jwt-key-32chars-min"
MIN_PROD_SECRET_LEN = 32
_DEPLOYED_ENVS = frozenset({"prod", "production", "staging", "stage"})
_FAKE_SENDERS = frozenset({"fake", "console"})
_PLACEHOLDER_PREFIXES = ("replace-me", "change-me", "changeme", "placeholder")
_WHATSAPP_STRIPPED = (
    "WHATSAPP_SENDER",
    "WHATSAPP_TOKEN",
    "WHATSAPP_PHONE_NUMBER_ID",
    "WHATSAPP_APP_SECRET",
    "WHATSAPP_VERIFY_TOKEN",
    "WHATSAPP_TEMPLATE_NAME",
    "WHATSAPP_TEMPLATE_LANG",
    "WHATSAPP_GRAPH_VERSION",
)
_WHATSAPP_WHEN_SENDING = (
    "WHATSAPP_TOKEN",
    "WHATSAPP_PHONE_NUMBER_ID",
    "WHATSAPP_TEMPLATE_NAME",
    "WHATSAPP_TEMPLATE_LANG",
)


def _is_unset_or_placeholder(value: str) -> bool:
    text = (value or "").strip().lower()
    if not text:
        return True
    return any(text.startswith(prefix) for prefix in _PLACEHOLDER_PREFIXES)

# Rate limits and trust windows that must stay on in prod and staging.
DEPLOYED_NONZERO_SETTINGS = (
    "OTP_RESEND_COOLDOWN_SECONDS",
    "OTP_MAX_ATTEMPTS",
    "OTP_SENDS_PER_PHONE_15MIN",
    "OTP_SENDS_PER_PHONE_HOUR",
    "OTP_SENDS_PER_PHONE_DAY",
    "OTP_SENDS_PER_DEVICE_HOUR",
    "OTP_SENDS_PER_DEVICE_DAY",
    "OTP_SENDS_PER_IP_HOUR",
    "OTP_GLOBAL_DAILY_CAP",
    "DEVICE_TRUST_DAYS",
    "DEVICE_MPIN_FAILS_BEFORE_OTP",
)

class Settings(BaseSettings):
    PROJECT_NAME: str = "MandiSamiti Backend API"
    VERSION: str = "1.0.0"
    API_V1_STR: str = "/api/v1"
    APP_ENV: str = "dev"  # "prod" enables the startup secret checks below

    # Security
    SECRET_KEY: str = DEFAULT_SECRET_KEY
    ALGORITHM: str = "HS256"
    ACCESS_TOKEN_EXPIRE_MINUTES: int = 60  # 1 hour
    REFRESH_TOKEN_EXPIRE_MINUTES: int = 60 * 24 * 90  # 90 days
    AUTH_PASS_EXPIRE_MINUTES: int = 10
    
    # Database (Default: local async SQLite; In Docker/VPS: PostgreSQL)
    DATABASE_URL: str = "sqlite+aiosqlite:////Users/appworx/Desktop/Vivek-K/projects/MandiSamiti/backend/mandi_backend.db"
    
    # Redis
    REDIS_URL: str = "redis://localhost:6379/0"
    
    # CORS
    BACKEND_CORS_ORIGINS: List[str] = ["*"]
    
    # OTP Configuration
    OTP_EXPIRE_SECONDS: int = 300  # 5 minutes
    OTP_STATIC_ENABLED: bool = True   # Static-code OTP (no SMS provider yet)
    OTP_STATIC_CODE: str = "123456"
    # off: today's MPIN behaviour. optional/required are enforced in slice S4.
    # Leave this off until S4 is deployed.
    OTP_MODE: Literal["off", "optional", "required"] = "off"
    # HMAC-SHA256 peppers. Empty is allowed only while OTP_MODE=off.
    # Generate with: openssl rand -hex 32
    AUTH_EVENT_PEPPER: str = ""
    OTP_PEPPER: str = ""
    # Play-review allowlist. Empty, or a 10-digit Indian mobile. Never commit a real number.
    OTP_REVIEW_PHONE: str = ""
    # Key id stamped on access, refresh, and pass tokens. Rotation is slice S0.
    JWT_KEY_ID: str = "k1"
    # Direct peers allowed to supply X-Forwarded-For. Comma-separated. Caddy is loopback.
    TRUSTED_PROXY_IPS: str = "127.0.0.1,::1"
    # auth_events retention. The purge job is a later slice.
    AUTH_EVENT_RETENTION_DAYS: int = 180
    # Send caps. Defaults are on. Prod and staging reject 0.
    OTP_RESEND_COOLDOWN_SECONDS: int = 60
    OTP_MAX_ATTEMPTS: int = 5
    OTP_SENDS_PER_PHONE_15MIN: int = 3
    OTP_SENDS_PER_PHONE_HOUR: int = 5
    OTP_SENDS_PER_PHONE_DAY: int = 10
    OTP_SENDS_PER_DEVICE_HOUR: int = 5
    OTP_SENDS_PER_DEVICE_DAY: int = 10
    OTP_SENDS_PER_IP_HOUR: int = 30
    # placeholder pending owner decision
    OTP_GLOBAL_DAILY_CAP: int = 500
    # Days after last_login_at before a device must do OTP and MPIN again.
    DEVICE_TRUST_DAYS: int = 180
    # Wrong MPINs on one device before otp_required_at is set.
    DEVICE_MPIN_FAILS_BEFORE_OTP: int = 5

    # WhatsApp Cloud API. Not wired to login. Values come from the environment.
    # Empty is not a fake sender. Dev opts in with fake or console. Deployed envs refuse those.
    WHATSAPP_SENDER: str = ""
    WHATSAPP_TOKEN: str = ""
    WHATSAPP_PHONE_NUMBER_ID: str = ""
    WHATSAPP_APP_SECRET: str = ""
    WHATSAPP_VERIFY_TOKEN: str = ""
    WHATSAPP_TEMPLATE_NAME: str = ""
    WHATSAPP_TEMPLATE_LANG: str = ""
    WHATSAPP_GRAPH_VERSION: str = "v22.0"

    # Observability (all optional; unset = off). See app/core/observability.py
    SENTRY_DSN: str = ""
    SENTRY_ENVIRONMENT: str = ""  # defaults to APP_ENV
    OPS_TELEGRAM_BOT_TOKEN: str = ""
    OPS_TELEGRAM_CHAT_ID: str = ""

    @field_validator("OTP_MODE", mode="before")
    @classmethod
    def _normalise_otp_mode(cls, value: str) -> str:
        if not isinstance(value, str):
            raise ValueError("OTP_MODE must be off, optional, or required")
        value = value.strip().lower()
        if value not in ("off", "optional", "required"):
            raise ValueError("OTP_MODE must be off, optional, or required")
        return value

    @field_validator("OTP_REVIEW_PHONE")
    @classmethod
    def _review_phone(cls, value: str) -> str:
        value = (value or "").strip()
        if value and not re.fullmatch(r"[6-9]\d{9}", value):
            raise ValueError("OTP_REVIEW_PHONE must be empty or a 10-digit Indian mobile number")
        return value

    @field_validator("JWT_KEY_ID")
    @classmethod
    def _jwt_key_id(cls, value: str) -> str:
        value = (value or "").strip()
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,32}", value):
            raise ValueError("JWT_KEY_ID must be 1-32 characters of letters, digits, underscore, or hyphen")
        return value

    @field_validator("AUTH_EVENT_RETENTION_DAYS")
    @classmethod
    def _retention_days(cls, value: int) -> int:
        if value < 1:
            raise ValueError("AUTH_EVENT_RETENTION_DAYS must be at least 1")
        return value

    @field_validator(*DEPLOYED_NONZERO_SETTINGS)
    @classmethod
    def _non_negative_limit(cls, value: int, info: ValidationInfo) -> int:
        if isinstance(value, bool) or not isinstance(value, int) or value < 0:
            raise ValueError(f"{info.field_name} must be 0 or greater")
        return value

    def trusted_proxy_ips(self) -> set[str]:
        return {part.strip() for part in self.TRUSTED_PROXY_IPS.split(",") if part.strip()}

    @model_validator(mode="after")
    def _check_prod_secrets(self):
        """Runs when the process loads settings, before the API serves traffic."""
        for name in _WHATSAPP_STRIPPED:
            setattr(self, name, (getattr(self, name) or "").strip())

        env = self.APP_ENV.strip().lower()
        if env not in _DEPLOYED_ENVS:
            return self

        key = self.SECRET_KEY
        if not key or key == DEFAULT_SECRET_KEY or key.startswith("change-me") or len(key) < MIN_PROD_SECRET_LEN:
            raise ValueError(
                f"SECRET_KEY is the code default, a change-me placeholder, or shorter than "
                f"{MIN_PROD_SECRET_LEN} chars; refusing to start with APP_ENV={self.APP_ENV}. "
                "Set a random key, e.g. `openssl rand -hex 32`."
            )
        for name in DEPLOYED_NONZERO_SETTINGS:
            if getattr(self, name) < 1:
                raise ValueError(
                    f"{name} must be at least 1 when APP_ENV={self.APP_ENV}. "
                    "0 is not a deployed setting."
                )
        if self.OTP_STATIC_ENABLED:
            logger.warning(
                f"!!! OTP_STATIC_ENABLED=true in APP_ENV={self.APP_ENV}: every phone accepts the static OTP code. "
                "Login security rests on the MPIN only. Switch to an SMS provider before paying shops. !!!"
            )

        sender = self.WHATSAPP_SENDER.lower()
        if sender in _FAKE_SENDERS:
            raise ValueError(
                f"WHATSAPP_SENDER={self.WHATSAPP_SENDER} is refused when APP_ENV={self.APP_ENV}. "
                "fake and console senders are for dev and tests. Leave WHATSAPP_SENDER empty, "
                "or set whatsapp with real credentials."
            )
        missing = [
            name
            for name in ("WHATSAPP_APP_SECRET", "WHATSAPP_VERIFY_TOKEN")
            if _is_unset_or_placeholder(getattr(self, name))
        ]
        if sender == "whatsapp":
            missing.extend(
                name for name in _WHATSAPP_WHEN_SENDING if _is_unset_or_placeholder(getattr(self, name))
            )
        if missing:
            raise ValueError(
                f"Refusing to start with APP_ENV={self.APP_ENV}: "
                + ", ".join(missing)
                + " is empty or a placeholder."
            )
        if self.OTP_MODE != "off":
            for name in ("AUTH_EVENT_PEPPER", "OTP_PEPPER"):
                pepper = getattr(self, name)
                if not pepper or pepper.startswith("change-me") or len(pepper) < MIN_PROD_SECRET_LEN:
                    raise ValueError(
                        f"{name} must be at least {MIN_PROD_SECRET_LEN} characters when "
                        f"OTP_MODE={self.OTP_MODE} and APP_ENV={self.APP_ENV}."
                    )
            if self.AUTH_EVENT_PEPPER == self.OTP_PEPPER:
                raise ValueError(
                    "AUTH_EVENT_PEPPER and OTP_PEPPER must differ when OTP_MODE is not off."
                )
            logger.warning(
                "OTP_MODE=%s. Pass-token enforcement ships in slice S4. "
                "Leave OTP_MODE=off until that slice is deployed.",
                self.OTP_MODE,
            )
        return self

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore"
    )

settings = Settings()

