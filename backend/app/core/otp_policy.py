"""OTP limits for slice S2.

Send windows count across purposes, so switching purpose does not reset a limit.
Numeric limits are read from the live settings object on each attribute lookup.
Do not bind them with a from-import. Per-IP applies only when client_ip() returns
an address. Prod and staging reject 0. See docs/auth-otp-contract.md.
"""
from app.config import settings

OTP_LENGTH = 6
OTP_SEND_WINDOW_15MIN_SECONDS = 900

_LIVE = (
    "OTP_MAX_ATTEMPTS",
    "OTP_RESEND_COOLDOWN_SECONDS",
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


def __getattr__(name: str):
    if name in _LIVE:
        return getattr(settings, name)
    raise AttributeError(f"module {__name__!r} has no attribute {name!r}")
