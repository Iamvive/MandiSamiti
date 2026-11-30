import hashlib
import hmac


def hmac_sha256_hex(pepper: str, value: str) -> str:
    """Lowercase HMAC-SHA256 hex. Refuses an empty pepper so a caller cannot store a plain SHA."""
    if not isinstance(pepper, str) or pepper == "":
        raise ValueError("pepper is required")
    if not isinstance(value, str) or value == "":
        raise ValueError("value is required")
    return hmac.new(pepper.encode("utf-8"), value.encode("utf-8"), hashlib.sha256).hexdigest()
