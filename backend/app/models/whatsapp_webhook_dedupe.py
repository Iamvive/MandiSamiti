import time
import uuid
from sqlalchemy import BigInteger, Column, String, UniqueConstraint
from app.database import Base


class WhatsAppWebhookDedupe(Base):
    """One committed row per WhatsApp delivery status, before any side effect."""

    __tablename__ = "whatsapp_webhook_dedupe"
    __table_args__ = (
        UniqueConstraint("wamid", "status", name="uq_whatsapp_webhook_dedupe_wamid_status"),
    )

    id = Column(String, primary_key=True, default=lambda: str(uuid.uuid4()))
    wamid = Column(String, nullable=False)
    status = Column(String(32), nullable=False)
    created_at = Column(BigInteger, nullable=False, index=True, default=lambda: int(time.time() * 1000))
