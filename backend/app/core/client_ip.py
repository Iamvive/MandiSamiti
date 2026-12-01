"""Client IP for OTP rate limits.

Caddy terminates the client connection and proxies to uvicorn on 127.0.0.1.
A per-IP limit that trusted the socket peer would put every trader in one bucket.
X-Forwarded-For is read only when that socket peer is a trusted proxy.
Caddy appends the address it saw, and a client can prepend a fake one, so the
right-most hop that is not itself a trusted proxy is the client.
X-Real-IP is ignored.
"""
from starlette.requests import Request

from app.config import settings


def request_ip(request: Request) -> str | None:
    # Every X-Forwarded-For header, in order: a client's own header must not hide the proxy's.
    return client_ip(
        request.client.host if request.client else None,
        ",".join(request.headers.getlist("x-forwarded-for")),
        settings.trusted_proxy_ips(),
    )


def client_ip(peer: str | None, forwarded_for: str | None, trusted_proxies: set[str]) -> str | None:
    """Return the client address, or None when it is unknown.

    None means "do not apply a per-IP limit". 127.0.0.1 is never a client bucket.
    """
    if not peer or peer not in trusted_proxies:
        return _usable(peer)
    if not forwarded_for:
        return None
    parts = [part.strip() for part in forwarded_for.split(",") if part.strip()]
    for hop in reversed(parts):
        if hop not in trusted_proxies:
            return hop
    return None


def _usable(peer: str | None) -> str | None:
    if not peer or peer in {"127.0.0.1", "::1"}:
        return None
    return peer
