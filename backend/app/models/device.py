import time
import uuid
from sqlalchemy import BigInteger, Column, ForeignKey, String, UniqueConstraint
from app.database import Base


class Device(Base):
    """A phone or tablet that has signed in for one user.

    Known device (MPIN only): trusted_at is set, revoked_at is null, otp_required_at is null.
    That stays true after the 90-day refresh expires.
    Refresh-token reuse sets otp_required_at. The next login on that device needs OTP and MPIN.
    forgot-MPIN revokes every other device. logout-everywhere revokes every device.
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
    trusted_at = Column(BigInteger, nullable=True)
    otp_required_at = Column(BigInteger, nullable=True)
    revoked_at = Column(BigInteger, nullable=True)
    revoked_reason = Column(String(32), nullable=True)
    app_version = Column(String(32), nullable=True)
