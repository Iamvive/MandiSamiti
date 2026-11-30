"""OTP routes. Schemas and error codes are final. Sending and checking codes is slice S2.

mpin/reset and logout-everywhere are slice S4. Until then a valid body returns 501.
SMS is slice S9 and is rejected here.
See docs/auth-otp-contract.md.
"""
from fastapi import APIRouter, HTTPException, status

from app.schemas.auth import (
    AuthErrorResponse,
    AuthSession,
    LogoutEverywhereRequest,
    MpinResetRequest,
    OtpRequest,
    OtpRequestResponse,
    OtpVerifyRequest,
    OtpVerifyResponse,
)

router = APIRouter()


def _not_implemented(slice_name: str) -> None:
    raise HTTPException(
        status.HTTP_501_NOT_IMPLEMENTED,
        detail={"code": "NOT_IMPLEMENTED", "slice": slice_name},
    )


def _errors(*pairs: tuple[int, str]) -> dict:
    return {code: {"model": AuthErrorResponse, "description": text} for code, text in pairs}


@router.post(
    "/otp/request",
    response_model=OtpRequestResponse,
    status_code=status.HTTP_202_ACCEPTED,
    summary="Request a WhatsApp OTP",
    responses=_errors(
        (400, "CHANNEL_UNAVAILABLE"),
        (429, "OTP_RATE_LIMITED, OTP_DEVICE_RATE_LIMITED, OTP_DAILY_CAP"),
        (503, "OTP_DELIVERY_UNAVAILABLE. message is try again shortly"),
        (501, "NOT_IMPLEMENTED until S2"),
    ),
)
async def request_otp(req: OtpRequest):
    """Same 202 for a registered and an unregistered number. S2 sends the code."""
    if req.channel == "sms":
        raise HTTPException(status.HTTP_400_BAD_REQUEST, detail={"code": "CHANNEL_UNAVAILABLE"})
    _not_implemented("S2")


@router.post(
    "/otp/verify",
    response_model=OtpVerifyResponse,
    summary="Verify an OTP and mint a purpose-scoped pass",
    responses=_errors(
        (401, "OTP_INVALID, OTP_EXPIRED, OTP_LOCKED"),
        (404, "ACCOUNT_NOT_FOUND"),
        (409, "PHONE_EXISTS, LEGACY_RESET_REQUIRED, NOT_LEGACY"),
        (501, "NOT_IMPLEMENTED until S2"),
    ),
)
async def verify_otp(req: OtpVerifyRequest):
    """S2 checks the code and returns a single-use pass. The stub does not."""
    _not_implemented("S2")


@router.post(
    "/mpin/reset",
    response_model=AuthSession,
    summary="Set a new MPIN after a forgot_mpin or legacy_reset pass",
    responses=_errors(
        (401, "PASS_REQUIRED, PASS_INVALID, PASS_PURPOSE, PASS_PHONE, PASS_USED"),
        (403, "ACCOUNT_DISABLED"),
        (404, "ACCOUNT_NOT_FOUND"),
        (501, "NOT_IMPLEMENTED until S4"),
    ),
)
async def reset_mpin(req: MpinResetRequest):
    """S4 consumes the pass, sets the MPIN, revokes every refresh token, and clears trusted_at on every device."""
    _not_implemented("S4")


@router.post(
    "/logout-everywhere",
    status_code=status.HTTP_204_NO_CONTENT,
    summary="Revoke every refresh token for the user",
    responses=_errors(
        (401, "INVALID_REFRESH"),
        (501, "NOT_IMPLEMENTED until S4"),
    ),
)
async def logout_everywhere(req: LogoutEverywhereRequest):
    """S4 revokes every family and marks every device revoked. One device logout stays on /logout."""
    _not_implemented("S4")
