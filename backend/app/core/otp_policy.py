"""OTP limits for slice S2.

Send windows count across purposes, so switching purpose does not reset a limit.
The numbers are the Settings defaults. Runtime code reads settings, so an env
override is honored. Prod and staging reject 0. See docs/auth-otp-contract.md.
Per-IP applies only when client_ip() returns an address.
"""
from app.config import Settings

OTP_LENGTH = 6
OTP_SEND_WINDOW_15MIN_SECONDS = 900


def _default(name: str) -> int:
    return Settings.model_fields[name].default


OTP_MAX_ATTEMPTS = _default("OTP_MAX_ATTEMPTS")
OTP_RESEND_COOLDOWN_SECONDS = _default("OTP_RESEND_COOLDOWN_SECONDS")
OTP_SENDS_PER_PHONE_15MIN = _default("OTP_SENDS_PER_PHONE_15MIN")
OTP_SENDS_PER_PHONE_HOUR = _default("OTP_SENDS_PER_PHONE_HOUR")
OTP_SENDS_PER_PHONE_DAY = _default("OTP_SENDS_PER_PHONE_DAY")
OTP_SENDS_PER_DEVICE_HOUR = _default("OTP_SENDS_PER_DEVICE_HOUR")
OTP_SENDS_PER_DEVICE_DAY = _default("OTP_SENDS_PER_DEVICE_DAY")
OTP_SENDS_PER_IP_HOUR = _default("OTP_SENDS_PER_IP_HOUR")
OTP_GLOBAL_DAILY_CAP = _default("OTP_GLOBAL_DAILY_CAP")
DEVICE_TRUST_DAYS = _default("DEVICE_TRUST_DAYS")
DEVICE_MPIN_FAILS_BEFORE_OTP = _default("DEVICE_MPIN_FAILS_BEFORE_OTP")
