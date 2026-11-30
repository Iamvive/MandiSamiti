"""Parse WhatsApp delivery statuses and check the Meta webhook signature.

No table is written here. Slice S1 owns the auth-event model. A hook records
each new (wamid, status) pair; the default hook logs it. The OTP and the app
secret are never logged, and neither is the recipient phone.
"""
import hashlib
import hmac
import logging
from collections import OrderedDict
from dataclasses import dataclass
from typing import Protocol

from app.core.whatsapp_sender import kind_for_meta_code

logger = logging.getLogger(__name__)

KNOWN_STATUSES = frozenset({"sent", "delivered", "read", "failed"})
DEDUPE_LIMIT = 4096


@dataclass(frozen=True)
class DeliveryUpdate:
    wamid: str
    status: str
    recipient_id: str | None = None
    timestamp: str | None = None
    error_code: int | None = None
    error_title: str | None = None

    @property
    def error_kind(self) -> str | None:
        return kind_for_meta_code(self.error_code)


class DeliveryHook(Protocol):
    def record(self, update: DeliveryUpdate) -> None: ...


class LoggingDeliveryHook:
    def record(self, update: DeliveryUpdate) -> None:
        logger.info(
            "whatsapp delivery wamid=%s status=%s error_code=%s error_kind=%s",
            update.wamid,
            update.status,
            update.error_code if update.error_code is not None else "-",
            update.error_kind or "-",
        )


class DeliveryDeduper:
    """First (wamid, status) wins. A later status for the same wamid still records.

    Memory is capped. A restart forgets the set. Durable idempotency waits on the
    auth-event table.
    """

    def __init__(self, max_keys: int = DEDUPE_LIMIT) -> None:
        self._seen: OrderedDict[tuple[str, str], None] = OrderedDict()
        self.max_keys = max_keys

    def first_time(self, wamid: str, status: str) -> bool:
        key = (wamid, status)
        if key in self._seen:
            self._seen.move_to_end(key)
            return False
        self._seen[key] = None
        while len(self._seen) > self.max_keys:
            self._seen.popitem(last=False)
        return True


def signature_matches(body: bytes, header: str | None, secret: str) -> bool:
    """HMAC-SHA256 of the raw body, compared in constant time.

    An empty secret rejects every call, including a missing signature.
    """
    if not header or not secret:
        return False
    scheme, _, presented = header.strip().partition("=")
    if scheme.lower() != "sha256" or not presented.strip():
        return False
    expected = hmac.new(secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
    return hmac.compare_digest(presented.strip().lower(), expected)


def tokens_match(provided: str, expected: str) -> bool:
    if not provided or not expected:
        return False
    return hmac.compare_digest(provided.encode("utf-8"), expected.encode("utf-8"))


def _as_int(value: object) -> int | None:
    if isinstance(value, bool):
        return None
    if isinstance(value, int):
        return value
    if isinstance(value, str) and value.isdigit():
        return int(value)
    return None


def _one_status(status: object) -> DeliveryUpdate | None:
    if not isinstance(status, dict):
        return None
    name = status.get("status")
    wamid = status.get("id")
    if not isinstance(name, str) or name not in KNOWN_STATUSES:
        return None
    if not isinstance(wamid, str) or not wamid:
        return None
    error_code = None
    error_title = None
    errors = status.get("errors")
    if isinstance(errors, list) and errors and isinstance(errors[0], dict):
        error_code = _as_int(errors[0].get("code"))
        title = errors[0].get("title")
        if isinstance(title, str):
            error_title = title
    recipient = status.get("recipient_id")
    timestamp = status.get("timestamp")
    return DeliveryUpdate(
        wamid=wamid,
        status=name,
        recipient_id=str(recipient) if recipient is not None else None,
        timestamp=str(timestamp) if timestamp is not None else None,
        error_code=error_code,
        error_title=error_title,
    )


def parse_delivery_updates(payload: object) -> list[DeliveryUpdate]:
    if not isinstance(payload, dict):
        return []
    entries = payload.get("entry")
    if not isinstance(entries, list):
        return []
    updates: list[DeliveryUpdate] = []
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        changes = entry.get("changes")
        if not isinstance(changes, list):
            continue
        for change in changes:
            if not isinstance(change, dict):
                continue
            value = change.get("value")
            if not isinstance(value, dict):
                continue
            statuses = value.get("statuses")
            if not isinstance(statuses, list):
                continue
            for status in statuses:
                update = _one_status(status)
                if update is not None:
                    updates.append(update)
    return updates
