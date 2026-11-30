import re
from typing import Annotated, Literal, Optional
from pydantic import BaseModel, BeforeValidator, Field

Phone = Field(..., description="10 digit Indian mobile number", examples=["9876543210"])
Mpin = Field(..., pattern=r"^\d{4}$", examples=["1234"])
DeviceId = Field(
    ...,
    min_length=8,
    max_length=64,
    pattern=r"^[A-Za-z0-9_-]+$",
    description="Stable id generated on the device",
    examples=["a1b2c3d4e5f67890"],
)
OptionalDeviceId = Field(
    default=None,
    min_length=8,
    max_length=64,
    pattern=r"^[A-Za-z0-9_-]+$",
    description="Stable id generated on the device. Required when OTP_MODE=required.",
    examples=["a1b2c3d4e5f67890"],
)
OtpPurpose = Literal["signup", "new_device", "forgot_mpin", "legacy_reset"]
OtpChannel = Literal["whatsapp", "sms"]

# Handler codes for the OTP contract. Shape errors are HTTP 422, not these codes.
# NOT_IMPLEMENTED is the S1 stub only. S2 and S4 remove it.
OTP_ERROR_CODES = (
    "INVALID_PHONE",
    "CHANNEL_UNAVAILABLE",
    "OTP_RATE_LIMITED",
    "OTP_DEVICE_RATE_LIMITED",
    "OTP_DAILY_CAP",
    "OTP_DELIVERY_UNAVAILABLE",
    "OTP_INVALID",
    "OTP_EXPIRED",
    "OTP_LOCKED",
    "ACCOUNT_NOT_FOUND",
    "PHONE_EXISTS",
    "LEGACY_RESET_REQUIRED",
    "NOT_LEGACY",
    "PASS_REQUIRED",
    "PASS_INVALID",
    "PASS_PURPOSE",
    "PASS_PHONE",
    "PASS_USED",
    "DEVICE_ID_REQUIRED",
    "DEVICE_MISMATCH",
    "REFRESH_REUSE",
    "INVALID_REFRESH",
    "CHECK_PHONE_RETIRED",
    "ACCOUNT_DISABLED",
    "ACCOUNT_LOCKED",
    "MPIN_INVALID",
    "NOT_IMPLEMENTED",
)

AUTH_EVENT_NAMES = (
    "otp_requested",
    "otp_send_failed",
    "otp_verified",
    "otp_failed",
    "signup",
    "login",
    "login_failed",
    "refresh",
    "refresh_reuse",
    "mpin_reset",
    "legacy_reset",
    "logout",
    "logout_everywhere",
)

REVOKED_REASONS = (
    "rotated",
    "logout",
    "reuse",
    "forgot_mpin",
    "legacy_reset",
    "logout_everywhere",
)

# These three revoke every refresh token for the user and clear trusted_at on every device.
# reuse clears trusted_at only on the device that presented the reused token.
REVOKE_ALL_REASONS = (
    "forgot_mpin",
    "legacy_reset",
    "logout_everywhere",
)


def normalize_phone(value: str) -> str:
    """Accept 10 digits, or the same number with a +91 prefix and spaces."""
    if not isinstance(value, str):
        raise ValueError("INVALID_PHONE")
    phone = value.strip().replace(" ", "")
    if phone.startswith("+91"):
        phone = phone[3:]
    if not re.fullmatch(r"[6-9]\d{9}", phone):
        raise ValueError("INVALID_PHONE")
    return phone


Phone10 = Annotated[str, BeforeValidator(normalize_phone)]


class CheckPhoneRequest(BaseModel):
    phone: str = Phone


class CheckPhoneResponse(BaseModel):
    is_new_user: bool


class SignupRequest(BaseModel):
    phone: str = Phone
    shop_name: str = Field(..., min_length=1, max_length=120)
    owner_name: str = Field(..., min_length=1, max_length=120)
    mandi_name: str = Field(..., min_length=1, max_length=120)
    mpin: str = Mpin
    # Consumed when OTP_MODE is optional (if present) or required. Ignored while S4 is unshipped.
    signup_pass: Optional[str] = None
    device_id: Optional[str] = OptionalDeviceId


class LoginRequest(BaseModel):
    phone: str = Phone
    mpin: str = Mpin
    # login_pass is required for an unknown device when OTP_MODE=required. Purpose new_device.
    login_pass: Optional[str] = None
    device_id: Optional[str] = OptionalDeviceId


class RefreshRequest(BaseModel):
    refresh_token: str
    device_id: Optional[str] = OptionalDeviceId


class LogoutRequest(BaseModel):
    refresh_token: str


class OtpRequest(BaseModel):
    phone: Phone10 = Field(description="10 digit Indian mobile, or +91 plus that number")
    purpose: OtpPurpose
    channel: OtpChannel = "whatsapp"
    device_id: str = DeviceId
    app_version: Optional[str] = Field(default=None, max_length=32)


class OtpRequestResponse(BaseModel):
    """Identical for a registered and an unregistered number."""
    resend_after_s: int
    expires_in_s: int


class OtpVerifyRequest(BaseModel):
    phone: Phone10
    purpose: OtpPurpose
    code: str = Field(pattern=r"^\d{6}$", examples=["482913"])
    device_id: str = DeviceId


class OtpVerifyResponse(BaseModel):
    pass_token: str
    purpose: OtpPurpose
    expires_in_s: int
    is_new_user: bool


class MpinResetRequest(BaseModel):
    phone: Phone10
    reset_pass: str = Field(min_length=1)
    new_mpin: str = Mpin
    device_id: str = DeviceId


class LogoutEverywhereRequest(BaseModel):
    refresh_token: str = Field(min_length=1)


class AuthErrorBody(BaseModel):
    code: str
    message: Optional[str] = None
    retry_after_s: Optional[int] = None
    attempts_left: Optional[int] = None
    slice: Optional[str] = None


class AuthErrorResponse(BaseModel):
    detail: AuthErrorBody


class ShopOut(BaseModel):
    id: str
    shop_name: str
    owner_name: Optional[str] = None
    mandi_name: Optional[str] = None
    phone_number: Optional[str] = None
    address: Optional[str] = None
    gstin: Optional[str] = None
    licence_no: Optional[str] = None


class AuthSession(BaseModel):
    access_token: str
    refresh_token: str
    shop: ShopOut


class RefreshResponse(BaseModel):
    access_token: str
    refresh_token: str
