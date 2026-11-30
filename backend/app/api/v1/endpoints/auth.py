import hashlib
import re
import secrets
import time
import uuid
from fastapi import APIRouter, Depends, HTTPException, Response, status
from sqlalchemy import select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession
from starlette.concurrency import run_in_threadpool
from app.database import get_db
from app.models.user import User, ShopProfile
from app.models.refresh_token import RefreshToken
from app.schemas.auth import (
    CheckPhoneRequest, CheckPhoneResponse, SignupRequest, LoginRequest,
    RefreshRequest, LogoutRequest, AuthSession, ShopOut, RefreshResponse,
)
from app.core.phone import clean_phone
from app.core.security import (
    create_access_token, create_refresh_token, decode_token,
    get_password_hash, verify_password,
)
from app.core.redis_client import get_redis
from app.config import settings

router = APIRouter()

PHONE_RE = re.compile(r"^[6-9]\d{9}$", re.ASCII)
MAX_MPIN_FAILS_PER_PHONE = 10
PHONE_LOCK_S = 86400


def _unauthorized(detail="INVALID_MPIN"):
    return HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=detail)


def _device_mismatch(requested: str | None, existing: RefreshToken | None, payload: dict) -> bool:
    if not requested:
        return False
    bound = None
    if existing and existing.device_id:
        bound = existing.device_id
    elif payload.get("device_id"):
        bound = payload["device_id"]
    return bool(bound) and bound != requested


def _clean_phone(raw: str) -> str:
    phone = clean_phone(raw)
    if phone is None:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, detail="INVALID_PHONE")
    return phone


async def _user_for_phone(db: AsyncSession, phone: str) -> User | None:
    return (await db.execute(select(User).where(User.phone_number == phone))).scalars().first()


async def _issue_session(
    db: AsyncSession,
    user: User,
    shop: ShopProfile,
    device_id: str | None = None,
) -> AuthSession:
    family_id = str(uuid.uuid4())
    refresh, jti, exp_ms = create_refresh_token(user.id, device_id=device_id, family_id=family_id)
    db.add(RefreshToken(
        jti=jti, user_id=user.id, expires_at=exp_ms, device_id=device_id, family_id=family_id,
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
async def check_phone(req: CheckPhoneRequest, db: AsyncSession = Depends(get_db)):
    # New clients learn new-vs-existing from otp/verify, after they prove the phone.
    # Old builds keep this route until OTP_MODE=required.
    if settings.OTP_MODE == "required":
        raise HTTPException(status.HTTP_410_GONE, detail={"code": "CHECK_PHONE_RETIRED"})
    phone = _clean_phone(req.phone)
    user = await _user_for_phone(db, phone)
    return CheckPhoneResponse(is_new_user=user is None)


@router.post("/signup", response_model=AuthSession)
async def signup(req: SignupRequest, db: AsyncSession = Depends(get_db)):
    phone = _clean_phone(req.phone)
    existing = await _user_for_phone(db, phone)
    if existing:
        raise _account_exists()
    shop = ShopProfile(
        id=str(uuid.uuid4()), shop_name=req.shop_name, owner_name=req.owner_name,
        mandi_name=req.mandi_name, phone_number=phone,
    )
    user = User(
        phone_number=phone, name=req.owner_name, role="OWNER", shop_id=shop.id,
        mpin_hash=await run_in_threadpool(get_password_hash, req.mpin),
    )
    db.add(shop)
    await db.flush()
    db.add(user)
    try:
        await db.flush()
    except IntegrityError:
        await db.rollback()
        raise _account_exists()
    return await _issue_session(db, user, shop, device_id=req.device_id)


@router.post("/login", response_model=AuthSession)
async def login(req: LoginRequest, db: AsyncSession = Depends(get_db), redis=Depends(get_redis)):
    phone = _clean_phone(req.phone)

    # Check if account is already locked
    fail_key = f"mpin_fail:{phone}"
    current_fails = int(await redis.get(fail_key) or 0)
    if current_fails >= MAX_MPIN_FAILS_PER_PHONE:
        raise _unauthorized({"code": "ACCOUNT_LOCKED"})

    user = await _user_for_phone(db, phone)
    if not user or not user.is_active or not user.mpin_hash:
        raise _unauthorized({"code": "MPIN_INVALID", "attempts_left": max(0, MAX_MPIN_FAILS_PER_PHONE - current_fails)})

    is_valid = await run_in_threadpool(_pin_matches, req.mpin, user.mpin_hash)
    if not is_valid:
        user_fails = await redis.incr(fail_key)
        await redis.expire(fail_key, PHONE_LOCK_S, nx=True)
        if user_fails >= MAX_MPIN_FAILS_PER_PHONE:
            raise _unauthorized({"code": "ACCOUNT_LOCKED"})
        raise _unauthorized({"code": "MPIN_INVALID", "attempts_left": max(0, MAX_MPIN_FAILS_PER_PHONE - user_fails)})

    await redis.delete(fail_key)
    shop = (await db.execute(select(ShopProfile).where(ShopProfile.id == user.shop_id))).scalars().first()
    if not shop:
        raise _unauthorized()
    return await _issue_session(db, user, shop, device_id=req.device_id)


@router.post("/refresh", response_model=RefreshResponse)
async def refresh(req: RefreshRequest, db: AsyncSession = Depends(get_db)):
    try:
        payload = decode_token(req.refresh_token)
    except HTTPException:
        raise _unauthorized("INVALID_REFRESH")
    if payload.get("type") != "refresh" or not payload.get("jti"):
        raise _unauthorized("INVALID_REFRESH")
    existing = (
        await db.execute(select(RefreshToken).where(RefreshToken.jti == payload["jti"]))
    ).scalars().first()
    # A different device id must not rotate the token. S4 turns a replay into REFRESH_REUSE.
    if _device_mismatch(req.device_id, existing, payload):
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, detail={"code": "DEVICE_MISMATCH"})
    now = int(time.time() * 1000)
    # Atomic rotate: only one caller can flip revoked_at from NULL.
    res = await db.execute(
        update(RefreshToken)
        .where(RefreshToken.jti == payload["jti"], RefreshToken.revoked_at.is_(None), RefreshToken.expires_at > now)
        .values(revoked_at=now, last_used_at=now, revoked_reason="rotated")
    )
    if res.rowcount != 1:
        await db.rollback()
        raise _unauthorized("INVALID_REFRESH")
    user = (await db.execute(select(User).where(User.id == payload["sub"]))).scalars().first()
    if not user or not user.is_active:
        await db.rollback()
        raise _unauthorized("INVALID_REFRESH")
    device_id = req.device_id or (existing.device_id if existing else None) or payload.get("device_id")
    family_id = (
        (existing.family_id if existing and existing.family_id else None)
        or payload.get("family_id")
        or str(uuid.uuid4())
    )
    new_refresh, jti, exp_ms = create_refresh_token(user.id, device_id=device_id, family_id=family_id)
    db.add(RefreshToken(
        jti=jti, user_id=user.id, expires_at=exp_ms, device_id=device_id, family_id=family_id,
    ))
    await db.commit()
    return RefreshResponse(
        access_token=create_access_token(subject=user.id, shop_id=user.shop_id, role=user.role),
        refresh_token=new_refresh,
    )


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(req: LogoutRequest, db: AsyncSession = Depends(get_db)):
    try:
        payload = decode_token(req.refresh_token)
    except HTTPException:
        return Response(status_code=status.HTTP_204_NO_CONTENT)
    if payload.get("type") == "refresh" and payload.get("jti"):
        await db.execute(
            update(RefreshToken)
            .where(RefreshToken.jti == payload["jti"], RefreshToken.revoked_at.is_(None))
            .values(revoked_at=int(time.time() * 1000), revoked_reason="logout")
        )
        await db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)
