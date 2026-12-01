"""Write auth_events rows. Phone and IP are stored only as HMACs. Never an OTP or an MPIN.

No row is written while OTP_MODE=off, so off keeps today's behaviour and needs no pepper.
The caller commits.
"""
from sqlalchemy import or_, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import settings
from app.core.auth_hmac import hmac_sha256_hex
from app.models.auth_event import AuthEvent


def add_event(
    db: AsyncSession, event: str, *, phone: str | None = None, ip: str | None = None, **columns
) -> None:
    if settings.OTP_MODE == "off":
        return
    pepper = settings.AUTH_EVENT_PEPPER
    db.add(AuthEvent(
        event=event,
        phone_hash=hmac_sha256_hex(pepper, phone) if phone else None,
        ip_hash=hmac_sha256_hex(pepper, ip) if ip else None,
        **columns,
    ))


_STATUS_ORDER = ("sent", "delivered", "read", "failed")


async def record_delivery(db: AsyncSession, wamid: str, status: str, error_code: int | None) -> None:
    """Move the otp_requested row forward. A late, earlier status changes nothing."""
    if settings.OTP_MODE == "off" or status not in _STATUS_ORDER:
        return
    earlier = _STATUS_ORDER[: _STATUS_ORDER.index(status)]
    await db.execute(
        update(AuthEvent)
        .where(
            AuthEvent.wamid == wamid,
            AuthEvent.event == "otp_requested",
            or_(AuthEvent.status.is_(None), AuthEvent.status.in_(earlier)),
        )
        .values(status=status, error_code=None if error_code is None else str(error_code))
    )
    await db.commit()
