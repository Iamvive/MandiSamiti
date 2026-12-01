"""Webhook dedupe table and a family id for every existing refresh token.

Revision ID: 0005_webhook_dedupe
Revises: 0004_auth_otp
Create Date: 2026-12-01

0004 already landed, so a database stamped there never runs edits to that file.
This revision adds whatsapp_webhook_dedupe and fills null family_id values.
Downgrade drops the table. Backfilled family ids stay, because the column belongs to 0004.

"""
import uuid
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "0005_webhook_dedupe"
down_revision: Union[str, Sequence[str], None] = "0004_auth_otp"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    # The #76 edit of 0004 created this table (no index) on some databases. Keep it and its rows.
    if not sa.inspect(op.get_bind()).has_table("whatsapp_webhook_dedupe"):
        op.create_table(
            "whatsapp_webhook_dedupe",
            sa.Column("id", sa.String(), nullable=False),
            sa.Column("wamid", sa.String(), nullable=False),
            sa.Column("status", sa.String(length=32), nullable=False),
            sa.Column("created_at", sa.BigInteger(), nullable=False),
            sa.PrimaryKeyConstraint("id"),
            sa.UniqueConstraint("wamid", "status", name="uq_whatsapp_webhook_dedupe_wamid_status"),
        )
    op.create_index(
        "ix_whatsapp_webhook_dedupe_created_at",
        "whatsapp_webhook_dedupe",
        ["created_at"],
        unique=False,
        if_not_exists=True,
    )
    bind = op.get_bind()
    rows = bind.execute(sa.text("SELECT jti FROM refresh_tokens WHERE family_id IS NULL")).fetchall()
    for row in rows:
        bind.execute(
            sa.text(
                "UPDATE refresh_tokens SET family_id = :family_id "
                "WHERE jti = :jti AND family_id IS NULL"
            ),
            {"family_id": str(uuid.uuid4()), "jti": row[0]},
        )


def downgrade() -> None:
    op.drop_index("ix_whatsapp_webhook_dedupe_created_at", table_name="whatsapp_webhook_dedupe")
    op.drop_table("whatsapp_webhook_dedupe")
