"""Revoke refresh tokens and device trust."""
import time

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.auth_events import add_event
from app.models.device import Device
from app.models.refresh_token import RefreshToken
from app.models.user import User

_REUSE_REASONS = ("rotated", "reuse")


async def revoke_family_on_reuse(db: AsyncSession, jti: str, ip: str | None) -> bool:
    """False when this jti was not rotated away. Otherwise revoke its family and commit.

    Device trust goes only when the replay ends a live session, so replaying an old token
    again cannot remove trust earned by a later OTP. Every replay writes an event.
    """
    row = (await db.execute(
        select(RefreshToken)
        .where(RefreshToken.jti == jti)
        .execution_options(populate_existing=True)
    )).scalars().first()
    if not row or row.revoked_reason not in _REUSE_REASONS:
        return False
    now = int(time.time() * 1000)
    user = await db.get(User, row.user_id)
    ended = 0
    if row.family_id:
        ended = (await db.execute(
            update(RefreshToken)
            .where(
                RefreshToken.family_id == row.family_id,
                RefreshToken.revoked_at.is_(None),
                RefreshToken.expires_at > now,
            )
            .values(revoked_at=now, revoked_reason="reuse")
        )).rowcount
    if ended and row.device_id:
        await db.execute(
            update(Device)
            .where(Device.user_id == row.user_id, Device.device_id == row.device_id)
            .values(trusted_at=None, otp_required_at=now)
        )
    add_event(
        db, "refresh_reuse", phone=user.phone_number if user else None, ip=ip,
        user_id=row.user_id, device_id=row.device_id,
    )
    await db.commit()
    return True


async def revoke_all_sessions(db: AsyncSession, user_id: str, reason: str, now_ms: int) -> None:
    """Every refresh token and every device's trust. logout_everywhere also revokes the devices."""
    await db.execute(
        update(RefreshToken)
        .where(RefreshToken.user_id == user_id, RefreshToken.revoked_at.is_(None))
        .values(revoked_at=now_ms, revoked_reason=reason)
    )
    values: dict = {"trusted_at": None}
    if reason == "logout_everywhere":
        values.update(revoked_at=now_ms, revoked_reason=reason)
    await db.execute(update(Device).where(Device.user_id == user_id).values(**values))
