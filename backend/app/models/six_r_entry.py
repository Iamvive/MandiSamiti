import time
from sqlalchemy import Column, String, BigInteger, Integer, ForeignKey
from app.database import Base


def _now_ms() -> int:
    return int(time.time() * 1000)


class SixREntry(Base):
    __tablename__ = "six_r_entries"

    id = Column(String, primary_key=True)  # "<buy_entry_id>:<lot_id>"
    shop_id = Column(String, ForeignKey("shop_profiles.id"), nullable=False, index=True)
    buy_entry_id = Column(String, nullable=False, default="")
    lot_id = Column(String, nullable=False, default="")
    farmer_id = Column(String, nullable=False, default="")
    status = Column(String(10), nullable=False, default="DRAFT")
    trade_mandi = Column(String, nullable=False, default="")
    seller_details = Column(String, nullable=False, default="")
    seller_mobile = Column(String, nullable=False, default="")
    district = Column(String, nullable=False, default="")
    crop_name = Column(String, nullable=False, default="")
    crop_code = Column(String, nullable=False, default="")
    variety_code = Column(String, nullable=False, default="")
    variety_name = Column(String, nullable=False, default="")
    grade_code = Column(String, nullable=False, default="")
    weight_grams = Column(BigInteger, nullable=False, default=0)
    rate_paisa_per_quintal = Column(BigInteger, nullable=False, default=0)
    mandi_fee_paisa = Column(BigInteger, nullable=False, default=0)
    cess_paisa = Column(BigInteger, nullable=False, default=0)
    serial_number = Column(String, nullable=True)
    other_serials = Column(String, nullable=False, default="", server_default="")  # comma separated
    sent_at = Column(BigInteger, nullable=True)
    issued_at = Column(BigInteger, nullable=True)
    revision = Column(Integer, default=1)
    is_deleted = Column(Integer, default=0)
    sync_version = Column(Integer, default=1)
    server_seq = Column(BigInteger, nullable=False, default=0, server_default="0", index=True)
    created_at = Column(BigInteger, default=_now_ms, index=True)
    updated_at = Column(BigInteger, default=_now_ms, onupdate=_now_ms)
