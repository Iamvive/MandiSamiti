import logging
import secrets
from typing import List
from pydantic import model_validator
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
        return self

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore"
    )

settings = Settings()

