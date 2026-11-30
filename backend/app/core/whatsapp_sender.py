"""WhatsApp Cloud API OTP sender.

Copy-code and one-tap authentication templates share one send payload: the code
is a body parameter and the button parameter (sub_type "url", index "0").
Meta documents that shape for both buttons. This module does not log the code
or the access token, and it posts exactly once.

Callers must not auto-retry after a timeout. The request may already have
reached Meta, and a second send would deliver a second code.

It is not wired to login. Slice S4 does that after the auth model is signed off.
"""
import logging
import re
from dataclasses import dataclass
from typing import Protocol

import httpx

from app.config import settings

logger = logging.getLogger(__name__)

GRAPH_HOST = "https://graph.facebook.com"
DEFAULT_GRAPH_VERSION = "v22.0"
SEND_TIMEOUT = httpx.Timeout(10.0)

META_UNDELIVERABLE = 131026
META_PAIR_RATE_LIMIT = 131056

_FAKE_MODES = frozenset({"fake", "console"})
_DEPLOYED_ENVS = frozenset({"prod", "production", "staging", "stage"})
_REQUIRED_WHATSAPP_ENV = (
    "WHATSAPP_TOKEN",
    "WHATSAPP_PHONE_NUMBER_ID",
    "WHATSAPP_TEMPLATE_NAME",
    "WHATSAPP_TEMPLATE_LANG",
)


class WhatsAppSendError(Exception):
    """A send that did not reach WhatsApp, or that WhatsApp rejected.

    `kind` is a stable label. The message never includes the OTP or the token.
    """

    def __init__(
        self,
        kind: str,
        *,
        http_status: int | None = None,
        meta_code: int | None = None,
        detail: str | None = None,
    ):
        self.kind = kind
        self.http_status = http_status
        self.meta_code = meta_code
        super().__init__(kind if not detail else f"{kind}: {detail}")


@dataclass(frozen=True)
class SendResult:
    wamid: str


class WhatsAppOtpSender(Protocol):
    async def send(self, phone: str, code: str) -> SendResult: ...


def kind_for_meta_code(code: int | None) -> str | None:
    if code == META_UNDELIVERABLE:
        return "undeliverable"
    if code == META_PAIR_RATE_LIMIT:
        return "rate_limited"
    return None


_OTP_CODE = re.compile(r"^\d{6}$")
_META_RECIPIENT = re.compile(r"^91[6-9]\d{9}$")


def require_otp_code(code: str) -> str:
    """OTP codes are 6 digits. Anything else is refused before a network call."""
    if not isinstance(code, str) or _OTP_CODE.fullmatch(code) is None:
        raise WhatsAppSendError("invalid_code")
    return code


def to_meta_recipient(phone: str) -> str:
    """Indian mobile in Meta form: 91 then a 10-digit number starting with 6-9.

    A leading 0 or a bare 10-digit mobile is normalised. Anything else is refused.
    The value stored on the user stays 10 digits. Only the outbound `to` changes.
    """
    digits = "".join(ch for ch in phone if ch.isdigit())
    if len(digits) == 11 and digits.startswith("0"):
        digits = "91" + digits[1:]
    elif len(digits) == 10:
        digits = "91" + digits
    if _META_RECIPIENT.fullmatch(digits) is None:
        raise WhatsAppSendError("invalid_phone")
    return digits


def _as_int(value: object) -> int | None:
    if isinstance(value, bool):
        return None
    if isinstance(value, int):
        return value
    if isinstance(value, str) and value.isdigit():
        return int(value)
    return None


class FakeWhatsAppSender:
    """Dev and test sender. It keeps what it was asked to send and calls nobody.

    Refused when APP_ENV is staging or prod, so a deployed process cannot pretend
    an OTP went out.
    """

    def __init__(self) -> None:
        self.sent: list[tuple[str, str]] = []

    async def send(self, phone: str, code: str) -> SendResult:
        to_meta_recipient(phone)
        require_otp_code(code)
        self.sent.append((phone, code))
        logger.info("whatsapp fake sender accepted a message")
        return SendResult(wamid=f"wamid.fake.{len(self.sent)}")


class WhatsAppCloudSender:
    def __init__(
        self,
        *,
        token: str,
        phone_number_id: str,
        template_name: str,
        template_lang: str,
        graph_version: str = DEFAULT_GRAPH_VERSION,
        timeout: httpx.Timeout | None = None,
        client: httpx.AsyncClient | None = None,
    ):
        self._token = token
        self._phone_number_id = phone_number_id
        self._template_name = template_name
        self._template_lang = template_lang
        self._graph_version = graph_version or DEFAULT_GRAPH_VERSION
        self._timeout = timeout or SEND_TIMEOUT
        self._client = client

    def __repr__(self) -> str:
        return (
            f"WhatsAppCloudSender(phone_number_id={self._phone_number_id!r}, "
            f"template={self._template_name!r})"
        )

    async def aclose(self) -> None:
        if self._client is not None:
            await self._client.aclose()

    def _payload(self, to: str, code: str) -> dict:
        # Same components for a copy-code button and a one-tap button.
        return {
            "messaging_product": "whatsapp",
            "recipient_type": "individual",
            "to": to,
            "type": "template",
            "template": {
                "name": self._template_name,
                "language": {"code": self._template_lang},
                "components": [
                    {
                        "type": "body",
                        "parameters": [{"type": "text", "text": code}],
                    },
                    {
                        "type": "button",
                        "sub_type": "url",
                        "index": "0",
                        "parameters": [{"type": "text", "text": code}],
                    },
                ],
            },
        }

    async def send(self, phone: str, code: str) -> SendResult:
        to = to_meta_recipient(phone)
        require_otp_code(code)
        url = f"{GRAPH_HOST}/{self._graph_version}/{self._phone_number_id}/messages"
        headers = {"Authorization": f"Bearer {self._token}"}
        client = self._client
        close = False
        if client is None:
            client = httpx.AsyncClient(timeout=self._timeout)
            close = True
        try:
            try:
                response = await client.post(
                    url,
                    json=self._payload(to, code),
                    headers=headers,
                    timeout=self._timeout,
                )
            except httpx.TimeoutException:
                # Callers must not auto-retry. Meta may already have accepted the message.
                logger.warning("whatsapp send timed out")
                raise WhatsAppSendError(
                    "timeout",
                    detail="callers must not auto-retry; Meta may already have accepted the message",
                ) from None
            except httpx.RequestError:
                logger.warning("whatsapp send transport error")
                raise WhatsAppSendError("transport") from None
            return self._map_response(response)
        finally:
            if close:
                await client.aclose()

    def _map_response(self, response: httpx.Response) -> SendResult:
        if response.status_code >= 400:
            meta_code = _meta_code(response)
            kind = kind_for_meta_code(meta_code)
            if kind is None:
                kind = "server_error" if response.status_code >= 500 else "client_error"
            logger.warning(
                "whatsapp send failed kind=%s http_status=%s meta_code=%s",
                kind,
                response.status_code,
                meta_code,
            )
            raise WhatsAppSendError(kind, http_status=response.status_code, meta_code=meta_code) from None
        wamid = _message_id(response)
        if not wamid:
            logger.warning("whatsapp send response missing message id http_status=%s", response.status_code)
            raise WhatsAppSendError("client_error", http_status=response.status_code) from None
        logger.info("whatsapp send accepted wamid=%s", wamid)
        return SendResult(wamid=wamid)


def _meta_code(response: httpx.Response) -> int | None:
    try:
        body = response.json()
    except Exception:
        return None
    if not isinstance(body, dict):
        return None
    error = body.get("error")
    if not isinstance(error, dict):
        return None
    return _as_int(error.get("code"))


def _message_id(response: httpx.Response) -> str | None:
    try:
        body = response.json()
    except Exception:
        return None
    if not isinstance(body, dict):
        return None
    messages = body.get("messages")
    if not isinstance(messages, list) or not messages or not isinstance(messages[0], dict):
        return None
    wamid = messages[0].get("id")
    if isinstance(wamid, str) and wamid:
        return wamid
    return None


def whatsapp_sender_from_settings(client: httpx.AsyncClient | None = None) -> WhatsAppOtpSender:
    """Pick the sender from WHATSAPP_SENDER. Empty is not fake. `fake` and `console` are dev and test only."""
    mode = (settings.WHATSAPP_SENDER or "").strip().lower()
    env = (settings.APP_ENV or "").strip().lower()
    if mode in _FAKE_MODES:
        if env in _DEPLOYED_ENVS:
            raise WhatsAppSendError("fake_refused")
        return FakeWhatsAppSender()
    if mode != "whatsapp":
        raise WhatsAppSendError("unknown_sender")
    values = {
        "WHATSAPP_TOKEN": settings.WHATSAPP_TOKEN,
        "WHATSAPP_PHONE_NUMBER_ID": settings.WHATSAPP_PHONE_NUMBER_ID,
        "WHATSAPP_TEMPLATE_NAME": settings.WHATSAPP_TEMPLATE_NAME,
        "WHATSAPP_TEMPLATE_LANG": settings.WHATSAPP_TEMPLATE_LANG,
    }
    missing = [name for name in _REQUIRED_WHATSAPP_ENV if not (values[name] or "").strip()]
    if missing:
        raise WhatsAppSendError("not_configured", detail=", ".join(missing))
    version = (settings.WHATSAPP_GRAPH_VERSION or DEFAULT_GRAPH_VERSION).strip() or DEFAULT_GRAPH_VERSION
    return WhatsAppCloudSender(
        token=settings.WHATSAPP_TOKEN.strip(),
        phone_number_id=settings.WHATSAPP_PHONE_NUMBER_ID.strip(),
        template_name=settings.WHATSAPP_TEMPLATE_NAME.strip(),
        template_lang=settings.WHATSAPP_TEMPLATE_LANG.strip(),
        graph_version=version,
        client=client,
    )
