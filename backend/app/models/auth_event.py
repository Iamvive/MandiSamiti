import time
import uuid
from sqlalchemy import BigInteger, Column, ForeignKey, String
from app.database import Base


class AuthEvent(Base):
    """Audit row for OTP and session events.

    phone_hash and ip_hash are HMAC-SHA256 hex digests keyed with AUTH_EVENT_PEPPER.
    They are never a plain SHA-256 of the phone or the IP.
    This table never stores a phone number, an IP address, an OTP, or an MPIN.
    Rows are kept for AUTH_EVENT_RETENTION_DAYS (180). The purge job is a later slice.
    """

    __tablename__ = "auth_events"

    id = Column(String, primary_key=True, default=lambda: str(uuid.uuid4()))
    user_id = Column(String, ForeignKey("users.id"), nullable=True, index=True)
    phone_hash = Column(String(64), nullable=True, index=True)
    event = Column(String(32), nullable=False)
    purpose = Column(String(32), nullable=True)
    channel = Column(String(16), nullable=True)
    wamid = Column(String, nullable=True)
    status = Column(String(32), nullable=True)
    error_code = Column(String(64), nullable=True)
    ip_hash = Column(String(64), nullable=True)
    device_id = Column(String(64), nullable=True)
    app_version = Column(String(32), nullable=True)
    created_at = Column(
        BigInteger,
        nullable=False,
        index=True,
        default=lambda: int(time.time() * 1000),
    )
