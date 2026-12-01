import hashlib
import secrets
import time
import uuid
from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from pydantic import ValidationError
from sqlalchemy import select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession
from starlette.concurrency import run_in_threadpool
from app.database import get_db
from app.models.user import User, ShopProfile
from app.models.device import Device
from app.models.refresh_token import RefreshToken
from app.schemas.auth import (
    CheckPhoneRequest, CheckPhoneResponse, SignupRequest, LoginRequest,
    RefreshRequest, LogoutRequest, AuthSession, ShopOut, RefreshResponse,
)
from app.core.auth_events import add_event
from app.core.auth_pass import consume_pass, discard_pass, pass_for_route, require_device_id
from app.core.client_ip import request_ip
from app.core.device_trust import (
    DAY_MS, count_mpin_try, expire_trust, find_device, get_or_create_device, is_known, logged_in,
    record_failed_mpin, trust,
)
from app.core.phone import clean_phone
from app.core.session_revoke import revoke_family_on_reuse
from app.core.security import (
    create_access_token, create_refresh_token, decode_token,
    get_password_hash, verify_password,
)
from app.core.redis_client import get_redis
from app.config import settings

router = APIRouter()

MAX_MPIN_FAILS_PER_PHONE = 10
PHONE_LOCK_S = 86400


def _unauthorized(detail="INVALID_MPIN"):
    return HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=detail)


def _invalid_refresh() -> HTTPException:
    # off keeps the string detail that builds in the field already receive.
    if settings.OTP_MODE == "off":
        return _unauthorized("INVALID_REFRESH")
    return _unauthorized({"code": "INVALID_REFRESH"})


def _bound_device_id(existing: RefreshToken | None, payload: dict) -> str | None:
    if existing and existing.device_id:
        return existing.device_id
    claimed = payload.get("device_id")
    return claimed if isinstance(claimed, str) and claimed else None


def _device_mismatch(requested: str | None, existing: RefreshToken | None, payload: dict) -> bool:
    """A device-bound refresh must be presented with that same device id.

    Omitting device_id is a mismatch. A pre-0004 token with no device id may omit it.
    """
    bound = _bound_device_id(existing, payload)
    if not bound:
        return False
    return requested != bound


def _clean_phone(raw: str) -> str:
    phone = clean_phone(raw)
    if phone is None:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, detail="INVALID_PHONE")
    return phone


async def _user_for_phone(db: AsyncSession, phone: str) -> User | None:
    return (await db.execute(select(User).where(User.phone_number == phone))).scalars().first()


def _session_expiry(exp_ms: int, parent_ms: int | None = None) -> int:
    """off: the token's own 90 days. Otherwise 30 days from sign-in; a rotation never extends it."""
    if settings.OTP_MODE == "off":
        return exp_ms
    cap = int(time.time() * 1000) + settings.SESSION_DAYS * DAY_MS
    return min(exp_ms, cap, parent_ms or cap)


async def _issue_session(
    db: AsyncSession,
    user: User,
    shop: ShopProfile,
    device_id: str | None = None,
) -> AuthSession:
    family_id = str(uuid.uuid4())
    refresh, jti, exp_ms = create_refresh_token(user.id, device_id=device_id, family_id=family_id)
    db.add(RefreshToken(
        jti=jti, user_id=user.id, expires_at=_session_expiry(exp_ms), device_id=device_id, family_id=family_id,
    ))
    await db.commit()
    return AuthSession(
        access_token=create_access_token(subject=user.id, shop_id=user.shop_id, role=user.role),
        refresh_token=refresh,
        shop=ShopOut(
            id=shop.id, shop_name=shop.shop_name, owner_name=shop.owner_name,
            mandi_name=shop.mandi_name, phone_number=shop.phone_number,
        ),
    )


def _is_bcrypt(mpin_hash: str | None) -> bool:
    return bool(mpin_hash) and mpin_hash.startswith("$2")


def _account_exists() -> HTTPException:
    # Same shape as the other auth codes, and nothing beyond it: no shop, name, or hash.
    return HTTPException(status.HTTP_409_CONFLICT, detail={"code": "ACCOUNT_EXISTS"})


def _legacy_sha256_matches(plain: str, stored: str) -> bool:
    """Unsalted SHA-256 hex of the PIN, the hash older accounts still have."""
    if len(stored) != 64:
        return False
    try:
        int(stored, 16)
    except ValueError:
        return False
    digest = hashlib.sha256(plain.encode("utf-8")).hexdigest()
    return secrets.compare_digest(digest, stored.lower())


def _pin_matches(plain: str, stored: str | None) -> bool:
    if not stored:
        return False
    if _is_bcrypt(stored):
        return verify_password(plain, stored)
    return _legacy_sha256_matches(plain, stored)


@router.post("/check-phone", response_model=CheckPhoneResponse)
async def check_phone(request: Request, db: AsyncSession = Depends(get_db)):
    # Retired before the body is read, so a missing body is 410, not 422.
    if settings.OTP_MODE == "required":
        raise HTTPException(status.HTTP_410_GONE, detail={"code": "CHECK_PHONE_RETIRED"})
    try:
        payload = await request.json()
    except Exception:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, detail="INVALID_PHONE")
    try:
        req = CheckPhoneRequest.model_validate(payload)
    except ValidationError:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, detail="INVALID_PHONE")
    phone = _clean_phone(req.phone)
    user = await _user_for_phone(db, phone)
    # Any row counts, including a legacy hash, a null hash, and an inactive account.
    return CheckPhoneResponse(is_new_user=user is None)


@router.post("/signup", response_model=AuthSession)
async def signup(
    req: SignupRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    require_device_id(req.device_id)
    phone = _clean_phone(req.phone)
    jti = await pass_for_route(
        redis, req.signup_pass, phone=phone, device_id=req.device_id,
        purposes=("signup",), needed=True,
    )
    existing = await _user_for_phone(db, phone)
    if existing:
        raise _account_exists()
    if jti:
        await consume_pass(redis, jti)
    shop = ShopProfile(
        id=str(uuid.uuid4()), shop_name=req.shop_name, owner_name=req.owner_name,
        mandi_name=req.mandi_name, phone_number=phone,
    )
    user = User(
        phone_number=phone, name=req.owner_name, role="OWNER", shop_id=shop.id,
        mpin_hash=await run_in_threadpool(get_password_hash, req.mpin),
        phone_verified_at=int(time.time() * 1000) if jti else None,
    )
    db.add(shop)
    await db.flush()
    db.add(user)
    try:
        await db.flush()
    except IntegrityError:
        await db.rollback()
        raise _account_exists()
    if req.device_id:
        now = int(time.time() * 1000)
        device = Device(user_id=user.id, device_id=req.device_id)
        if jti:
            trust(device, now)
        logged_in(device, now)
        db.add(device)
    add_event(
        db, "signup", phone=phone, ip=request_ip(request),
        user_id=user.id, device_id=req.device_id,
    )
    return await _issue_session(db, user, shop, device_id=req.device_id)


@router.post("/login", response_model=AuthSession)
async def login(
    req: LoginRequest, request: Request,
    db: AsyncSession = Depends(get_db), redis=Depends(get_redis),
):
    require_device_id(req.device_id)
    phone = _clean_phone(req.phone)

    # Check if account is already locked
    fail_key = f"mpin_fail:{phone}"
    current_fails = int(await redis.get(fail_key) or 0)
    if current_fails >= MAX_MPIN_FAILS_PER_PHONE:
        raise _unauthorized({"code": "ACCOUNT_LOCKED"})

    user = await _user_for_phone(db, phone)
    usable = bool(user and user.is_active and user.mpin_hash)
    now = int(time.time() * 1000)
    device = None
    if usable and req.device_id:
        device = await find_device(db, user.id, req.device_id)
        if device and settings.OTP_MODE != "off" and expire_trust(device, now):
            await db.commit()
    # An unknown phone is never a known device, so both get the same answer.
    jti = await pass_for_route(
        redis, req.login_pass, phone=phone, device_id=req.device_id, purposes=("new_device",),
        needed=not is_known(device, now),
    )

    event = dict(phone=phone, ip=request_ip(request), device_id=req.device_id)
    if not usable:
        add_event(db, "login_failed", user_id=user.id if user else None, **event)
        await db.commit()
        raise _unauthorized({"code": "MPIN_INVALID", "attempts_left": max(0, MAX_MPIN_FAILS_PER_PHONE - current_fails)})

    if req.device_id and device is None:
        device = await get_or_create_device(db, user, req.device_id)

    # Both limits count the try before the MPIN is checked, so parallel guesses cannot all pass them.
    # A success clears both counts.
    tries = 0
    if device:
        tries = await count_mpin_try(db, device)
        # A pass proves an OTP, so only the phone lock bounds a try that has one.
        if settings.OTP_MODE == "required" and not jti and tries > settings.DEVICE_MPIN_FAILS_BEFORE_OTP:
            raise _unauthorized({"code": "PASS_REQUIRED"})
    user_fails = await redis.incr(fail_key)
    await redis.expire(fail_key, PHONE_LOCK_S, nx=True)
    if user_fails > MAX_MPIN_FAILS_PER_PHONE:
        raise _unauthorized({"code": "ACCOUNT_LOCKED"})

    is_valid = await run_in_threadpool(_pin_matches, req.mpin, user.mpin_hash)
    if not is_valid:
        if device and record_failed_mpin(device, tries) and jti:
            await discard_pass(redis, jti)
        add_event(db, "login_failed", user_id=user.id, **event)
        await db.commit()
        if user_fails >= MAX_MPIN_FAILS_PER_PHONE:
            raise _unauthorized({"code": "ACCOUNT_LOCKED"})
        raise _unauthorized({"code": "MPIN_INVALID", "attempts_left": max(0, MAX_MPIN_FAILS_PER_PHONE - user_fails)})

    await redis.delete(fail_key)
    shop = (await db.execute(select(ShopProfile).where(ShopProfile.id == user.shop_id))).scalars().first()
    if not shop:
        raise _unauthorized()
    if jti:
        await consume_pass(redis, jti)
        user.phone_verified_at = now
    if device:
        if jti:
            trust(device, now)
        logged_in(device, now)
    add_event(db, "login", user_id=user.id, **event)
    return await _issue_session(db, user, shop, device_id=req.device_id)


@router.post("/refresh", response_model=RefreshResponse)
async def refresh(req: RefreshRequest, request: Request, db: AsyncSession = Depends(get_db)):
    require_device_id(req.device_id)
    try:
        payload = decode_token(req.refresh_token)
    except HTTPException:
        raise _invalid_refresh()
    if payload.get("type") != "refresh" or not payload.get("jti"):
        raise _invalid_refresh()
    existing = (
        await db.execute(select(RefreshToken).where(RefreshToken.jti == payload["jti"]))
    ).scalars().first()
    # A different device id must not rotate the token. S4 turns a replay into REFRESH_REUSE.
    if _device_mismatch(req.device_id, existing, payload):
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, detail={"code": "DEVICE_MISMATCH"})
    now = int(time.time() * 1000)
    # Stamp the family onto the revoked row too, so a pre-0004 null family is not a dead end.
    family_id = (
        (existing.family_id if existing and existing.family_id else None)
        or (payload.get("family_id") if isinstance(payload.get("family_id"), str) else None)
        or str(uuid.uuid4())
    )
    # Atomic rotate: only one caller can flip revoked_at from NULL.
    res = await db.execute(
        update(RefreshToken)
        .where(RefreshToken.jti == payload["jti"], RefreshToken.revoked_at.is_(None), RefreshToken.expires_at > now)
        .values(revoked_at=now, last_used_at=now, revoked_reason="rotated", family_id=family_id)
    )
    if res.rowcount != 1:
        await db.rollback()
        if settings.OTP_MODE != "off" and await revoke_family_on_reuse(db, payload["jti"], request_ip(request)):
            raise HTTPException(status.HTTP_401_UNAUTHORIZED, detail={"code": "REFRESH_REUSE"})
        raise _invalid_refresh()
    user = (await db.execute(select(User).where(User.id == payload["sub"]))).scalars().first()
    if not user or not user.is_active:
        await db.rollback()
        raise _invalid_refresh()
    device_id = req.device_id or (existing.device_id if existing else None) or payload.get("device_id")
    new_refresh, jti, exp_ms = create_refresh_token(user.id, device_id=device_id, family_id=family_id)
    db.add(RefreshToken(
        jti=jti, user_id=user.id, expires_at=_session_expiry(exp_ms, existing.expires_at),
        device_id=device_id, family_id=family_id,
    ))
    add_event(
        db, "refresh", phone=user.phone_number, ip=request_ip(request),
        user_id=user.id, device_id=device_id,
    )
    await db.commit()
    return RefreshResponse(
        access_token=create_access_token(subject=user.id, shop_id=user.shop_id, role=user.role),
        refresh_token=new_refresh,
    )


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(req: LogoutRequest, request: Request, db: AsyncSession = Depends(get_db)):
    try:
        payload = decode_token(req.refresh_token)
    except HTTPException:
        return Response(status_code=status.HTTP_204_NO_CONTENT)
    if payload.get("type") == "refresh" and payload.get("jti"):
        res = await db.execute(
            update(RefreshToken)
            .where(RefreshToken.jti == payload["jti"], RefreshToken.revoked_at.is_(None))
            .values(revoked_at=int(time.time() * 1000), revoked_reason="logout")
        )
        if res.rowcount == 1:
            add_event(
                db, "logout", ip=request_ip(request),
                user_id=payload.get("sub"), device_id=payload.get("device_id"),
            )
        await db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)
