"""Devices, refresh-token families, and auth_events for OTP login.

Revision ID: 0004_auth_otp
Revises: 0003_six_r_entries
Create Date: 2026-11-30

Nullable columns only. Existing users and refresh tokens stay valid.
phone_hash and ip_hash store HMAC-SHA256 hex, never a phone, an IP, an OTP, or an MPIN.

"""
import uuid
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = "0004_auth_otp"
down_revision: Union[str, Sequence[str], None] = "0003_six_r_entries"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    with op.batch_alter_table("users", schema=None) as batch_op:
        batch_op.add_column(sa.Column("phone_verified_at", sa.BigInteger(), nullable=True))

    with op.batch_alter_table("refresh_tokens", schema=None) as batch_op:
        batch_op.add_column(sa.Column("device_id", sa.String(length=64), nullable=True))
        batch_op.add_column(sa.Column("family_id", sa.String(), nullable=True))
        batch_op.add_column(sa.Column("last_used_at", sa.BigInteger(), nullable=True))
        batch_op.add_column(sa.Column("revoked_reason", sa.String(length=32), nullable=True))
        batch_op.create_index("ix_refresh_tokens_device_id", ["device_id"], unique=False)
        batch_op.create_index("ix_refresh_tokens_family_id", ["family_id"], unique=False)

    _backfill_refresh_families()

    op.create_table(
        "devices",
        sa.Column("id", sa.String(), nullable=False),
        sa.Column("user_id", sa.String(), nullable=False),
        sa.Column("device_id", sa.String(length=64), nullable=False),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        sa.Column("last_seen_at", sa.BigInteger(), nullable=True),
        sa.Column("last_login_at", sa.BigInteger(), nullable=True),
        sa.Column("mpin_fail_count", sa.Integer(), server_default="0", nullable=False),
        sa.Column("trusted_at", sa.BigInteger(), nullable=True),
        sa.Column("otp_required_at", sa.BigInteger(), nullable=True),
        sa.Column("revoked_at", sa.BigInteger(), nullable=True),
        sa.Column("revoked_reason", sa.String(length=32), nullable=True),
        sa.Column("app_version", sa.String(length=32), nullable=True),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"]),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("user_id", "device_id", name="uq_devices_user_device"),
    )
    with op.batch_alter_table("devices", schema=None) as batch_op:
        batch_op.create_index("ix_devices_user_id", ["user_id"], unique=False)

    op.create_table(
        "auth_events",
        sa.Column("id", sa.String(), nullable=False),
        sa.Column("user_id", sa.String(), nullable=True),
        sa.Column("phone_hash", sa.String(length=64), nullable=True),
        sa.Column("event", sa.String(length=32), nullable=False),
        sa.Column("purpose", sa.String(length=32), nullable=True),
        sa.Column("channel", sa.String(length=16), nullable=True),
        sa.Column("wamid", sa.String(), nullable=True),
        sa.Column("status", sa.String(length=32), nullable=True),
        sa.Column("error_code", sa.String(length=64), nullable=True),
        sa.Column("ip_hash", sa.String(length=64), nullable=True),
        sa.Column("device_id", sa.String(length=64), nullable=True),
        sa.Column("app_version", sa.String(length=32), nullable=True),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"]),
        sa.PrimaryKeyConstraint("id"),
    )
    with op.batch_alter_table("auth_events", schema=None) as batch_op:
        batch_op.create_index("ix_auth_events_user_id", ["user_id"], unique=False)
        batch_op.create_index("ix_auth_events_phone_hash", ["phone_hash"], unique=False)
        batch_op.create_index("ix_auth_events_created_at", ["created_at"], unique=False)

    op.create_table(
        "whatsapp_webhook_dedupe",
        sa.Column("id", sa.String(), nullable=False),
        sa.Column("wamid", sa.String(), nullable=False),
        sa.Column("status", sa.String(length=32), nullable=False),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("wamid", "status", name="uq_whatsapp_webhook_dedupe_wamid_status"),
    )


def _backfill_refresh_families() -> None:
    """One family id per refresh row that predates this migration."""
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
    op.drop_table("whatsapp_webhook_dedupe")

    with op.batch_alter_table("auth_events", schema=None) as batch_op:
        batch_op.drop_index("ix_auth_events_created_at")
        batch_op.drop_index("ix_auth_events_phone_hash")
        batch_op.drop_index("ix_auth_events_user_id")
    op.drop_table("auth_events")

    with op.batch_alter_table("devices", schema=None) as batch_op:
        batch_op.drop_index("ix_devices_user_id")
    op.drop_table("devices")

    with op.batch_alter_table("refresh_tokens", schema=None) as batch_op:
        batch_op.drop_index("ix_refresh_tokens_family_id")
        batch_op.drop_index("ix_refresh_tokens_device_id")
        batch_op.drop_column("revoked_reason")
        batch_op.drop_column("last_used_at")
        batch_op.drop_column("family_id")
        batch_op.drop_column("device_id")

    with op.batch_alter_table("users", schema=None) as batch_op:
        batch_op.drop_column("phone_verified_at")
