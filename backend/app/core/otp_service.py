"""Send and check OTP codes. Keys and limits are the tables in docs/auth-otp-contract.md.

Redis holds code_hmac, never the code, and phone_key, never the phone. A code is
stored under the device that asked for it. Nothing here logs a code or a phone.
Errors are raised as HTTPException in the contract's {"detail": {"code": ...}} shape.
"""
import logging
import secrets
import time

from fastapi import HTTPException

from app.config import settings
from app.core.auth_hmac import hmac_sha256_hex
from app.core.otp_policy import OTP_LENGTH, OTP_SEND_WINDOW_15MIN_SECONDS
from app.core.security import create_pass_token
from app.core.whatsapp_sender import WhatsAppSendError, whatsapp_sender_from_settings

logger = logging.getLogger(__name__)

HOUR_S = 3600
DAY_S = 86400


def _error(status_code: int, code: str, **fields) -> HTTPException:
    return HTTPException(status_code, detail={"code": code, **fields})


def _delivery_unavailable(kind: str) -> HTTPException:
    logger.warning("otp delivery failed kind=%s", kind)
    return _error(503, "OTP_DELIVERY_UNAVAILABLE", message="try again shortly")


def _phone_key(phone: str) -> str:
    return hmac_sha256_hex(settings.OTP_PEPPER, f"phone:{phone}")


def _code_hmac(phone: str, purpose: str, code: str) -> str:
    return hmac_sha256_hex(settings.OTP_PEPPER, f"{phone}:{purpose}:{code}")


def _code_key(purpose: str, phone: str, device_id: str) -> str:
    # One live code per device, so another device cannot guess at it or replace it.
    return f"otp:{purpose}:{_phone_key(phone)}:{device_id}"


def _send_limits(phone: str, device_id: str, ip: str | None) -> list[tuple[str, int, int, str]]:
    """(key, cap, window seconds, error code). Windows count across purposes."""
    s = settings
    phone_key = _phone_key(phone)
    phone_code, device_code = "OTP_RATE_LIMITED", "OTP_DEVICE_RATE_LIMITED"
    limits = [
        (f"otp_phone_15m:{phone_key}", s.OTP_SENDS_PER_PHONE_15MIN, OTP_SEND_WINDOW_15MIN_SECONDS, phone_code),
        (f"otp_phone_1h:{phone_key}", s.OTP_SENDS_PER_PHONE_HOUR, HOUR_S, phone_code),
        (f"otp_phone_1d:{phone_key}", s.OTP_SENDS_PER_PHONE_DAY, DAY_S, phone_code),
        (f"otp_device_1h:{device_id}", s.OTP_SENDS_PER_DEVICE_HOUR, HOUR_S, device_code),
        (f"otp_device_1d:{device_id}", s.OTP_SENDS_PER_DEVICE_DAY, DAY_S, device_code),
    ]
    if ip:
        ip_hash = hmac_sha256_hex(s.AUTH_EVENT_PEPPER, ip)
        limits.append((f"otp_ip_1h:{ip_hash}", s.OTP_SENDS_PER_IP_HOUR, HOUR_S, phone_code))
    if s.OTP_GLOBAL_DAILY_CAP > 0:  # 0 is accepted only in dev, where it skips this check
        until_utc_midnight = DAY_S - int(time.time()) % DAY_S
        limits.append(("otp_global_1d", s.OTP_GLOBAL_DAILY_CAP, until_utc_midnight, "OTP_DAILY_CAP"))
    return limits


async def _reserve_send(redis, phone: str, limits: list[tuple[str, int, int, str]]) -> None:
    """Count this send against every limit, or raise 429 and count nothing."""
    cooldown_key = f"otp_cooldown:{_phone_key(phone)}"
    cooldown = settings.OTP_RESEND_COOLDOWN_SECONDS
    if cooldown > 0 and not await redis.set(cooldown_key, 1, ex=cooldown, nx=True):
        wait = max(1, await redis.ttl(cooldown_key))
        raise _error(429, "OTP_RATE_LIMITED", retry_after_s=wait)

    # Increment first, then compare, so parallel requests cannot all pass the same check.
    async with redis.pipeline(transaction=True) as pipe:
        for key, _, window, _ in limits:
            pipe.incr(key)
            pipe.expire(key, window, nx=True)
            pipe.ttl(key)
        results = await pipe.execute()
    over = [
        (max(1, ttl), code)
        for (_, cap, _, code), count, ttl in zip(limits, results[::3], results[2::3])
        if count > cap
    ]
    if not over:
        return

    async with redis.pipeline(transaction=True) as pipe:
        for key, _, window, _ in limits:
            pipe.decr(key)
            pipe.expire(key, window, nx=True)  # never leave a counter without a TTL
        pipe.delete(cooldown_key)
        await pipe.execute()
    wait, code = max(over)  # the limit that lasts longest
    raise _error(429, code, retry_after_s=wait)


async def request_code(redis, *, phone: str, purpose: str, device_id: str, ip: str | None) -> str:
    try:
        sender = whatsapp_sender_from_settings()
    except WhatsAppSendError as err:
        raise _delivery_unavailable(err.kind) from None

    code = f"{secrets.randbelow(10 ** OTP_LENGTH):0{OTP_LENGTH}d}"
    # Both peppers are used before anything is spent or sent. An empty one raises here.
    code_hmac = _code_hmac(phone, purpose, code)
    await _reserve_send(redis, phone, _send_limits(phone, device_id, ip))

    try:
        # One attempt. After a timeout Meta may already have the message, so the send stays counted.
        sent = await sender.send(phone, code)
    except WhatsAppSendError as err:
        raise _delivery_unavailable(err.kind) from None

    # Stored only after a send, so a failed resend leaves the earlier code usable.
    key = _code_key(purpose, phone, device_id)
    async with redis.pipeline(transaction=True) as pipe:
        pipe.delete(key)
        pipe.hset(key, mapping={"code_hmac": code_hmac, "fails": 0, "wamid": sent.wamid})
        pipe.expire(key, settings.OTP_EXPIRE_SECONDS)
        await pipe.execute()
    return sent.wamid


async def check_code(redis, *, phone: str, purpose: str, device_id: str, code: str) -> None:
    """Consume a correct code, or raise OTP_INVALID, OTP_LOCKED, or OTP_EXPIRED."""
    key = _code_key(purpose, phone, device_id)

    async def attempt(pipe):
        # The key is watched. A parallel guess or a resend makes this run again.
        stored = await pipe.hgetall(key)
        if not stored:
            return "OTP_EXPIRED", {}
        matched = secrets.compare_digest(stored["code_hmac"], _code_hmac(phone, purpose, code))
        left = max(0, settings.OTP_MAX_ATTEMPTS - int(stored["fails"]) - 1)
        pipe.multi()
        if matched or left == 0:
            pipe.delete(key)
        else:
            pipe.hincrby(key, "fails", 1)  # keeps the TTL
        if matched:
            return None, {}
        return ("OTP_INVALID" if left else "OTP_LOCKED"), {"attempts_left": left}

    failure, fields = await redis.transaction(attempt, key, value_from_callable=True)
    if failure:
        raise _error(401, failure, **fields)


async def issue_pass(redis, *, purpose: str, phone: str, device_id: str) -> tuple[str, int]:
    """Mint a pass and record its jti for S4 to consume once. Returns (token, lifetime seconds)."""
    token, jti = create_pass_token(purpose, phone, device_id)
    lifetime = settings.AUTH_PASS_EXPIRE_MINUTES * 60
    await redis.set(f"auth_pass:{jti}", purpose, ex=lifetime)
    return token, lifetime
