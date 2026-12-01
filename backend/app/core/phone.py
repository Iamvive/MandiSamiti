"""One phone cleaner for every auth route, so one number cannot get several rate-limit keys."""
import re
import unicodedata

PHONE_RE = re.compile(r"[6-9][0-9]{9}", re.ASCII)


def clean_phone(raw: str) -> str | None:
    """NFKC, then every decimal digit to ASCII, then the 10-digit mobile form. None when it is not a mobile."""
    text = unicodedata.normalize("NFKC", raw)
    phone = "".join(
        str(unicodedata.digit(ch)) if unicodedata.category(ch) == "Nd" else ch
        for ch in text
        if not ch.isspace()
    )
    if phone.startswith("+91"):
        phone = phone[3:]
    elif phone.startswith("91") and len(phone) == 12:
        phone = phone[2:]
    return phone if PHONE_RE.fullmatch(phone) else None
