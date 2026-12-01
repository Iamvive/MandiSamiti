"""Add six_r_entries.other_serials where the edit of 0003 never ran.

Revision ID: 0006_six_r_other_serials
Revises: 0005_webhook_dedupe
Create Date: 2026-12-01

#78 added the column inside 0003, so a database already past 0003 lacks it.
Downgrade keeps the column, because it belongs to 0003.

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "0006_six_r_other_serials"
down_revision: Union[str, Sequence[str], None] = "0005_webhook_dedupe"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    columns = {c["name"] for c in sa.inspect(op.get_bind()).get_columns("six_r_entries")}
    if "other_serials" not in columns:
        op.add_column(
            "six_r_entries",
            sa.Column("other_serials", sa.String(), server_default="", nullable=False),
        )


def downgrade() -> None:
    pass
