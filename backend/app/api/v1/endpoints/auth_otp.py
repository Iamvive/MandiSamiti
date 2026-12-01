"""OTP routes. Schemas and error codes are final.

otp/request and otp/verify answer 501 while OTP_MODE=off.
mpin/reset and logout-everywhere are slice S4. Until then a valid body returns 501.
SMS is slice S9 and is rejected here.
See docs/auth-otp-contract.md.
"""
import time

from fastapi import APIRouter, Depends, HTTPException, Request, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.api.v1.endpoints.auth import _is_bcrypt, _user_for_phone
from app.config import settings
from app.core import otp_service
from app.core.client_ip import client_ip
from app.core.redis_client import get_redis
from app.database import get_db
from app.models.user import User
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


def _require_otp_enabled() -> None:
    if settings.OTP_MODE == "off":
        _not_implemented("S2")


def _request_ip(request: Request) -> str | None:
    # Every X-Forwarded-For header, in order: a client's own header must not hide the proxy's.
    return client_ip(
        request.client.host if request.client else None,
        ",".join(request.headers.getlist("x-forwarded-for")),
        settings.trusted_proxy_ips(),
    )


def _resolve_pass(user: User | None, requested: str) -> tuple[str, bool]:
    """The contract's account table: (pass purpose, is_new_user). Run only after a correct code."""
    if user is None:
        if requested != "signup":
            raise HTTPException(status.HTTP_404_NOT_FOUND, detail={"code": "ACCOUNT_NOT_FOUND"})
        return "signup", True
    if not _is_bcrypt(user.mpin_hash):
        return "legacy_reset", True
    if requested == "signup":
        raise HTTPException(status.HTTP_409_CONFLICT, detail={"code": "ACCOUNT_EXISTS"})
    if requested == "legacy_reset":
        raise HTTPException(status.HTTP_409_CONFLICT, detail={"code": "NOT_LEGACY"})
    return requested, False


@router.post(
    "/otp/request",
    response_model=OtpRequestResponse,
    status_code=status.HTTP_202_ACCEPTED,
    summary="Request a WhatsApp OTP",
    responses=_errors(
        (400, "CHANNEL_UNAVAILABLE"),
        (429, "OTP_RATE_LIMITED, OTP_DEVICE_RATE_LIMITED, OTP_DAILY_CAP"),
        (503, "OTP_DELIVERY_UNAVAILABLE. message is try again shortly"),
        (501, "NOT_IMPLEMENTED while OTP_MODE=off"),
    ),
)
async def request_otp(req: OtpRequest, request: Request, redis=Depends(get_redis)):
    """Same 202 for a registered and an unregistered number. The user table is not read."""
    if req.channel == "sms":
        raise HTTPException(status.HTTP_400_BAD_REQUEST, detail={"code": "CHANNEL_UNAVAILABLE"})
    _require_otp_enabled()
    await otp_service.request_code(
        redis, phone=req.phone, purpose=req.purpose, device_id=req.device_id, ip=_request_ip(request),
    )
    return OtpRequestResponse(
        resend_after_s=settings.OTP_RESEND_COOLDOWN_SECONDS,
        expires_in_s=settings.OTP_EXPIRE_SECONDS,
    )


@router.post(
    "/otp/verify",
    response_model=OtpVerifyResponse,
    summary="Verify an OTP and mint a purpose-scoped pass",
    responses=_errors(
        (401, "OTP_INVALID, OTP_EXPIRED, OTP_LOCKED"),
        (404, "ACCOUNT_NOT_FOUND"),
        (409, "ACCOUNT_EXISTS, NOT_LEGACY"),
        (501, "NOT_IMPLEMENTED while OTP_MODE=off"),
    ),
)
async def verify_otp(req: OtpVerifyRequest, db: AsyncSession = Depends(get_db), redis=Depends(get_redis)):
    """A correct code is used up, whatever the account answer is. S4 consumes the pass."""
    _require_otp_enabled()
    await otp_service.check_code(
        redis, phone=req.phone, purpose=req.purpose, device_id=req.device_id, code=req.code,
    )
    user = await _user_for_phone(db, req.phone)
    purpose, is_new_user = _resolve_pass(user, req.purpose)
    if user is not None:
        user.phone_verified_at = int(time.time() * 1000)
        await db.commit()
    token, lifetime = await otp_service.issue_pass(redis, purpose=purpose, phone=req.phone)
    return OtpVerifyResponse(
        pass_token=token, purpose=purpose, expires_in_s=lifetime, is_new_user=is_new_user,
    )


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
