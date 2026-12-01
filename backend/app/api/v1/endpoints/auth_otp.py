"""OTP routes. Schemas and error codes are final.

otp/request and otp/verify answer 501 while OTP_MODE=off.
mpin/reset and logout-everywhere answer 501 while OTP_MODE=off.
SMS is slice S9 and is rejected here.
See docs/auth-otp-contract.md.
"""
import time

from fastapi import APIRouter, Depends, HTTPException, Request, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession
from starlette.concurrency import run_in_threadpool

from app.api.v1.endpoints.auth import _is_bcrypt, _issue_session, _user_for_phone
from app.config import settings
from app.core import otp_service
from app.core.auth_events import add_event
from app.core.auth_pass import check_pass, consume_pass
from app.core.client_ip import request_ip
from app.core.device_trust import find_device, logged_in, trust
from app.core.redis_client import get_redis
from app.core.security import decode_token, get_password_hash
from app.core.session_revoke import revoke_all_sessions
from app.database import get_db
from app.models.device import Device
from app.models.refresh_token import RefreshToken
from app.models.user import ShopProfile, User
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


def _require_s4() -> None:
    if settings.OTP_MODE == "off":
        _not_implemented("S4")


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
async def request_otp(
    req: OtpRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    """Same 202 for a registered and an unregistered number. The user table is not read."""
    if req.channel == "sms":
        raise HTTPException(status.HTTP_400_BAD_REQUEST, detail={"code": "CHANNEL_UNAVAILABLE"})
    _require_otp_enabled()
    ip = request_ip(request)
    event = dict(
        phone=req.phone, ip=ip, purpose=req.purpose, channel=req.channel,
        device_id=req.device_id, app_version=req.app_version,
    )
    try:
        wamid = await otp_service.request_code(
            redis, phone=req.phone, purpose=req.purpose, device_id=req.device_id, ip=ip,
        )
    except HTTPException as err:
        if err.status_code == status.HTTP_503_SERVICE_UNAVAILABLE:
            add_event(db, "otp_send_failed", error_code=err.detail["code"], **event)
            await db.commit()
        raise
    add_event(db, "otp_requested", wamid=wamid, **event)
    await db.commit()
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
async def verify_otp(
    req: OtpVerifyRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    """A correct code is used up, whatever the account answer is. S4 consumes the pass."""
    _require_otp_enabled()
    event = dict(phone=req.phone, ip=request_ip(request), purpose=req.purpose, device_id=req.device_id)
    try:
        await otp_service.check_code(
            redis, phone=req.phone, purpose=req.purpose, device_id=req.device_id, code=req.code,
        )
    except HTTPException as err:
        # No live code writes nothing, as the contract says for another device.
        if err.detail["code"] != "OTP_EXPIRED":
            add_event(db, "otp_failed", error_code=err.detail["code"], **event)
            await db.commit()
        raise
    user = await _user_for_phone(db, req.phone)
    add_event(db, "otp_verified", user_id=user.id if user else None, **event)
    await db.commit()
    purpose, is_new_user = _resolve_pass(user, req.purpose)
    if user is not None:
        user.phone_verified_at = int(time.time() * 1000)
        await db.commit()
    token, lifetime = await otp_service.issue_pass(
        redis, purpose=purpose, phone=req.phone, device_id=req.device_id,
    )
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
        (501, "NOT_IMPLEMENTED while OTP_MODE=off"),
    ),
)
async def reset_mpin(
    req: MpinResetRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    """Set a new MPIN, revoke every session, and trust this device only."""
    _require_s4()
    jti, purpose = await check_pass(
        redis, req.reset_pass, phone=req.phone, device_id=req.device_id,
        purposes=("forgot_mpin", "legacy_reset"),
    )
    user = await _user_for_phone(db, req.phone)
    if user is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, detail={"code": "ACCOUNT_NOT_FOUND"})
    legacy_staff = not _is_bcrypt(user.mpin_hash) and user.role != "OWNER"
    shop = (await db.execute(select(ShopProfile).where(ShopProfile.id == user.shop_id))).scalars().first()
    # The refusal for a missing shop keeps the pass: nothing was changed.
    if not user.is_active or legacy_staff or (shop is None):
        raise HTTPException(status.HTTP_403_FORBIDDEN, detail={"code": "ACCOUNT_DISABLED"})
    new_hash = await run_in_threadpool(get_password_hash, req.new_mpin)
    await consume_pass(redis, jti)

    now = int(time.time() * 1000)
    user.mpin_hash = new_hash
    user.phone_verified_at = now
    await revoke_all_sessions(db, user.id, purpose, now)
    device = await find_device(db, user.id, req.device_id)
    if device is None:
        device = Device(user_id=user.id, device_id=req.device_id)
        db.add(device)
    trust(device, now)
    logged_in(device, now)
    add_event(
        db, "legacy_reset" if purpose == "legacy_reset" else "mpin_reset",
        phone=req.phone, ip=request_ip(request), purpose=purpose,
        user_id=user.id, device_id=req.device_id,
    )
    session = await _issue_session(db, user, shop, device_id=req.device_id)  # commits
    await redis.delete(f"mpin_fail:{req.phone}")
    return session


@router.post(
    "/logout-everywhere",
    status_code=status.HTTP_204_NO_CONTENT,
    summary="Revoke every refresh token for the user",
    responses=_errors(
        (401, "INVALID_REFRESH"),
        (501, "NOT_IMPLEMENTED while OTP_MODE=off"),
    ),
)
async def logout_everywhere(
    req: LogoutEverywhereRequest, request: Request, db: AsyncSession = Depends(get_db),
):
    """Revoke every session and every device. No new session."""
    _require_s4()
    invalid = HTTPException(status.HTTP_401_UNAUTHORIZED, detail={"code": "INVALID_REFRESH"})
    try:
        payload = decode_token(req.refresh_token)
    except HTTPException:
        raise invalid from None
    if payload.get("type") != "refresh" or not payload.get("jti"):
        raise invalid
    now = int(time.time() * 1000)
    row = (await db.execute(
        select(RefreshToken).where(
            RefreshToken.jti == payload["jti"],
            RefreshToken.revoked_at.is_(None),
            RefreshToken.expires_at > now,
        )
    )).scalars().first()
    if row is None:
        raise invalid
    user = await db.get(User, row.user_id)
    await revoke_all_sessions(db, row.user_id, "logout_everywhere", now)
    add_event(
        db, "logout_everywhere", phone=user.phone_number if user else None,
        ip=request_ip(request), user_id=row.user_id, device_id=row.device_id,
    )
    await db.commit()
