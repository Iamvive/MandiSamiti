import logging
import time
from typing import Literal
from fastapi import APIRouter, Depends, HTTPException, Query
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy import select
from app.database import get_db
from app.models.party import Party
from app.models.deal import Deal
from app.models.transaction import CashTransaction
from app.models.revision import EntryRevision
from app.models.sync_conflict import SyncConflict
from app.models.buy_entry import BuyEntry
from app.models.sell_entry import SellEntry
from app.models.lend_entry import LendEntry, LendSettlement
from app.models.expense_entry import ExpenseEntry
from app.models.six_r_entry import SixREntry
from app.core.sync_seq import lock_shop, next_seq
from app.models.user import ShopProfile
from app.schemas.sync import SyncPushRequest, SyncPushResponse, SyncPullResponse
from app.schemas.party import PartyResponse
from app.schemas.deal import DealResponse
from app.schemas.transaction import CashTransactionResponse
from app.schemas.revision import EntryRevisionResponse
from app.schemas.entries import (
    BuyEntryResponse,
    SellEntryResponse,
    LendEntryResponse,
    LendSettlementResponse,
    ExpenseEntryResponse,
    SixREntryResponse,
)
from app.core.security import get_current_user_payload

router = APIRouter()
logger = logging.getLogger(__name__)

DEAL_STATUSES = ("PENDING_SETTLEMENT", "SETTLED")

def resolve_deal_status(stored, incoming, deal_id=None) -> str:
    """Status to store. SETTLED is final; unknown values fall back to PENDING_SETTLEMENT."""
    if incoming not in DEAL_STATUSES:
        logger.warning("unknown deal_status %r for deal %s", incoming, deal_id)
        incoming = "PENDING_SETTLEMENT"
    if stored == "SETTLED":
        return "SETTLED"
    return incoming

def void_decision(stored_void: bool, incoming_void: bool, stored_rev: int, incoming_rev: int) -> Literal["default", "refuse", "void_only"]:
    """How the server treats an incoming row that meets a stored row. Void is final."""
    if stored_void:
        return "default" if incoming_void and incoming_rev <= stored_rev else "refuse"
    if incoming_void and incoming_rev <= stored_rev:
        return "void_only"
    return "default"

def apply_void_decision(row, decision: str, incoming, shop, now_ms: int) -> None:
    """Apply a refuse or void_only decision to a stored row. The default decision changes nothing here."""
    if decision == "refuse":
        row.server_seq = next_seq(shop)
    elif decision == "void_only":
        row.is_void = True
        row.void_reason = incoming.void_reason
        row.revision = max(row.revision or 0, incoming.revision)
        row.sync_version += 1
        row.updated_at = now_ms
        row.server_seq = next_seq(shop)

def _other_serials(primary, *groups) -> str:
    """Every serial in the comma separated groups except the primary one, first seen first."""
    found = (s.strip() for g in groups for s in (g or "").split(","))
    return ",".join(dict.fromkeys(s for s in found if s and s != primary))


@router.post("/push", response_model=SyncPushResponse, summary="Batch upload offline records to cloud")
async def sync_push(
    payload: SyncPushRequest,
    current_user: dict = Depends(get_current_user_payload),
    db: AsyncSession = Depends(get_db)
):
    shop_id = current_user.get("shop_id")
    if not shop_id:
        raise HTTPException(status_code=400, detail="User is not associated with a Shop")

    user_role = (current_user.get("role") or "").upper()
    if user_role == "VIEWER":
        raise HTTPException(
            status_code=403,
            detail="READ_ONLY_ACCESS: VIEWER role is not permitted to push or modify shop records"
        )

    now_ms = int(time.time() * 1000)
    synced_parties = []
    synced_deals = []
    synced_txs = []
    synced_revisions = []
    synced_buys = []
    synced_sells = []
    synced_lends = []
    synced_lend_settlements = []
    synced_expenses = []
    synced_six_r = []
    conflicts = []

    shop = await lock_shop(db, shop_id)
    if shop is None:
        raise HTTPException(status_code=400, detail="User is not associated with a Shop")

    # 1. Sync Parties (Strictly isolated by shop_id)
    for p_in in payload.parties:
        p_id = p_in.id
        if p_id is None:
            continue
        incoming_at = p_in.updated_at or now_ms
        result = await db.execute(select(Party).where(Party.id == p_id))
        existing = result.scalars().first()

        if existing:
            if existing.shop_id == shop_id:
                if incoming_at > (existing.updated_at or 0):
                    existing.name = p_in.name
                    existing.phone = p_in.phone
                    existing.role = p_in.role
                    existing.village = p_in.village
                    existing.monthly_interest_rate = p_in.monthly_interest_rate
                    existing.photo_uri = p_in.photo_uri
                    if "gstin" in p_in.model_fields_set:
                        existing.gstin = p_in.gstin
                    if "mandi_license" in p_in.model_fields_set:
                        existing.mandi_license = p_in.mandi_license
                    existing.is_deleted = p_in.is_deleted
                    existing.sync_version += 1
                    existing.updated_at = incoming_at
                    existing.server_seq = next_seq(shop)
                elif incoming_at < (existing.updated_at or 0):
                    existing.server_seq = next_seq(shop)  # phone holds an older copy: re-deliver ours on its next pull
                synced_parties.append(p_id)
            else:
                # Collision with another shop's ID: do not overwrite and skip
                continue
        else:
            new_party = Party(
                id=p_id,
                shop_id=shop_id,
                name=p_in.name,
                phone=p_in.phone,
                role=p_in.role,
                village=p_in.village,
                monthly_interest_rate=p_in.monthly_interest_rate,
                photo_uri=p_in.photo_uri,
                gstin=p_in.gstin,
                mandi_license=p_in.mandi_license,
                is_deleted=p_in.is_deleted,
                sync_version=1,
                created_at=incoming_at,
                updated_at=incoming_at,
                server_seq=next_seq(shop)
            )
            db.add(new_party)
            synced_parties.append(p_id)

    # autoflush is off and child models declare no relationship(): insert parents before their children.
    await db.flush()

    # 2. Sync Deals (Strictly isolated by shop_id)
    for d_in in payload.deals:
        d_id = d_in.id
        if d_id is None:
            continue
        result = await db.execute(select(Deal).where(Deal.id == d_id))
        existing_deal = result.scalars().first()

        if existing_deal:
            if existing_deal.shop_id == shop_id:
                decision = void_decision(existing_deal.is_void, d_in.is_void, existing_deal.revision or 0, d_in.revision)
                if decision != "default":
                    apply_void_decision(existing_deal, decision, d_in, shop, now_ms)
                elif d_in.revision > (existing_deal.revision or 0):
                    existing_deal.farmer_id = d_in.farmer_id
                    existing_deal.buyer_id = d_in.buyer_id
                    existing_deal.commodity = d_in.commodity
                    existing_deal.deal_status = resolve_deal_status(existing_deal.deal_status, d_in.deal_status, d_id)
                    existing_deal.deal_date = d_in.deal_date or existing_deal.deal_date
                    existing_deal.bags_count = d_in.bags_count
                    existing_deal.gross_weight_grams = d_in.gross_weight_grams
                    existing_deal.cut_weight_grams = d_in.cut_weight_grams
                    existing_deal.net_weight_grams = d_in.net_weight_grams
                    existing_deal.rate_paisa_per_unit = d_in.rate_paisa_per_unit
                    existing_deal.gross_amount_paisa = d_in.gross_amount_paisa
                    existing_deal.farmer_commission_bps = d_in.farmer_commission_bps
                    existing_deal.farmer_commission_paisa = d_in.farmer_commission_paisa
                    existing_deal.buyer_commission_paisa = d_in.buyer_commission_paisa
                    existing_deal.labour_charge_paisa = d_in.labour_charge_paisa
                    existing_deal.weighing_charge_paisa = d_in.weighing_charge_paisa
                    existing_deal.other_deductions_paisa = d_in.other_deductions_paisa
                    existing_deal.net_farmer_payable_paisa = d_in.net_farmer_payable_paisa
                    existing_deal.net_buyer_receivable_paisa = d_in.net_buyer_receivable_paisa
                    existing_deal.receipt_photo_uri = d_in.receipt_photo_uri
                    existing_deal.voice_note_uri = d_in.voice_note_uri
                    existing_deal.remarks = d_in.remarks
                    existing_deal.is_void = d_in.is_void
                    existing_deal.void_reason = d_in.void_reason
                    existing_deal.revision = d_in.revision
                    existing_deal.is_deleted = d_in.is_deleted
                    existing_deal.sync_version += 1
                    existing_deal.updated_at = now_ms
                    existing_deal.server_seq = next_seq(shop)
                elif d_in.revision < (existing_deal.revision or 0):
                    existing_deal.server_seq = next_seq(shop)  # re-deliver the newer held row
                synced_deals.append(d_id)
            else:
                # Cross-tenant collision: skip overwrite
                continue
        else:
            new_deal = Deal(
                id=d_id,
                shop_id=shop_id,
                farmer_id=d_in.farmer_id,
                buyer_id=d_in.buyer_id,
                commodity=d_in.commodity,
                deal_status=resolve_deal_status(None, d_in.deal_status, d_id),
                deal_date=d_in.deal_date or now_ms,
                bags_count=d_in.bags_count,
                gross_weight_grams=d_in.gross_weight_grams,
                cut_weight_grams=d_in.cut_weight_grams,
                net_weight_grams=d_in.net_weight_grams,
                rate_paisa_per_unit=d_in.rate_paisa_per_unit,
                gross_amount_paisa=d_in.gross_amount_paisa,
                farmer_commission_bps=d_in.farmer_commission_bps,
                farmer_commission_paisa=d_in.farmer_commission_paisa,
                buyer_commission_paisa=d_in.buyer_commission_paisa,
                labour_charge_paisa=d_in.labour_charge_paisa,
                weighing_charge_paisa=d_in.weighing_charge_paisa,
                other_deductions_paisa=d_in.other_deductions_paisa,
                net_farmer_payable_paisa=d_in.net_farmer_payable_paisa,
                net_buyer_receivable_paisa=d_in.net_buyer_receivable_paisa,
                receipt_photo_uri=d_in.receipt_photo_uri,
                voice_note_uri=d_in.voice_note_uri,
                remarks=d_in.remarks,
                is_void=d_in.is_void,
                void_reason=d_in.void_reason,
                revision=d_in.revision,
                is_deleted=d_in.is_deleted,
                sync_version=1,
                created_at=now_ms,
                updated_at=now_ms,
                server_seq=next_seq(shop)
            )
            db.add(new_deal)
            synced_deals.append(d_id)

    await db.flush()  # deals before their transactions

    # 3. Sync Cash Transactions (Strictly isolated by shop_id)
    for t_in in payload.transactions:
        t_id = t_in.id
        if t_id is None:
            continue
        result = await db.execute(select(CashTransaction).where(CashTransaction.id == t_id))
        existing_tx = result.scalars().first()

        if existing_tx:
            if existing_tx.shop_id == shop_id:
                decision = void_decision(existing_tx.is_void, t_in.is_void, existing_tx.revision or 0, t_in.revision)
                if decision != "default":
                    apply_void_decision(existing_tx, decision, t_in, shop, now_ms)
                elif t_in.revision > (existing_tx.revision or 0):
                    existing_tx.party_id = t_in.party_id
                    existing_tx.deal_id = t_in.deal_id
                    existing_tx.transaction_type = t_in.transaction_type
                    existing_tx.amount_paisa = t_in.amount_paisa
                    existing_tx.payment_mode = t_in.payment_mode
                    existing_tx.category = t_in.category
                    existing_tx.transaction_date = t_in.transaction_date or existing_tx.transaction_date
                    existing_tx.voice_note_uri = t_in.voice_note_uri
                    existing_tx.remarks = t_in.remarks
                    existing_tx.source_entry_type = t_in.source_entry_type
                    existing_tx.source_entry_id = t_in.source_entry_id
                    existing_tx.lend_id = t_in.lend_id
                    existing_tx.is_void = t_in.is_void
                    existing_tx.void_reason = t_in.void_reason
                    existing_tx.revision = t_in.revision
                    existing_tx.is_deleted = t_in.is_deleted
                    existing_tx.sync_version += 1
                    existing_tx.updated_at = now_ms
                    existing_tx.server_seq = next_seq(shop)
                elif t_in.revision < (existing_tx.revision or 0):
                    existing_tx.server_seq = next_seq(shop)  # re-deliver the newer held row
                synced_txs.append(t_id)
            else:
                continue
        else:
            new_tx = CashTransaction(
                id=t_id,
                shop_id=shop_id,
                party_id=t_in.party_id,
                deal_id=t_in.deal_id,
                transaction_type=t_in.transaction_type,
                amount_paisa=t_in.amount_paisa,
                payment_mode=t_in.payment_mode,
                category=t_in.category,
                transaction_date=t_in.transaction_date or now_ms,
                voice_note_uri=t_in.voice_note_uri,
                remarks=t_in.remarks,
                source_entry_type=t_in.source_entry_type,
                source_entry_id=t_in.source_entry_id,
                lend_id=t_in.lend_id,
                soundbox_broadcasted=1,
                is_void=t_in.is_void,
                void_reason=t_in.void_reason,
                revision=t_in.revision,
                is_deleted=t_in.is_deleted,
                sync_version=1,
                created_at=now_ms,
                updated_at=now_ms,
                server_seq=next_seq(shop)
            )
            db.add(new_tx)
            synced_txs.append(t_id)

    # 4. Sync Revisions (Append-only audit trail)
    for r_in in payload.revisions:
        r_id = r_in.id
        if r_id is None:
            continue
        result = await db.execute(
            select(EntryRevision).where(
                EntryRevision.entry_id == r_in.entry_id,
                EntryRevision.revision == r_in.revision
            )
        )
        existing_rev = result.scalars().first()
        if not existing_rev:
            new_rev = EntryRevision(
                id=r_id,
                shop_id=shop_id,
                entry_id=r_in.entry_id,
                entry_kind=r_in.entry_kind,
                revision=r_in.revision,
                change_kind=r_in.change_kind,
                snapshot_json=r_in.snapshot_json,
                void_reason=r_in.void_reason,
                changed_at=r_in.changed_at or now_ms,
                server_seq=next_seq(shop)
            )
            db.add(new_rev)
        elif existing_rev.shop_id != shop_id:
            continue
        elif existing_rev.snapshot_json != r_in.snapshot_json:
            db.add(SyncConflict(
                shop_id=shop_id,
                entry_id=r_in.entry_id,
                revision=r_in.revision,
                snapshot_json=r_in.snapshot_json
            ))
            conflicts.append(r_id)
        synced_revisions.append(r_id)

    # 5. Sync Buy Entries
    for b_in in payload.buy_entries:
        b_id = b_in.id
        if b_id is None:
            continue
        result = await db.execute(select(BuyEntry).where(BuyEntry.id == b_id))
        existing_buy = result.scalars().first()
        if existing_buy:
            if existing_buy.shop_id == shop_id:
                decision = void_decision(existing_buy.is_void, b_in.is_void, existing_buy.revision or 0, b_in.revision)
                if decision != "default":
                    apply_void_decision(existing_buy, decision, b_in, shop, now_ms)
                elif b_in.revision > (existing_buy.revision or 0):
                    existing_buy.farmer_id = b_in.farmer_id
                    existing_buy.commodity_id = b_in.commodity_id
                    existing_buy.entry_date = b_in.entry_date or existing_buy.entry_date
                    existing_buy.bags_count = b_in.bags_count
                    existing_buy.weight_per_bag_grams = b_in.weight_per_bag_grams
                    existing_buy.extra_weight_grams = b_in.extra_weight_grams
                    existing_buy.total_weight_grams = b_in.total_weight_grams
                    existing_buy.rate_paisa_per_quintal = b_in.rate_paisa_per_quintal
                    existing_buy.commission_bps = b_in.commission_bps
                    existing_buy.labour_per_bag_paisa = b_in.labour_per_bag_paisa
                    existing_buy.advance_paid_paisa = b_in.advance_paid_paisa
                    existing_buy.gross_paisa = b_in.gross_paisa
                    existing_buy.commission_paisa = b_in.commission_paisa
                    existing_buy.labour_paisa = b_in.labour_paisa
                    existing_buy.net_payable_paisa = b_in.net_payable_paisa
                    existing_buy.paid_paisa = b_in.paid_paisa
                    existing_buy.vehicle_number = b_in.vehicle_number
                    existing_buy.slip_number = b_in.slip_number
                    existing_buy.slip_no = b_in.slip_no
                    existing_buy.remarks = b_in.remarks
                    existing_buy.is_void = b_in.is_void
                    existing_buy.void_reason = b_in.void_reason
                    existing_buy.revision = b_in.revision
                    existing_buy.is_deleted = b_in.is_deleted
                    existing_buy.is_khaate = b_in.is_khaate
                    existing_buy.sync_version += 1
                    existing_buy.updated_at = now_ms
                    existing_buy.server_seq = next_seq(shop)
                elif b_in.revision < (existing_buy.revision or 0):
                    existing_buy.server_seq = next_seq(shop)
                synced_buys.append(b_id)
        else:
            new_buy = BuyEntry(
                id=b_id,
                shop_id=shop_id,
                farmer_id=b_in.farmer_id,
                commodity_id=b_in.commodity_id,
                entry_date=b_in.entry_date or now_ms,
                bags_count=b_in.bags_count,
                weight_per_bag_grams=b_in.weight_per_bag_grams,
                extra_weight_grams=b_in.extra_weight_grams,
                total_weight_grams=b_in.total_weight_grams,
                rate_paisa_per_quintal=b_in.rate_paisa_per_quintal,
                commission_bps=b_in.commission_bps,
                labour_per_bag_paisa=b_in.labour_per_bag_paisa,
                advance_paid_paisa=b_in.advance_paid_paisa,
                gross_paisa=b_in.gross_paisa,
                commission_paisa=b_in.commission_paisa,
                labour_paisa=b_in.labour_paisa,
                net_payable_paisa=b_in.net_payable_paisa,
                paid_paisa=b_in.paid_paisa,
                vehicle_number=b_in.vehicle_number,
                slip_number=b_in.slip_number,
                slip_no=b_in.slip_no,
                remarks=b_in.remarks,
                is_void=b_in.is_void,
                void_reason=b_in.void_reason,
                revision=b_in.revision,
                is_deleted=b_in.is_deleted,
                is_khaate=b_in.is_khaate,
                sync_version=1,
                created_at=now_ms,
                updated_at=now_ms,
                server_seq=next_seq(shop)
            )
            db.add(new_buy)
            synced_buys.append(b_id)

    # 6. Sync Sell Entries
    for s_in in payload.sell_entries:
        s_id = s_in.id
        if s_id is None:
            continue
        result = await db.execute(select(SellEntry).where(SellEntry.id == s_id))
        existing_sell = result.scalars().first()
        if existing_sell:
            if existing_sell.shop_id == shop_id:
                decision = void_decision(existing_sell.is_void, s_in.is_void, existing_sell.revision or 0, s_in.revision)
                if decision != "default":
                    apply_void_decision(existing_sell, decision, s_in, shop, now_ms)
                elif s_in.revision > (existing_sell.revision or 0):
                    existing_sell.buyer_id = s_in.buyer_id
                    existing_sell.commodity_id = s_in.commodity_id
                    existing_sell.entry_date = s_in.entry_date or existing_sell.entry_date
                    existing_sell.bill_mode = s_in.bill_mode
                    existing_sell.party_kind = s_in.party_kind
                    existing_sell.gstin = s_in.gstin
                    existing_sell.bags_count = s_in.bags_count
                    existing_sell.weight_per_bag_grams = s_in.weight_per_bag_grams
                    existing_sell.total_weight_grams = s_in.total_weight_grams
                    existing_sell.rate_paisa_per_quintal = s_in.rate_paisa_per_quintal
                    existing_sell.arat_bps = s_in.arat_bps
                    existing_sell.tulak_paisa = s_in.tulak_paisa
                    existing_sell.gross_paisa = s_in.gross_paisa
                    existing_sell.arat_paisa = s_in.arat_paisa
                    existing_sell.mandi_shulk_paisa = s_in.mandi_shulk_paisa
                    existing_sell.total_receivable_paisa = s_in.total_receivable_paisa
                    existing_sell.received_paisa = s_in.received_paisa
                    existing_sell.balance_due_paisa = s_in.balance_due_paisa
                    existing_sell.vehicle_number = s_in.vehicle_number
                    existing_sell.invoice_number = s_in.invoice_number
                    existing_sell.slip_no = s_in.slip_no
                    existing_sell.remarks = s_in.remarks
                    existing_sell.is_void = s_in.is_void
                    existing_sell.void_reason = s_in.void_reason
                    existing_sell.revision = s_in.revision
                    existing_sell.is_deleted = s_in.is_deleted
                    existing_sell.is_khaate = s_in.is_khaate
                    existing_sell.sync_version += 1
                    existing_sell.updated_at = now_ms
                    existing_sell.server_seq = next_seq(shop)
                elif s_in.revision < (existing_sell.revision or 0):
                    existing_sell.server_seq = next_seq(shop)
                synced_sells.append(s_id)
        else:
            new_sell = SellEntry(
                id=s_id,
                shop_id=shop_id,
                buyer_id=s_in.buyer_id,
                commodity_id=s_in.commodity_id,
                entry_date=s_in.entry_date or now_ms,
                bill_mode=s_in.bill_mode,
                party_kind=s_in.party_kind,
                gstin=s_in.gstin,
                bags_count=s_in.bags_count,
                weight_per_bag_grams=s_in.weight_per_bag_grams,
                total_weight_grams=s_in.total_weight_grams,
                rate_paisa_per_quintal=s_in.rate_paisa_per_quintal,
                arat_bps=s_in.arat_bps,
                tulak_paisa=s_in.tulak_paisa,
                gross_paisa=s_in.gross_paisa,
                arat_paisa=s_in.arat_paisa,
                mandi_shulk_paisa=s_in.mandi_shulk_paisa,
                total_receivable_paisa=s_in.total_receivable_paisa,
                received_paisa=s_in.received_paisa,
                balance_due_paisa=s_in.balance_due_paisa,
                vehicle_number=s_in.vehicle_number,
                invoice_number=s_in.invoice_number,
                slip_no=s_in.slip_no,
                remarks=s_in.remarks,
                is_void=s_in.is_void,
                void_reason=s_in.void_reason,
                revision=s_in.revision,
                is_deleted=s_in.is_deleted,
                is_khaate=s_in.is_khaate,
                sync_version=1,
                created_at=now_ms,
                updated_at=now_ms,
                server_seq=next_seq(shop)
            )
            db.add(new_sell)
            synced_sells.append(s_id)

    # 7. Sync Lend Entries
    for l_in in payload.lend_entries:
        l_id = l_in.id
        if l_id is None:
            continue
        result = await db.execute(select(LendEntry).where(LendEntry.id == l_id))
        existing_lend = result.scalars().first()
        if existing_lend:
            if existing_lend.shop_id == shop_id:
                decision = void_decision(existing_lend.is_void, l_in.is_void, existing_lend.revision or 0, l_in.revision)
                if decision != "default":
                    apply_void_decision(existing_lend, decision, l_in, shop, now_ms)
                elif l_in.revision > (existing_lend.revision or 0):
                    existing_lend.party_id = l_in.party_id
                    existing_lend.lend_type = l_in.lend_type
                    existing_lend.entry_date = l_in.entry_date or existing_lend.entry_date
                    existing_lend.amount_paisa = l_in.amount_paisa
                    existing_lend.commodity_id = l_in.commodity_id
                    existing_lend.bags_count = l_in.bags_count
                    existing_lend.weight_grams = l_in.weight_grams
                    existing_lend.expected_return_date = l_in.expected_return_date
                    existing_lend.slip_no = l_in.slip_no
                    existing_lend.monthly_interest_rate = l_in.monthly_interest_rate
                    existing_lend.direction = l_in.direction
                    existing_lend.kind = l_in.kind
                    existing_lend.receiver_name = l_in.receiver_name
                    existing_lend.receiver_phone = l_in.receiver_phone
                    existing_lend.notes = l_in.notes
                    existing_lend.status = l_in.status
                    existing_lend.is_void = l_in.is_void
                    existing_lend.void_reason = l_in.void_reason
                    existing_lend.revision = l_in.revision
                    existing_lend.is_deleted = l_in.is_deleted
                    existing_lend.sync_version += 1
                    existing_lend.updated_at = now_ms
                    existing_lend.server_seq = next_seq(shop)
                elif l_in.revision < (existing_lend.revision or 0):
                    existing_lend.server_seq = next_seq(shop)
                synced_lends.append(l_id)
        else:
            new_lend = LendEntry(
                id=l_id,
                shop_id=shop_id,
                party_id=l_in.party_id,
                lend_type=l_in.lend_type,
                entry_date=l_in.entry_date or now_ms,
                amount_paisa=l_in.amount_paisa,
                commodity_id=l_in.commodity_id,
                bags_count=l_in.bags_count,
                weight_grams=l_in.weight_grams,
                expected_return_date=l_in.expected_return_date,
                slip_no=l_in.slip_no,
                monthly_interest_rate=l_in.monthly_interest_rate,
                direction=l_in.direction,
                kind=l_in.kind,
                receiver_name=l_in.receiver_name,
                receiver_phone=l_in.receiver_phone,
                notes=l_in.notes,
                status=l_in.status,
                is_void=l_in.is_void,
                void_reason=l_in.void_reason,
                revision=l_in.revision,
                is_deleted=l_in.is_deleted,
                sync_version=1,
                created_at=now_ms,
                updated_at=now_ms,
                server_seq=next_seq(shop)
            )
            db.add(new_lend)
            synced_lends.append(l_id)

    await db.flush()  # lend entries before their settlements

    # 8. Sync Lend Settlements
    for ls_in in payload.lend_settlements:
        ls_id = ls_in.id
        if ls_id is None:
            continue
        result = await db.execute(select(LendSettlement).where(LendSettlement.id == ls_id))
        existing_ls = result.scalars().first()
        if existing_ls:
            if existing_ls.shop_id == shop_id:
                decision = void_decision(existing_ls.is_void, ls_in.is_void, existing_ls.revision or 0, ls_in.revision)
                if decision != "default":
                    apply_void_decision(existing_ls, decision, ls_in, shop, now_ms)
                elif ls_in.revision > (existing_ls.revision or 0):
                    existing_ls.lend_id = ls_in.lend_id
                    existing_ls.settled_at = ls_in.settled_at or existing_ls.settled_at
                    existing_ls.amount_paisa = ls_in.amount_paisa
                    existing_ls.principal_paisa = ls_in.principal_paisa
                    existing_ls.interest_paisa = ls_in.interest_paisa
                    existing_ls.calculated_interest_paisa = ls_in.calculated_interest_paisa
                    existing_ls.weight_grams = ls_in.weight_grams
                    existing_ls.bags_count = ls_in.bags_count
                    existing_ls.is_void = ls_in.is_void
                    existing_ls.void_reason = ls_in.void_reason
                    existing_ls.revision = ls_in.revision
                    existing_ls.sync_version += 1
                    existing_ls.updated_at = now_ms
                    existing_ls.server_seq = next_seq(shop)
                elif ls_in.revision < (existing_ls.revision or 0):
                    existing_ls.server_seq = next_seq(shop)
                synced_lend_settlements.append(ls_id)
        else:
            new_ls = LendSettlement(
                id=ls_id,
                shop_id=shop_id,
                lend_id=ls_in.lend_id,
                settled_at=ls_in.settled_at or now_ms,
                amount_paisa=ls_in.amount_paisa,
                principal_paisa=ls_in.principal_paisa,
                interest_paisa=ls_in.interest_paisa,
                calculated_interest_paisa=ls_in.calculated_interest_paisa,
                weight_grams=ls_in.weight_grams,
                bags_count=ls_in.bags_count,
                is_void=ls_in.is_void,
                void_reason=ls_in.void_reason,
                revision=ls_in.revision,
                sync_version=1,
                created_at=now_ms,
                updated_at=now_ms,
                server_seq=next_seq(shop)
            )
            db.add(new_ls)
            synced_lend_settlements.append(ls_id)

    # 9. Sync Expense Entries
    for e_in in payload.expense_entries:
        e_id = e_in.id
        if e_id is None:
            continue
        result = await db.execute(select(ExpenseEntry).where(ExpenseEntry.id == e_id))
        existing_exp = result.scalars().first()
        if existing_exp:
            if existing_exp.shop_id == shop_id:
                decision = void_decision(existing_exp.is_void, e_in.is_void, existing_exp.revision or 0, e_in.revision)
                if decision != "default":
                    apply_void_decision(existing_exp, decision, e_in, shop, now_ms)
                elif e_in.revision > (existing_exp.revision or 0):
                    existing_exp.entry_date = e_in.entry_date or existing_exp.entry_date
                    existing_exp.category = e_in.category
                    existing_exp.amount_paisa = e_in.amount_paisa
                    existing_exp.paid_to = e_in.paid_to
                    existing_exp.payment_mode = e_in.payment_mode
                    existing_exp.remarks = e_in.remarks
                    existing_exp.is_void = e_in.is_void
                    existing_exp.void_reason = e_in.void_reason
                    existing_exp.revision = e_in.revision
                    existing_exp.is_deleted = e_in.is_deleted
                    existing_exp.sync_version += 1
                    existing_exp.updated_at = now_ms
                    existing_exp.server_seq = next_seq(shop)
                elif e_in.revision < (existing_exp.revision or 0):
                    existing_exp.server_seq = next_seq(shop)
                synced_expenses.append(e_id)
        else:
            new_exp = ExpenseEntry(
                id=e_id,
                shop_id=shop_id,
                entry_date=e_in.entry_date or now_ms,
                category=e_in.category,
                amount_paisa=e_in.amount_paisa,
                paid_to=e_in.paid_to,
                payment_mode=e_in.payment_mode,
                remarks=e_in.remarks,
                is_void=e_in.is_void,
                void_reason=e_in.void_reason,
                revision=e_in.revision,
                is_deleted=e_in.is_deleted,
                sync_version=1,
                created_at=now_ms,
                updated_at=now_ms,
                server_seq=next_seq(shop)
            )
            db.add(new_exp)
            synced_expenses.append(e_id)

    # 10. Sync eMandi 6R records
    for s_in in payload.six_r_entries:
        result = await db.execute(select(SixREntry).where(SixREntry.id == s_in.id))
        existing = result.scalars().first()
        data = s_in.model_dump(exclude={"id"})
        filed = s_in.serial_number if s_in.status == "ISSUED" else None
        if existing is None:
            data["other_serials"] = _other_serials(filed, s_in.other_serials)
            db.add(SixREntry(id=s_in.id, shop_id=shop_id, sync_version=1, created_at=now_ms,
                             updated_at=now_ms, server_seq=next_seq(shop), **data))
            synced_six_r.append(s_in.id)
        elif existing.shop_id == shop_id:
            current = existing.revision or 0
            issued = existing.status == "ISSUED"
            # An issued 6R cannot move back. An issued push wins even from an older revision.
            locked = issued and (s_in.status != "ISSUED" or s_in.is_deleted)
            portal_truth = s_in.status == "ISSUED" and not issued
            # A different serial on an issued lot is a second voucher: the first row stays, the serial is kept.
            second = issued and filed is not None and bool(existing.serial_number) and filed != existing.serial_number
            known = existing.other_serials
            if not locked and not second and (portal_truth or s_in.revision > current):
                for key, value in data.items():
                    setattr(existing, key, value)
                existing.revision = max(s_in.revision, current + 1) if portal_truth else s_in.revision
                existing.sync_version += 1
                existing.updated_at = now_ms
                existing.server_seq = next_seq(shop)
            elif locked or s_in.revision < current:
                existing.server_seq = next_seq(shop)  # send the server row back to this phone
            merged = _other_serials(existing.serial_number, known, s_in.other_serials, filed)
            if merged != existing.other_serials or second:
                existing.other_serials = merged
                existing.sync_version += 1
                existing.updated_at = now_ms
                existing.server_seq = next_seq(shop)
            synced_six_r.append(s_in.id)

    await db.commit()

    return SyncPushResponse(
        success=True,
        synced_parties=synced_parties,
        synced_deals=synced_deals,
        synced_transactions=synced_txs,
        synced_revisions=synced_revisions,
        synced_buy_entries=synced_buys,
        synced_sell_entries=synced_sells,
        synced_lend_entries=synced_lends,
        synced_lend_settlements=synced_lend_settlements,
        synced_expense_entries=synced_expenses,
        synced_six_r_entries=synced_six_r,
        conflicts=conflicts,
        server_sync_time=now_ms,
        server_seq=shop.last_seq or 0
    )

@router.get("/pull", response_model=SyncPullResponse, summary="Download changes after a server_seq cursor")
async def sync_pull(
    after_seq: int = Query(0, ge=0, description="Last server_seq this phone has applied"),
    limit: int = Query(500, ge=1, le=1000),
    current_user: dict = Depends(get_current_user_payload),
    db: AsyncSession = Depends(get_db),
):
    shop_id = current_user.get("shop_id")
    # Only seqs <= the committed last_seq: pushes commit last_seq with their rows under the shop lock,
    # so a push committing between the SELECTs below can't let a page jump over an unseen seq.
    max_seq = (await db.execute(select(ShopProfile.last_seq).where(ShopProfile.id == shop_id))).scalar() or 0
    # Each table's first `limit` rows after the cursor contain every row of the global first `limit`.
    kinds = (
        (Party, PartyResponse),
        (Deal, DealResponse),
        (CashTransaction, CashTransactionResponse),
        (EntryRevision, EntryRevisionResponse),
        (BuyEntry, BuyEntryResponse),
        (SellEntry, SellEntryResponse),
        (LendEntry, LendEntryResponse),
        (LendSettlement, LendSettlementResponse),
        (ExpenseEntry, ExpenseEntryResponse),
        (SixREntry, SixREntryResponse),
    )
    merged = []
    for model, schema in kinds:
        res = await db.execute(
            select(model).where(model.shop_id == shop_id, model.server_seq > after_seq,
                                model.server_seq <= max_seq)
            .order_by(model.server_seq.asc()).limit(limit + 1)
        )
        merged += [(row.server_seq, schema, row) for row in res.scalars().all()]
    merged.sort(key=lambda t: t[0])
    page = merged[:limit]

    out = {
        PartyResponse: [],
        DealResponse: [],
        CashTransactionResponse: [],
        EntryRevisionResponse: [],
        BuyEntryResponse: [],
        SellEntryResponse: [],
        LendEntryResponse: [],
        LendSettlementResponse: [],
        ExpenseEntryResponse: [],
        SixREntryResponse: [],
    }
    for _, schema, row in page:
        out[schema].append(schema.model_validate(row))
    return SyncPullResponse(
        after_seq=after_seq,
        next_seq=page[-1][0] if page else after_seq,
        has_more=len(merged) > limit,
        parties=out[PartyResponse],
        deals=out[DealResponse],
        transactions=out[CashTransactionResponse],
        revisions=out[EntryRevisionResponse],
        buy_entries=out[BuyEntryResponse],
        sell_entries=out[SellEntryResponse],
        lend_entries=out[LendEntryResponse],
        lend_settlements=out[LendSettlementResponse],
        expense_entries=out[ExpenseEntryResponse],
        six_r_entries=out[SixREntryResponse],
        server_sync_time=int(time.time() * 1000),
    )
