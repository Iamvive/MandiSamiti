"""Device rows and the known-device rule from docs/auth-otp-contract.md. Callers commit."""
import time

from sqlalchemy import select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import settings
from app.models.device import Device
from app.models.user import User

DAY_MS = 86_400_000


def _now() -> int:
    return int(time.time() * 1000)


def _query(user_id: str, device_id: str):
    return select(Device).where(Device.user_id == user_id, Device.device_id == device_id)


async def find_device(db: AsyncSession, user_id: str, device_id: str) -> Device | None:
    return (await db.execute(_query(user_id, device_id))).scalars().first()


async def get_or_create_device(db: AsyncSession, user: User, device_id: str) -> Device:
    """Commits a new row at once, so two logins cannot both insert it."""
    user_id = user.id
    device = await find_device(db, user_id, device_id)
    if device:
        return device
    device = Device(user_id=user_id, device_id=device_id, mpin_fail_count=0)
    db.add(device)
    try:
        await db.commit()
    except IntegrityError:
        await db.rollback()
        await db.refresh(user)
        device = (await db.execute(_query(user_id, device_id))).scalar_one()
    return device


def _expired(device: Device, now_ms: int) -> bool:
    return (
        device.trusted_at is None
        or now_ms - device.trusted_at > settings.DEVICE_TRUST_DAYS * DAY_MS
    )


def is_known(device: Device | None, now_ms: int) -> bool:
    return bool(
        device
        and device.trusted_at is not None
        and device.revoked_at is None
        and device.otp_required_at is None
        and not _expired(device, now_ms)
    )


def expire_trust(device: Device, now_ms: int) -> bool:
    """Clear trust that has run out. True when the row changed."""
    if device.trusted_at is None or not _expired(device, now_ms):
        return False
    device.trusted_at = None
    return True


def trust(device: Device, now_ms: int) -> None:
    """An OTP proved this device."""
    device.trusted_at = now_ms
    device.otp_required_at = None
    device.revoked_at = None
    device.revoked_reason = None


def logged_in(device: Device, now_ms: int) -> None:
    device.last_login_at = now_ms
    device.last_seen_at = now_ms
    device.mpin_fail_count = 0


async def count_mpin_try(db: AsyncSession, device: Device) -> int:
    """Count one try before the MPIN is checked, and commit. Parallel tries get different numbers."""
    tries = (await db.execute(
        update(Device)
        .where(Device.id == device.id)
        .values(mpin_fail_count=Device.mpin_fail_count + 1, last_seen_at=_now())
        .returning(Device.mpin_fail_count)
    )).scalar_one()
    await db.commit()
    await db.refresh(device)  # so a later reset to 0 is written
    return tries


def record_failed_mpin(device: Device, tries: int) -> bool:
    """The try counted as `tries` was wrong. True on the failure that reaches the limit."""
    limit = settings.DEVICE_MPIN_FAILS_BEFORE_OTP
    if tries >= limit and device.otp_required_at is None:
        device.otp_required_at = _now()
    return tries == limit
