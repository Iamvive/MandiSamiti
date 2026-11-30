"""WhatsApp OTP sender: payload shape, error mapping, and env selection.

The code under test must not contain a static OTP. These tests pass a code in,
and assert it never shows up in logs.
"""
import json
import logging
from pathlib import Path

import httpx
import pytest

from app.config import Settings, settings
from app.core.whatsapp_sender import (
    FakeWhatsAppSender,
    WhatsAppCloudSender,
    WhatsAppSendError,
    to_meta_recipient,
    whatsapp_sender_from_settings,
)

def _enable_sender_logs() -> None:
    # Alembic's fileConfig disables loggers created before the migration tests run.
    log = logging.getLogger("app.core.whatsapp_sender")
    log.disabled = False
    log.propagate = True
    log.setLevel(logging.DEBUG)


SAMPLE_CODE = "905173"
TOKEN = "test-token-do-not-log"
PHONE_NUMBER_ID = "100000000000001"
TEMPLATE = "mandi_login_code"
LANG = "en_US"


def _sender(handler, **overrides) -> WhatsAppCloudSender:
    transport = httpx.MockTransport(handler)
    client = httpx.AsyncClient(transport=transport)
    fields = dict(
        token=TOKEN,
        phone_number_id=PHONE_NUMBER_ID,
        template_name=TEMPLATE,
        template_lang=LANG,
        graph_version="v22.0",
        client=client,
    )
    fields.update(overrides)
    return WhatsAppCloudSender(**fields)


@pytest.fixture
def dev_settings(monkeypatch):
    monkeypatch.setattr(settings, "APP_ENV", "dev")
    monkeypatch.setattr(settings, "WHATSAPP_SENDER", "fake")
    monkeypatch.setattr(settings, "WHATSAPP_TOKEN", "")
    monkeypatch.setattr(settings, "WHATSAPP_PHONE_NUMBER_ID", "")
    monkeypatch.setattr(settings, "WHATSAPP_TEMPLATE_NAME", "")
    monkeypatch.setattr(settings, "WHATSAPP_TEMPLATE_LANG", "")
    monkeypatch.setattr(settings, "WHATSAPP_GRAPH_VERSION", "v22.0")


def test_settings_defaults_have_no_secrets(monkeypatch):
    for name in (
        "WHATSAPP_SENDER",
        "WHATSAPP_TOKEN",
        "WHATSAPP_PHONE_NUMBER_ID",
        "WHATSAPP_APP_SECRET",
        "WHATSAPP_VERIFY_TOKEN",
        "WHATSAPP_TEMPLATE_NAME",
        "WHATSAPP_TEMPLATE_LANG",
        "WHATSAPP_GRAPH_VERSION",
    ):
        monkeypatch.delenv(name, raising=False)
    fresh = Settings(_env_file=None)
    assert fresh.WHATSAPP_SENDER == ""
    assert fresh.WHATSAPP_TOKEN == ""
    assert fresh.WHATSAPP_PHONE_NUMBER_ID == ""
    assert fresh.WHATSAPP_APP_SECRET == ""
    assert fresh.WHATSAPP_VERIFY_TOKEN == ""
    assert fresh.WHATSAPP_TEMPLATE_NAME == ""
    assert fresh.WHATSAPP_TEMPLATE_LANG == ""
    assert fresh.WHATSAPP_GRAPH_VERSION == "v22.0"


def test_sender_module_has_no_static_otp():
    import app.core.whatsapp_sender as mod

    text = Path(mod.__file__).read_text()
    assert "123456" not in text
    assert "OTP_STATIC" not in text
    assert TOKEN not in text


def test_indian_mobile_gets_country_code():
    assert to_meta_recipient("9876543210") == "919876543210"
    assert to_meta_recipient("+91 98765-43210") == "919876543210"
    assert to_meta_recipient("09876543210") == "919876543210"
    assert to_meta_recipient("919876543210") == "919876543210"


@pytest.mark.parametrize("phone", ["5123456789", "123", "", "+1 415 555 0199", "9198765432101"])
def test_recipient_must_be_indian_mobile(phone):
    with pytest.raises(WhatsAppSendError) as exc:
        to_meta_recipient(phone)
    assert exc.value.kind == "invalid_phone"


@pytest.mark.asyncio
async def test_authentication_template_payload(caplog):
    seen = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json={"messages": [{"id": "wamid.SENT"}]})

    sender = _sender(handler)
    _enable_sender_logs()
    with caplog.at_level(logging.DEBUG):
        result = await sender.send("9876543210", SAMPLE_CODE)
    await sender.aclose()

    assert result.wamid == "wamid.SENT"
    assert len(seen) == 1
    request = seen[0]
    assert request.method == "POST"
    assert request.url.path == f"/v22.0/{PHONE_NUMBER_ID}/messages"
    assert request.headers["authorization"] == f"Bearer {TOKEN}"
    body = json.loads(request.content)
    assert body["messaging_product"] == "whatsapp"
    assert body["recipient_type"] == "individual"
    assert body["to"] == "919876543210"
    assert body["type"] == "template"
    assert body["template"]["name"] == TEMPLATE
    assert body["template"]["language"] == {"code": LANG}
    assert body["template"]["components"] == [
        {"type": "body", "parameters": [{"type": "text", "text": SAMPLE_CODE}]},
        {
            "type": "button",
            "sub_type": "url",
            "index": "0",
            "parameters": [{"type": "text", "text": SAMPLE_CODE}],
        },
    ]
    assert "wamid.SENT" in caplog.text
    assert SAMPLE_CODE not in caplog.text
    assert TOKEN not in caplog.text


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("status", "meta_code", "kind"),
    [
        (400, 131026, "undeliverable"),
        (400, 131056, "rate_limited"),
        (400, 190, "client_error"),
        (403, None, "client_error"),
        (500, None, "server_error"),
        (503, 131026, "undeliverable"),
    ],
)
async def test_http_errors_map_and_are_not_retried(status, meta_code, kind, caplog):
    calls = {"n": 0}

    def handler(request: httpx.Request) -> httpx.Response:
        calls["n"] += 1
        payload = {"error": {"message": "ignored", "code": meta_code}} if meta_code else {"error": {}}
        return httpx.Response(status, json=payload)

    sender = _sender(handler)
    _enable_sender_logs()
    with caplog.at_level(logging.DEBUG):
        with pytest.raises(WhatsAppSendError) as exc:
            await sender.send("+91 9876543210", SAMPLE_CODE)
    await sender.aclose()

    assert calls["n"] == 1
    assert exc.value.kind == kind
    assert exc.value.http_status == status
    assert exc.value.meta_code == meta_code
    assert "whatsapp send failed" in caplog.text
    assert SAMPLE_CODE not in caplog.text
    assert TOKEN not in caplog.text
    assert SAMPLE_CODE not in str(exc.value)
    assert TOKEN not in str(exc.value)


@pytest.mark.asyncio
async def test_timeout_and_transport_errors(caplog):
    def timeout(request: httpx.Request) -> httpx.Response:
        raise httpx.TimeoutException("timed out")

    sender = _sender(timeout)
    _enable_sender_logs()
    with caplog.at_level(logging.DEBUG):
        with pytest.raises(WhatsAppSendError) as exc:
            await sender.send("9876543210", SAMPLE_CODE)
    await sender.aclose()
    assert exc.value.kind == "timeout"
    assert "must not auto-retry" in str(exc.value)
    assert "whatsapp send timed out" in caplog.text
    assert SAMPLE_CODE not in caplog.text
    assert TOKEN not in caplog.text

    def down(request: httpx.Request) -> httpx.Response:
        raise httpx.ConnectError("down")

    sender = _sender(down)
    with pytest.raises(WhatsAppSendError) as exc:
        await sender.send("9876543210", SAMPLE_CODE)
    await sender.aclose()
    assert exc.value.kind == "transport"


@pytest.mark.asyncio
async def test_success_without_message_id_is_an_error():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"messages": []})

    sender = _sender(handler)
    with pytest.raises(WhatsAppSendError) as exc:
        await sender.send("9876543210", SAMPLE_CODE)
    await sender.aclose()
    assert exc.value.kind == "client_error"


@pytest.mark.asyncio
@pytest.mark.parametrize("mode", ["fake", "console"])
async def test_fake_sender_selected_for_dev(dev_settings, mode, caplog, monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_SENDER", mode)
    sender = whatsapp_sender_from_settings()
    assert isinstance(sender, FakeWhatsAppSender)
    _enable_sender_logs()
    with caplog.at_level(logging.DEBUG):
        result = await sender.send("9876543210", SAMPLE_CODE)
    assert result.wamid.startswith("wamid.fake.")
    assert sender.sent == [("9876543210", SAMPLE_CODE)]
    assert "whatsapp fake sender accepted a message" in caplog.text
    assert SAMPLE_CODE not in caplog.text


@pytest.mark.parametrize("env", ["prod", "production", "staging", "stage"])
def test_fake_sender_refused_when_deployed(dev_settings, env, monkeypatch):
    monkeypatch.setattr(settings, "APP_ENV", env)
    monkeypatch.setattr(settings, "WHATSAPP_SENDER", "console")
    with pytest.raises(WhatsAppSendError) as exc:
        whatsapp_sender_from_settings()
    assert exc.value.kind == "fake_refused"


def test_whatsapp_sender_selected_when_configured(dev_settings, monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_SENDER", "whatsapp")
    monkeypatch.setattr(settings, "WHATSAPP_TOKEN", TOKEN)
    monkeypatch.setattr(settings, "WHATSAPP_PHONE_NUMBER_ID", PHONE_NUMBER_ID)
    monkeypatch.setattr(settings, "WHATSAPP_TEMPLATE_NAME", TEMPLATE)
    monkeypatch.setattr(settings, "WHATSAPP_TEMPLATE_LANG", LANG)
    sender = whatsapp_sender_from_settings()
    assert isinstance(sender, WhatsAppCloudSender)


def test_whatsapp_sender_requires_env(dev_settings, monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_SENDER", "whatsapp")
    monkeypatch.setattr(settings, "WHATSAPP_TOKEN", "")
    with pytest.raises(WhatsAppSendError) as exc:
        whatsapp_sender_from_settings()
    assert exc.value.kind == "not_configured"
    assert "WHATSAPP_TOKEN" in str(exc.value)
    assert TOKEN not in str(exc.value)


@pytest.mark.asyncio
async def test_rejects_bad_phone_and_code_before_http():
    calls = {"n": 0}

    def handler(request: httpx.Request) -> httpx.Response:
        calls["n"] += 1
        return httpx.Response(200, json={"messages": [{"id": "wamid.NO"}]})

    sender = _sender(handler)
    with pytest.raises(WhatsAppSendError) as exc:
        await sender.send("5123456789", SAMPLE_CODE)
    assert exc.value.kind == "invalid_phone"
    for bad_code in ("90517", "9051731", "90517a"):
        with pytest.raises(WhatsAppSendError) as exc:
            await sender.send("9876543210", bad_code)
        assert exc.value.kind == "invalid_code"
    await sender.aclose()
    assert calls["n"] == 0


@pytest.mark.asyncio
async def test_fake_sender_rejects_bad_phone_and_code(dev_settings):
    sender = whatsapp_sender_from_settings()
    with pytest.raises(WhatsAppSendError) as exc:
        await sender.send("5123456789", SAMPLE_CODE)
    assert exc.value.kind == "invalid_phone"
    with pytest.raises(WhatsAppSendError) as exc:
        await sender.send("9876543210", "90517")
    assert exc.value.kind == "invalid_code"
    assert sender.sent == []


def test_empty_sender_is_not_fake(dev_settings, monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_SENDER", "")
    with pytest.raises(WhatsAppSendError) as exc:
        whatsapp_sender_from_settings()
    assert exc.value.kind == "unknown_sender"


def test_unknown_sender_mode(dev_settings, monkeypatch):
    monkeypatch.setattr(settings, "WHATSAPP_SENDER", "sms")
    with pytest.raises(WhatsAppSendError) as exc:
        whatsapp_sender_from_settings()
    assert exc.value.kind == "unknown_sender"
