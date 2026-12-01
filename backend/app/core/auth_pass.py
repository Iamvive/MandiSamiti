"""Pass tokens: check them, then consume the jti once. S2 wrote auth_pass:{jti} to Redis."""
from fastapi import HTTPException

from app.config import settings
from app.core.security import decode_token


def _refuse(status_code: int, code: str) -> HTTPException:
    return HTTPException(status_code, detail={"code": code})


def require_device_id(device_id: str | None) -> None:
    if settings.OTP_MODE == "required" and not device_id:
        raise _refuse(400, "DEVICE_ID_REQUIRED")


def _key(jti: str) -> str:
    return f"auth_pass:{jti}"


async def check_pass(
    redis, token: str, *, phone: str, device_id: str | None, purposes: tuple[str, ...]
) -> tuple[str, str]:
    """(jti, purpose) for a live pass that fits this phone, device and route. Consumes nothing."""
    try:
        claims = decode_token(token)
    except HTTPException:
        raise _refuse(401, "PASS_INVALID") from None
    jti = claims.get("jti")
    if claims.get("type") != "auth_pass" or not jti:
        raise _refuse(401, "PASS_INVALID")
    if claims.get("purpose") not in purposes:
        raise _refuse(401, "PASS_PURPOSE")
    if claims.get("phone") != phone:
        raise _refuse(401, "PASS_PHONE")
    # Only the device that did the OTP. A request or a pass with no device id is refused too.
    if not device_id or claims.get("device_id") != device_id:
        raise _refuse(401, "PASS_INVALID")
    if not await redis.exists(_key(jti)):
        raise _refuse(401, "PASS_USED")
    return jti, claims["purpose"]


async def consume_pass(redis, jti: str) -> None:
    """Only the caller that deletes the key succeeds."""
    if await redis.delete(_key(jti)) != 1:
        raise _refuse(401, "PASS_USED")


async def discard_pass(redis, jti: str) -> None:
    await redis.delete(_key(jti))


async def pass_for_route(
    redis, token: str | None, *, phone: str, device_id: str | None,
    purposes: tuple[str, ...], needed: bool,
) -> str | None:
    """The jti to consume, or None when no pass applies. off ignores the field."""
    if settings.OTP_MODE == "off":
        return None
    if not token:
        if needed and settings.OTP_MODE == "required":
            raise _refuse(401, "PASS_REQUIRED")
        return None
    jti, _ = await check_pass(
        redis, token, phone=phone, device_id=device_id, purposes=purposes
    )
    return jti
