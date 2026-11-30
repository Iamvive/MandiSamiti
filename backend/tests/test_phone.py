from app.core.phone import clean_phone
from app.schemas.auth import normalize_phone


def test_every_spelling_of_one_number_is_one_key():
    for raw in ("9123456789", "919123456789", "+91 91234 56789", "९१२३४५६७८९", "９１２３４５６７８９"):
        assert clean_phone(raw) == normalize_phone(raw) == "9123456789", raw


def test_rejects_non_mobiles():
    for raw in ("5123456789", "912345678", "91234567890"):
        assert clean_phone(raw) is None, raw
