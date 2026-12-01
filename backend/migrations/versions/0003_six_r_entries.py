"""Add six_r_entries table for eMandi 6R records.

Revision ID: 0003_six_r_entries
Revises: 0002_analytics_events
Create Date: 2026-11-30
"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = "0003_six_r_entries"
down_revision: Union[str, Sequence[str], None] = "0002_analytics_events"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

TEXT_COLUMNS = (
    "buy_entry_id", "lot_id", "farmer_id", "trade_mandi", "seller_details", "seller_mobile",
    "district", "crop_name", "crop_code", "variety_code", "variety_name", "grade_code",
)
AMOUNT_COLUMNS = ("weight_grams", "rate_paisa_per_quintal", "mandi_fee_paisa", "cess_paisa")


def upgrade() -> None:
    op.create_table(
        "six_r_entries",
        sa.Column("id", sa.String(), nullable=False),
        sa.Column("shop_id", sa.String(), nullable=False),
        sa.Column("status", sa.String(length=10), nullable=False),
        *[sa.Column(name, sa.String(), nullable=False) for name in TEXT_COLUMNS],
        *[sa.Column(name, sa.BigInteger(), nullable=False) for name in AMOUNT_COLUMNS],
        sa.Column("serial_number", sa.String(), nullable=True),
        sa.Column("other_serials", sa.String(), server_default="", nullable=False),
        sa.Column("sent_at", sa.BigInteger(), nullable=True),
        sa.Column("issued_at", sa.BigInteger(), nullable=True),
        sa.Column("revision", sa.Integer(), nullable=True),
        sa.Column("is_deleted", sa.Integer(), nullable=True),
        sa.Column("sync_version", sa.Integer(), nullable=True),
        sa.Column("server_seq", sa.BigInteger(), server_default="0", nullable=False),
        sa.Column("created_at", sa.BigInteger(), nullable=True),
        sa.Column("updated_at", sa.BigInteger(), nullable=True),
        sa.ForeignKeyConstraint(["shop_id"], ["shop_profiles.id"]),
        sa.PrimaryKeyConstraint("id"),
    )
    for column in ("shop_id", "server_seq", "created_at"):
        op.create_index(f"ix_six_r_entries_{column}", "six_r_entries", [column])


def downgrade() -> None:
    op.drop_table("six_r_entries")
