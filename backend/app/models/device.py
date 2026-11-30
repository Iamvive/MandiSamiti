import time
import uuid
from sqlalchemy import BigInteger, Column, ForeignKey, Integer, String, UniqueConstraint
from app.database import Base


class Device(Base):
    """A phone or tablet that has signed in for one user.

    Known device (MPIN only) when trusted_at is set, revoked_at is null,
    otp_required_at is null, and last_login_at is within DEVICE_TRUST_DAYS.
    An expired refresh is not a new token: the client calls login.
    forgot-MPIN, legacy reset, and logout-everywhere clear trusted_at on every device.
    Refresh reuse clears trusted_at on that device and sets otp_required_at.
    Five wrong MPINs (mpin_fail_count) set otp_required_at.
    Slice S4 writes these rows. S1 only creates the table.
    """

    __tablename__ = "devices"
    __table_args__ = (
        UniqueConstraint("user_id", "device_id", name="uq_devices_user_device"),
    )

    id = Column(String, primary_key=True, default=lambda: str(uuid.uuid4()))
    user_id = Column(String, ForeignKey("users.id"), nullable=False, index=True)
    device_id = Column(String(64), nullable=False)
    created_at = Column(BigInteger, nullable=False, default=lambda: int(time.time() * 1000))
    last_seen_at = Column(BigInteger, nullable=True)
    # Last successful login (signup, MPIN, OTP+MPIN, or a completed reset). Null means never.
    last_login_at = Column(BigInteger, nullable=True)
    # Wrong MPINs on this device since the last success. At DEVICE_MPIN_FAILS_BEFORE_OTP, set otp_required_at.
    mpin_fail_count = Column(Integer, nullable=False, default=0, server_default="0")
    trusted_at = Column(BigInteger, nullable=True)
    otp_required_at = Column(BigInteger, nullable=True)
    revoked_at = Column(BigInteger, nullable=True)
    revoked_reason = Column(String(32), nullable=True)
    app_version = Column(String(32), nullable=True)
