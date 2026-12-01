"""WhatsApp webhook: verify handshake, raw-body signature, and status recording."""
import hashlib
import hmac
import json
import logging
from pathlib import Path

import pytest

from app.config import settings
from app.core.whatsapp_webhook import parse_delivery_updates, signature_matches
from app.api.v1.endpoints.webhooks import MAX_WEBHOOK_BYTES, get_delivery_hook
from app.main import app

SECRET = "test-app-secret"
VERIFY = "test-verify-token"
PATH = "/api/v1/webhooks/whatsapp"
RECIPIENT = "919800001111"


def _sign(body: bytes, secret: str = SECRET) -> str:
    digest = hmac.new(secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
    return f"sha256={digest}"


class ListHook:
    def __init__(self):
        self.updates = []

    def record(self, update) -> None:
        self.updates.append(update)


@pytest.fixture
def webhook_settings(monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_APP_SECRET", SECRET)
    monkeypatch.setattr(settings, "WHATSAPP_VERIFY_TOKEN", VERIFY)


@pytest.fixture
def hook(client):
    collector = ListHook()
    app.dependency_overrides[get_delivery_hook] = lambda: collector
    yield collector


def _status_body(status="delivered", wamid="wamid.ABC", error=None):
    item = {
        "id": wamid,
        "status": status,
        "timestamp": "1710000000",
        "recipient_id": RECIPIENT,
    }
    if error is not None:
        item["errors"] = [error]
    return json.dumps(
        {
            "object": "whatsapp_business_account",
            "entry": [
                {
                    "changes": [
                        {"field": "messages", "value": {"statuses": [item]}},
                    ]
                }
            ],
        }
    ).encode()


@pytest.mark.asyncio
async def test_verify_handshake_returns_challenge(client, webhook_settings):
    response = await client.get(
        PATH,
        params={
            "hub.mode": "subscribe",
            "hub.verify_token": VERIFY,
            "hub.challenge": "challenge-8841",
        },
    )
    assert response.status_code == 200
    assert response.text == "challenge-8841"
    assert response.headers["content-type"].startswith("text/plain")
    assert VERIFY not in response.text


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "params",
    [
        {"hub.mode": "subscribe", "hub.verify_token": "nope", "hub.challenge": "challenge-8841"},
        {"hub.mode": "unsubscribe", "hub.verify_token": VERIFY, "hub.challenge": "challenge-8841"},
        {"hub.mode": "subscribe", "hub.verify_token": VERIFY, "hub.challenge": ""},
        {"hub.mode": "subscribe", "hub.verify_token": "", "hub.challenge": "challenge-8841"},
    ],
)
async def test_verify_handshake_rejects(client, webhook_settings, params):
    response = await client.get(PATH, params=params)
    assert response.status_code == 403
    assert response.json()["detail"] == "verification failed"
    assert VERIFY not in response.text
    assert "challenge-8841" not in response.text


@pytest.mark.asyncio
async def test_verify_rejects_when_token_unset(client, monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_VERIFY_TOKEN", "")
    response = await client.get(
        PATH,
        params={"hub.mode": "subscribe", "hub.verify_token": "", "hub.challenge": "challenge-8841"},
    )
    assert response.status_code == 403


@pytest.mark.asyncio
async def test_post_accepts_valid_signature(client, webhook_settings, hook):
    body = _status_body()
    response = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": _sign(body)})
    assert response.status_code == 200
    assert response.json() == {"received": 1}
    assert len(hook.updates) == 1
    update = hook.updates[0]
    assert update.wamid == "wamid.ABC"
    assert update.status == "delivered"
    assert update.recipient_id == RECIPIENT
    assert update.error_code is None


@pytest.mark.asyncio
async def test_post_rejects_missing_and_invalid_signatures(client, webhook_settings, hook):
    body = _status_body()
    missing = await client.post(PATH, content=body)
    invalid = await client.post(
        PATH,
        content=body,
        headers={"X-Hub-Signature-256": _sign(body, secret="other-secret")},
    )
    tampered = await client.post(
        PATH,
        content=body + b" ",
        headers={"X-Hub-Signature-256": _sign(body)},
    )
    assert missing.status_code == invalid.status_code == tampered.status_code == 401
    assert missing.json() == invalid.json() == {"detail": "invalid signature"}
    assert hook.updates == []
    assert SECRET not in missing.text


@pytest.mark.asyncio
async def test_invalid_signature_wins_over_bad_json(client, webhook_settings, hook):
    body = b"not-json"
    response = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": "sha256=00"})
    assert response.status_code == 401
    assert hook.updates == []


@pytest.mark.asyncio
async def test_valid_signature_bad_json_is_400(client, webhook_settings, hook):
    body = b"not-json"
    response = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": _sign(body)})
    assert response.status_code == 400
    assert hook.updates == []


@pytest.mark.asyncio
async def test_rejects_when_app_secret_unset(client, monkeypatch, hook):
    monkeypatch.setattr(settings, "WHATSAPP_APP_SECRET", "")
    body = _status_body()
    response = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": _sign(body)})
    assert response.status_code == 401
    assert hook.updates == []


@pytest.mark.asyncio
async def test_duplicate_status_is_idempotent_and_later_status_is_kept(client, webhook_settings, hook):
    delivered = _status_body(status="delivered", wamid="wamid.SAME")
    first = await client.post(PATH, content=delivered, headers={"X-Hub-Signature-256": _sign(delivered)})
    second = await client.post(PATH, content=delivered, headers={"X-Hub-Signature-256": _sign(delivered)})
    read = _status_body(status="read", wamid="wamid.SAME")
    third = await client.post(PATH, content=read, headers={"X-Hub-Signature-256": _sign(read)})
    assert first.json() == {"received": 1}
    assert second.json() == {"received": 0}
    assert third.json() == {"received": 1}
    assert [(item.wamid, item.status) for item in hook.updates] == [
        ("wamid.SAME", "delivered"),
        ("wamid.SAME", "read"),
    ]


@pytest.mark.asyncio
async def test_concurrent_duplicate_delivery_runs_the_hook_once(client, webhook_settings):
    import asyncio

    class CountingHook:
        def __init__(self):
            self.calls = 0

        def record(self, update) -> None:
            self.calls += 1

    counter = CountingHook()
    app.dependency_overrides[get_delivery_hook] = lambda: counter
    body = _status_body(status="sent", wamid="wamid.RACE")
    headers = {"X-Hub-Signature-256": _sign(body)}
    first, second = await asyncio.gather(
        client.post(PATH, content=body, headers=headers),
        client.post(PATH, content=body, headers=headers),
    )
    assert sorted(response.json()["received"] for response in (first, second)) == [0, 1]
    assert counter.calls == 1


@pytest.mark.asyncio
async def test_out_of_order_statuses_are_both_kept(client, webhook_settings, hook):
    read = _status_body(status="read", wamid="wamid.ORDER")
    delivered = _status_body(status="delivered", wamid="wamid.ORDER")
    first = await client.post(PATH, content=read, headers={"X-Hub-Signature-256": _sign(read)})
    second = await client.post(PATH, content=delivered, headers={"X-Hub-Signature-256": _sign(delivered)})
    again = await client.post(PATH, content=read, headers={"X-Hub-Signature-256": _sign(read)})
    assert first.json() == {"received": 1}
    assert second.json() == {"received": 1}
    assert again.json() == {"received": 0}
    assert [(item.wamid, item.status) for item in hook.updates] == [
        ("wamid.ORDER", "read"),
        ("wamid.ORDER", "delivered"),
    ]


@pytest.mark.asyncio
async def test_failed_status_maps_error_codes(client, webhook_settings, hook):
    body = _status_body(
        status="failed",
        wamid="wamid.FAIL",
        error={"code": 131026, "title": "Message undeliverable"},
    )
    response = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": _sign(body)})
    assert response.status_code == 200
    update = hook.updates[0]
    assert update.status == "failed"
    assert update.error_code == 131026
    assert update.error_kind == "undeliverable"
    assert update.error_title == "Message undeliverable"

    limited = _status_body(
        status="failed",
        wamid="wamid.LIMIT",
        error={"code": 131056, "title": "Pair rate limit hit"},
    )
    await client.post(PATH, content=limited, headers={"X-Hub-Signature-256": _sign(limited)})
    assert hook.updates[1].error_kind == "rate_limited"
    assert hook.updates[1].error_code == 131056


@pytest.mark.asyncio
async def test_inbound_message_without_status_is_acked(client, webhook_settings, hook):
    body = json.dumps(
        {
            "entry": [
                {
                    "changes": [
                        {
                            "value": {
                                "messages": [{"from": RECIPIENT, "id": "wamid.IN", "text": {"body": "hello"}}]
                            }
                        }
                    ]
                }
            ]
        }
    ).encode()
    response = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": _sign(body)})
    assert response.status_code == 200
    assert response.json() == {"received": 0}
    assert hook.updates == []
    assert RECIPIENT not in response.text


@pytest.mark.asyncio
async def test_default_hook_logs_status_without_phone_or_secret(client, webhook_settings, caplog):
    app.dependency_overrides.pop(get_delivery_hook, None)
    # Alembic's fileConfig disables loggers that already exist when the migration tests run.
    log = logging.getLogger("app.core.whatsapp_webhook")
    log.disabled = False
    log.propagate = True
    body = _status_body(status="sent", wamid="wamid.LOG")
    with caplog.at_level(logging.INFO, logger="app.core.whatsapp_webhook"):
        response = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": _sign(body)})
    assert response.status_code == 200
    assert "wamid.LOG" in caplog.text
    assert "sent" in caplog.text
    assert RECIPIENT not in caplog.text
    assert SECRET not in caplog.text


def test_parser_skips_unknown_status_and_keeps_known_ones():
    payload = {
        "entry": [
            {
                "changes": [
                    {
                        "value": {
                            "statuses": [
                                {"id": "wamid.1", "status": "sent"},
                                {"id": "wamid.2", "status": "played"},
                                {"status": "delivered"},
                                {"id": "wamid.3", "status": "read", "recipient_id": "1"},
                            ]
                        }
                    }
                ]
            }
        ]
    }
    updates = parse_delivery_updates(payload)
    assert [(item.wamid, item.status) for item in updates] == [
        ("wamid.1", "sent"),
        ("wamid.3", "read"),
    ]


@pytest.mark.asyncio
async def test_out_of_order_read_before_delivered_is_kept(client, webhook_settings, hook):
    read = _status_body(status="read", wamid="wamid.OOO")
    delivered = _status_body(status="delivered", wamid="wamid.OOO")
    first = await client.post(PATH, content=read, headers={"X-Hub-Signature-256": _sign(read)})
    second = await client.post(PATH, content=delivered, headers={"X-Hub-Signature-256": _sign(delivered)})
    assert first.json() == {"received": 1}
    assert second.json() == {"received": 1}
    assert [(item.wamid, item.status) for item in hook.updates] == [
        ("wamid.OOO", "read"),
        ("wamid.OOO", "delivered"),
    ]


@pytest.mark.asyncio
@pytest.mark.parametrize("prefix", ["sha1=", "SHA256=", ""])
async def test_wrong_signature_prefix_is_401(client, webhook_settings, hook, prefix):
    body = _status_body()
    digest = hmac.new(SECRET.encode(), body, hashlib.sha256).hexdigest()
    header = digest if prefix == "" else prefix + digest
    response = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": header})
    assert response.status_code == 401
    assert hook.updates == []


@pytest.mark.asyncio
async def test_stripped_secret_and_verify_token_still_match(client, monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_APP_SECRET", f"  {SECRET}\n")
    monkeypatch.setattr(settings, "WHATSAPP_VERIFY_TOKEN", f"\n{VERIFY}  ")
    handshake = await client.get(
        PATH,
        params={"hub.mode": "subscribe", "hub.verify_token": VERIFY, "hub.challenge": "challenge-8841"},
    )
    assert handshake.status_code == 200
    assert handshake.text == "challenge-8841"
    body = _status_body(status="sent", wamid="wamid.STRIP")
    response = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": _sign(body)})
    assert response.status_code == 200


def test_compare_digest_error_is_a_failed_signature(monkeypatch):
    def boom(left, right):
        raise ValueError("lengths must match")

    monkeypatch.setattr("app.core.whatsapp_webhook.hmac.compare_digest", boom)
    assert signature_matches(b"{}", "sha256=" + ("ab" * 32), SECRET) is False


@pytest.mark.asyncio
async def test_compare_digest_error_is_401(client, webhook_settings, hook, monkeypatch):
    def boom(left, right):
        raise ValueError("lengths must match")

    monkeypatch.setattr("app.core.whatsapp_webhook.hmac.compare_digest", boom)
    body = _status_body()
    response = await client.post(
        PATH,
        content=body,
        headers={"X-Hub-Signature-256": "sha256=" + ("ab" * 32)},
    )
    assert response.status_code == 401
    assert hook.updates == []


async def _raw_post(headers: list[tuple[bytes, bytes]], body: bytes) -> int:
    status = None
    sent = False

    async def receive():
        nonlocal sent
        if not sent:
            sent = True
            return {"type": "http.request", "body": body, "more_body": False}
        return {"type": "http.disconnect"}

    async def send(message):
        nonlocal status
        if message["type"] == "http.response.start":
            status = message["status"]

    scope = {
        "type": "http",
        "asgi": {"spec_version": "2.3", "version": "3.0"},
        "http_version": "1.1",
        "method": "POST",
        "scheme": "http",
        "path": PATH,
        "raw_path": PATH.encode(),
        "query_string": b"",
        "headers": headers,
        "client": ("127.0.0.1", 12345),
        "server": ("testserver", 80),
    }
    await app(scope, receive, send)
    return status


@pytest.mark.asyncio
async def test_missing_content_length_is_413():
    status = await _raw_post([(b"x-hub-signature-256", b"sha256=abc")], b"{}")
    assert status == 413


@pytest.mark.asyncio
async def test_oversize_content_length_is_413_before_the_body_is_buffered():
    status = await _raw_post(
        [(b"content-length", str(MAX_WEBHOOK_BYTES + 1).encode())],
        b"{}",
    )
    assert status == 413


@pytest.mark.asyncio
async def test_lying_small_content_length_cannot_exceed_the_cap():
    status = await _raw_post(
        [(b"content-length", b"10")],
        b"x" * (MAX_WEBHOOK_BYTES + 1),
    )
    assert status == 413


@pytest.mark.asyncio
async def test_body_at_the_cap_is_not_413(webhook_settings):
    body = b"x" * MAX_WEBHOOK_BYTES
    status = await _raw_post(
        [
            (b"content-length", str(MAX_WEBHOOK_BYTES).encode()),
            (b"x-hub-signature-256", _sign(body).encode()),
        ],
        body,
    )
    assert status == 400


def test_caddy_caps_only_the_webhook_path():
    text = Path("deploy/Caddyfile.mandi-api").read_text()
    assert "@webhooks path /api/v1/webhooks/*" in text
    assert "request_body @webhooks" in text
    assert "max_size 256KB" in text
    assert "@not_webhooks not path /api/v1/webhooks/*" in text
    assert "request_body @not_webhooks" in text
    assert "max_size 10MB" in text
    assert "\n    request_body {\n" not in text


@pytest.mark.asyncio
async def test_dedupe_row_is_committed_before_the_hook(client, db_sessionmaker, webhook_settings):
    from sqlalchemy import select
    from app.models.whatsapp_webhook_dedupe import WhatsAppWebhookDedupe

    class BoomHook:
        def __init__(self):
            self.calls = 0

        def record(self, update) -> None:
            self.calls += 1
            raise RuntimeError("side effect failed")

    boom = BoomHook()
    app.dependency_overrides[get_delivery_hook] = lambda: boom
    body = _status_body(status="sent", wamid="wamid.BEFORE")
    with pytest.raises(RuntimeError, match="side effect failed"):
        await client.post(PATH, content=body, headers={"X-Hub-Signature-256": _sign(body)})
    assert boom.calls == 1
    async with db_sessionmaker() as session:
        row = (await session.execute(
            select(WhatsAppWebhookDedupe).where(WhatsAppWebhookDedupe.wamid == "wamid.BEFORE")
        )).scalar_one()
        assert row.status == "sent"
    quiet = ListHook()
    app.dependency_overrides[get_delivery_hook] = lambda: quiet
    again = await client.post(PATH, content=body, headers={"X-Hub-Signature-256": _sign(body)})
    assert again.status_code == 200 and again.json() == {"received": 0}
    assert quiet.updates == []
