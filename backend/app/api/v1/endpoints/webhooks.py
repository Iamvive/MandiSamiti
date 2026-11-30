"""Meta WhatsApp webhook.

GET answers the verify handshake. POST checks X-Hub-Signature-256 over the raw
body, then records sent, delivered, read, and failed. Nothing here touches
login, tokens, or MPIN, and nothing is written to the database.
"""
import json

from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import PlainTextResponse

from app.config import settings
from app.core.whatsapp_webhook import (
    DeliveryDeduper,
    DeliveryHook,
    LoggingDeliveryHook,
    parse_delivery_updates,
    signature_matches,
    tokens_match,
)

router = APIRouter()

# Same ceiling as the Caddy limit on /api/v1/webhooks/* (`max_size 256KB`, decimal kilobytes).
MAX_WEBHOOK_BYTES = 256_000

_deduper = DeliveryDeduper()
_hook: DeliveryHook = LoggingDeliveryHook()


def get_deduper() -> DeliveryDeduper:
    return _deduper


def get_delivery_hook() -> DeliveryHook:
    return _hook


@router.get("/whatsapp")
async def verify_whatsapp(
    hub_mode: str = Query(default="", alias="hub.mode"),
    hub_verify_token: str = Query(default="", alias="hub.verify_token"),
    hub_challenge: str = Query(default="", alias="hub.challenge"),
):
    if hub_mode != "subscribe" or not hub_challenge or not tokens_match(
        hub_verify_token, settings.WHATSAPP_VERIFY_TOKEN
    ):
        raise HTTPException(status_code=403, detail="verification failed")
    return PlainTextResponse(hub_challenge)


def _declared_length(header: str | None) -> int:
    if header is None or not header.strip():
        raise HTTPException(status_code=413, detail="payload too large")
    try:
        length = int(header)
    except ValueError:
        raise HTTPException(status_code=413, detail="payload too large")
    if length < 0 or length > MAX_WEBHOOK_BYTES:
        raise HTTPException(status_code=413, detail="payload too large")
    return length


async def read_webhook_body(request: Request) -> bytes:
    """Reject a missing or oversized body before buffering it.

    Content-Length is checked first. The stream is still capped, so a header
    that under-reports the body cannot make us buffer more than the limit.
    """
    _declared_length(request.headers.get("content-length"))
    chunks: list[bytes] = []
    total = 0
    async for chunk in request.stream():
        if total + len(chunk) > MAX_WEBHOOK_BYTES:
            raise HTTPException(status_code=413, detail="payload too large")
        total += len(chunk)
        chunks.append(chunk)
    return b"".join(chunks)


@router.post("/whatsapp")
async def whatsapp_statuses(
    request: Request,
    hook: DeliveryHook = Depends(get_delivery_hook),
    deduper: DeliveryDeduper = Depends(get_deduper),
):
    body = await read_webhook_body(request)
    header = request.headers.get("x-hub-signature-256")
    if not signature_matches(body, header, settings.WHATSAPP_APP_SECRET):
        raise HTTPException(status_code=401, detail="invalid signature")
    try:
        payload = json.loads(body)
    except json.JSONDecodeError:
        raise HTTPException(status_code=400, detail="invalid json")
    received = 0
    for update in parse_delivery_updates(payload):
        if not deduper.first_time(update.wamid, update.status):
            continue
        # TODO(S1): persist (wamid, status) before any side effects.
        hook.record(update)
        received += 1
    return {"received": received}
