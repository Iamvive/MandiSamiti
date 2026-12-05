import pytest
import pytest_asyncio
from sqlalchemy import select
from sqlalchemy.ext.asyncio import create_async_engine, async_sessionmaker, AsyncSession
from app.database import Base
from app.models.user import ShopProfile
from app.models.deal import Deal
from app.models.party import Party
from app.models.revision import EntryRevision
from app.models.sync_conflict import SyncConflict
from app.api.v1.endpoints.sync import sync_push, resolve_deal_status
from app.schemas.sync import SyncPushRequest
from app.schemas.party import PartyCreate
from app.schemas.deal import DealCreate
from app.schemas.revision import EntryRevisionCreate

USER = {"shop_id": "shop-a", "user_id": "u-a"}

@pytest_asyncio.fixture
async def db():
    engine = create_async_engine("sqlite+aiosqlite:///:memory:")
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    sm = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)
    async with sm() as s:
        s.add(ShopProfile(id="shop-a", shop_name="A", phone_number="9000000001"))
        await s.commit()
        yield s
    await engine.dispose()

def deal(revision=1, payable=1000, deal_status="PENDING_SETTLEMENT", did="d1", rate=0):
    return DealCreate(id=did, farmer_id="p1", commodity="गेहूँ", gross_weight_grams=1, net_weight_grams=1,
                      net_farmer_payable_paisa=payable, net_buyer_receivable_paisa=payable, revision=revision,
                      deal_status=deal_status, rate_paisa_per_unit=rate)

def party():
    return PartyCreate(id="p1", name="रामवीर", role="FARMER", updated_at=10)

def test_resolve_unknown_becomes_pending():
    assert resolve_deal_status(None, "CANCELLED") == "PENDING_SETTLEMENT"
    assert resolve_deal_status(None, "garbage") == "PENDING_SETTLEMENT"

def test_resolve_settled_stays_settled():
    assert resolve_deal_status("SETTLED", "PENDING_SETTLEMENT") == "SETTLED"
    assert resolve_deal_status("SETTLED", "CANCELLED") == "SETTLED"

def test_resolve_pending_to_settled_allowed():
    assert resolve_deal_status("PENDING_SETTLEMENT", "SETTLED") == "SETTLED"

def test_schema_default_is_pending():
    assert DealCreate(farmer_id="p1", commodity="x").deal_status == "PENDING_SETTLEMENT"

@pytest.mark.asyncio
async def test_settled_to_pending_push_keeps_settled_and_applies_rate(db):
    first = await sync_push(SyncPushRequest(parties=[party()],
                                            deals=[deal(revision=1, deal_status="SETTLED")]), USER, db)
    second = await sync_push(SyncPushRequest(deals=[deal(revision=2, deal_status="PENDING_SETTLEMENT", rate=5000)]),
                             USER, db)
    row = (await db.execute(select(Deal).where(Deal.id == "d1"))).scalars().one()
    assert row.deal_status == "SETTLED"
    assert row.rate_paisa_per_unit == 5000
    assert row.revision == 2
    assert second.server_seq > first.server_seq

@pytest.mark.asyncio
async def test_unknown_status_does_not_fail_push(db):
    res = await sync_push(SyncPushRequest(parties=[party()],
                                          deals=[deal(did="d1", deal_status="CANCELLED"),
                                                 deal(did="d2", deal_status="PENDING_SETTLEMENT")]), USER, db)
    assert "d1" in res.synced_deals and "d2" in res.synced_deals
    row = (await db.execute(select(Deal).where(Deal.id == "d1"))).scalars().one()
    assert row.deal_status == "PENDING_SETTLEMENT"
