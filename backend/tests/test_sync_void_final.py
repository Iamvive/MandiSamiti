import pytest
from app.api.v1.endpoints.sync import void_decision
from app.models.deal import Deal
from app.models.transaction import CashTransaction
from app.models.buy_entry import BuyEntry
from app.models.sell_entry import SellEntry
from app.models.lend_entry import LendEntry, LendSettlement
from app.models.expense_entry import ExpenseEntry


# --- Unit tests for the pure rule -------------------------------------------------

def test_stored_void_and_duplicate_void_at_equal_revision_is_default():
    assert void_decision(True, True, 2, 2) == "default"


def test_stored_void_and_lower_revision_void_is_default():
    assert void_decision(True, True, 3, 2) == "default"


def test_stored_void_and_unvoid_is_refuse():
    assert void_decision(True, False, 1, 1) == "refuse"


def test_stored_void_and_higher_revision_active_is_refuse():
    assert void_decision(True, False, 1, 2) == "refuse"


def test_stored_void_and_higher_revision_void_is_refuse():
    assert void_decision(True, True, 1, 2) == "refuse"


def test_active_stored_and_void_at_equal_revision_is_void_only():
    assert void_decision(False, True, 2, 2) == "void_only"


def test_active_stored_and_void_at_lower_revision_is_void_only():
    assert void_decision(False, True, 3, 2) == "void_only"


def test_active_stored_and_void_at_higher_revision_is_default():
    assert void_decision(False, True, 1, 2) == "default"


def test_active_stored_and_active_incoming_is_default():
    assert void_decision(False, False, 2, 2) == "default"
    assert void_decision(False, False, 2, 3) == "default"


# --- Integration tests over the 7 void-able entity kinds --------------------------

KINDS = {
    "deals": ("synced_deals", Deal, "net_farmer_payable_paisa"),
    "transactions": ("synced_transactions", CashTransaction, "amount_paisa"),
    "buy_entries": ("synced_buy_entries", BuyEntry, "gross_paisa"),
    "sell_entries": ("synced_sell_entries", SellEntry, "gross_paisa"),
    "lend_entries": ("synced_lend_entries", LendEntry, "amount_paisa"),
    "lend_settlements": ("synced_lend_settlements", LendSettlement, "amount_paisa"),
    "expense_entries": ("synced_expense_entries", ExpenseEntry, "amount_paisa"),
}

BASE = {
    "deals": {"id": "e1", "farmer_id": "p1", "commodity": "wheat", "gross_weight_grams": 1,
              "net_weight_grams": 1, "net_buyer_receivable_paisa": 1000},
    "transactions": {"id": "e1", "party_id": "p1", "transaction_type": "JAMA_RECEIVED"},
    "buy_entries": {"id": "e1", "farmer_id": "p1", "commodity_id": "wheat"},
    "sell_entries": {"id": "e1", "buyer_id": "p1", "commodity_id": "wheat"},
    "lend_entries": {"id": "e1", "party_id": "p1"},
    "lend_settlements": {"id": "e1", "lend_id": "l1"},
    "expense_entries": {"id": "e1", "category": "HAMMALI", "paid_to": "Worker"},
}


def payload(kind, revision, amount=1000, is_void=False, void_reason=None):
    body = dict(BASE[kind])
    body.update({
        KINDS[kind][2]: amount,
        "revision": revision,
        "is_void": is_void,
        "void_reason": void_reason,
    })
    return body


async def push(client, auth_headers, kind, row):
    res = await client.post("/api/v1/sync/push", json={kind: [row]}, headers=auth_headers)
    assert res.status_code == 200
    return res.json()


async def stored(db_sessionmaker, kind):
    model = KINDS[kind][1]
    async with db_sessionmaker() as s:
        row = await s.get(model, "e1")
        return {
            "is_void": bool(row.is_void),
            "revision": row.revision,
            "amount": getattr(row, KINDS[kind][2]),
            "server_seq": row.server_seq,
        }


@pytest.mark.asyncio
@pytest.mark.parametrize("kind", list(KINDS))
async def test_edit_to_void_row_is_refused_and_redelivered(client, auth_headers, db_sessionmaker, kind):
    await push(client, auth_headers, kind, payload(kind, 1, amount=1000, is_void=True, void_reason="typo"))
    before = await stored(db_sessionmaker, kind)

    res = await push(client, auth_headers, kind, payload(kind, 2, amount=9999))

    after = await stored(db_sessionmaker, kind)
    assert after["is_void"] is True
    assert after["amount"] == 1000
    assert after["server_seq"] > before["server_seq"]
    assert "e1" in res[KINDS[kind][0]]


@pytest.mark.asyncio
@pytest.mark.parametrize("kind", list(KINDS))
async def test_unvoid_at_equal_revision_is_refused(client, auth_headers, db_sessionmaker, kind):
    await push(client, auth_headers, kind, payload(kind, 1, is_void=True, void_reason="typo"))
    before = await stored(db_sessionmaker, kind)

    res = await push(client, auth_headers, kind, payload(kind, 1, is_void=False))

    after = await stored(db_sessionmaker, kind)
    assert after["is_void"] is True
    assert after["server_seq"] > before["server_seq"]
    assert "e1" in res[KINDS[kind][0]]


@pytest.mark.asyncio
@pytest.mark.parametrize("kind", list(KINDS))
async def test_void_at_equal_revision_applies(client, auth_headers, db_sessionmaker, kind):
    await push(client, auth_headers, kind, payload(kind, 2, amount=1000))
    before = await stored(db_sessionmaker, kind)

    res = await push(client, auth_headers, kind, payload(kind, 2, amount=1000, is_void=True, void_reason="dup"))

    after = await stored(db_sessionmaker, kind)
    assert after["is_void"] is True
    assert after["revision"] == 2
    assert after["server_seq"] > before["server_seq"]
    assert "e1" in res[KINDS[kind][0]]


@pytest.mark.asyncio
@pytest.mark.parametrize("kind", list(KINDS))
async def test_void_at_lower_revision_applies_and_keeps_fields(client, auth_headers, db_sessionmaker, kind):
    await push(client, auth_headers, kind, payload(kind, 3, amount=1000))

    await push(client, auth_headers, kind, payload(kind, 2, amount=2222, is_void=True, void_reason="late"))

    after = await stored(db_sessionmaker, kind)
    assert after["is_void"] is True
    assert after["amount"] == 1000
    assert after["revision"] == 3


@pytest.mark.asyncio
@pytest.mark.parametrize("kind", list(KINDS))
async def test_duplicate_void_push_gets_no_new_seq(client, auth_headers, db_sessionmaker, kind):
    await push(client, auth_headers, kind, payload(kind, 2, is_void=True, void_reason="dup"))
    before = await stored(db_sessionmaker, kind)

    res = await push(client, auth_headers, kind, payload(kind, 2, is_void=True, void_reason="dup"))

    after = await stored(db_sessionmaker, kind)
    assert "e1" in res[KINDS[kind][0]]
    assert after["server_seq"] == before["server_seq"]
