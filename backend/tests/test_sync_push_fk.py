"""One push holding new parent rows and their child rows, with foreign keys enforced."""
import pytest
import pytest_asyncio
from sqlalchemy import event, func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.database import Base
from app.models.party import Party

FARMER = {"id": "farmer-1", "name": "F", "role": "FARMER"}
BUYER = {"id": "buyer-1", "name": "B", "role": "BUYER"}
DEAL = {"id": "deal-1", "farmer_id": "farmer-1", "commodity": "wheat"}
TX = {"id": "tx-1", "transaction_type": "UDHAR_GIVEN", "amount_paisa": 100,
      "party_id": "farmer-1", "deal_id": "deal-1"}
SELL = {"id": "sell-1", "buyer_id": "buyer-1", "commodity_id": "wheat"}
LEND = {"id": "lend-1", "party_id": "farmer-1"}
SETTLE = {"id": "ls-1", "lend_id": "lend-1"}


@pytest_asyncio.fixture
async def db_sessionmaker():
    """Replaces the conftest fixture: foreign keys on and autoflush off, as in app/database.py."""
    engine = create_async_engine("sqlite+aiosqlite:///:memory:")

    @event.listens_for(engine.sync_engine, "connect")
    def _foreign_keys_on(dbapi_connection, _record):
        cursor = dbapi_connection.cursor()
        cursor.execute("PRAGMA foreign_keys=ON")
        cursor.close()

    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    yield async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False, autoflush=False)
    await engine.dispose()


@pytest.mark.asyncio
@pytest.mark.parametrize("case", [
    "party_buy", "party_sell", "party_lend", "party_deal",
    "party_tx", "deal_tx", "lend_settlement", "everything",
])
async def test_push_with_new_parents_and_children(case, client, auth_headers, buy_payload):
    tx_without_deal = {k: v for k, v in TX.items() if k != "deal_id"}
    body = {
        "party_buy": {"parties": [FARMER], "buy_entries": [buy_payload]},
        "party_sell": {"parties": [BUYER], "sell_entries": [SELL]},
        "party_lend": {"parties": [FARMER], "lend_entries": [LEND]},
        "party_deal": {"parties": [FARMER], "deals": [DEAL]},
        "party_tx": {"parties": [FARMER], "transactions": [tx_without_deal]},
        "deal_tx": {"parties": [FARMER], "deals": [DEAL], "transactions": [TX]},
        "lend_settlement": {"parties": [FARMER], "lend_entries": [LEND], "lend_settlements": [SETTLE]},
        "everything": {
            "parties": [FARMER, BUYER], "deals": [DEAL], "transactions": [TX],
            "buy_entries": [buy_payload], "sell_entries": [SELL],
            "lend_entries": [LEND], "lend_settlements": [SETTLE],
        },
    }[case]

    response = await client.post("/api/v1/sync/push", json=body, headers=auth_headers)

    assert response.status_code == 200, response.text
    for kind, rows in body.items():
        assert response.json()[f"synced_{kind}"] == [row["id"] for row in rows]


@pytest.mark.asyncio
async def test_failed_push_saves_nothing(client, auth_headers, db_sessionmaker):
    orphan = {"id": "ls-9", "lend_id": "no-such-lend"}
    body = {"parties": [FARMER], "lend_settlements": [orphan]}

    with pytest.raises(IntegrityError):
        await client.post("/api/v1/sync/push", json=body, headers=auth_headers)

    async with db_sessionmaker() as session:
        assert await session.scalar(select(func.count()).select_from(Party)) == 0
