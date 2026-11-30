import time
from sqlalchemy import Column, String, BigInteger, ForeignKey
from app.database import Base


class RefreshToken(Base):
    __tablename__ = "refresh_tokens"

    jti = Column(String, primary_key=True)
    user_id = Column(String, ForeignKey("users.id"), nullable=False, index=True)
    expires_at = Column(BigInteger, nullable=False)  # ms
    revoked_at = Column(BigInteger, nullable=True)   # ms
    created_at = Column(BigInteger, default=lambda: int(time.time() * 1000))
    # Null on tokens issued before 0004_auth_otp.
    device_id = Column(String(64), nullable=True, index=True)
    # Tokens from one login share a family. Reuse revokes the whole family. Null means a family of one.
    family_id = Column(String, nullable=True, index=True)
    last_used_at = Column(BigInteger, nullable=True)  # ms
    # rotated, logout, reuse, forgot_mpin, legacy_reset, logout_everywhere.
    # forgot_mpin, legacy_reset, and logout_everywhere revoke every token for the user.
    revoked_reason = Column(String(32), nullable=True)
