import os
import tempfile
from alembic import command
from alembic.config import Config
from sqlalchemy import create_engine, inspect

from app.database import Base
import app.models  # noqa: F401 - ensure all models are registered in Base.metadata


def test_alembic_upgrade_and_downgrade():
    """Verify that Alembic migrations upgrade an empty database to match Base.metadata

    exactly, and that downgrade back to base drops all tables.
    """
    with tempfile.NamedTemporaryFile(suffix=".db", delete=False) as tmp:
        db_path = tmp.name

    try:
        url = f"sqlite+aiosqlite:///{db_path}"
        # Locate alembic.ini relative to this test file
        backend_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
        ini_path = os.path.join(backend_dir, "alembic.ini")
        cfg = Config(ini_path)
        cfg.set_main_option("script_location", os.path.join(backend_dir, "migrations"))
        cfg.set_main_option("sqlalchemy.url", url)

        # 1. Upgrade from empty to head
        command.upgrade(cfg, "head")

        # 2. Inspect created tables and columns
        sync_engine = create_engine(f"sqlite:///{db_path}")
        try:
            inspector = inspect(sync_engine)
            actual_tables = set(inspector.get_table_names())
            actual_tables.discard("alembic_version")

            expected_tables = set(Base.metadata.tables.keys())
            assert actual_tables == expected_tables, (
                f"Tables mismatch.\nExpected: {expected_tables}\nActual: {actual_tables}"
            )

            for table_name in expected_tables:
                actual_cols = {col["name"] for col in inspector.get_columns(table_name)}
                expected_cols = {col.name for col in Base.metadata.tables[table_name].columns}
                assert actual_cols == expected_cols, (
                    f"Columns mismatch in table '{table_name}'.\n"
                    f"Missing in DB: {expected_cols - actual_cols}\n"
                    f"Unexpected in DB: {actual_cols - expected_cols}"
                )

            # Explicitly verify new pilot columns are present in DB
            settlement_cols = {col["name"] for col in inspector.get_columns("lend_settlements")}
            assert "principal_paisa" in settlement_cols
            assert "interest_paisa" in settlement_cols
            assert "calculated_interest_paisa" in settlement_cols

            buy_cols = {col["name"] for col in inspector.get_columns("buy_entries")}
            assert "slip_no" in buy_cols

            sell_cols = {col["name"] for col in inspector.get_columns("sell_entries")}
            assert "slip_no" in sell_cols

            lend_cols = {col["name"] for col in inspector.get_columns("lend_entries")}
            assert "slip_no" in lend_cols
            assert {"direction", "kind", "receiver_name", "receiver_phone"} <= lend_cols

            tx_cols = {col["name"] for col in inspector.get_columns("cash_transactions")}
            assert {"source_entry_type", "source_entry_id", "lend_id"} <= tx_cols

            assert "is_khaate" in buy_cols
            assert "is_khaate" in sell_cols

            party_cols = {col["name"] for col in inspector.get_columns("parties")}
            assert {"gstin", "mandi_license"} <= party_cols
        finally:
            sync_engine.dispose()

        # 3. Downgrade back to base
        command.downgrade(cfg, "base")

        sync_engine_post = create_engine(f"sqlite:///{db_path}")
        try:
            inspector_post = inspect(sync_engine_post)
            post_downgrade_tables = set(inspector_post.get_table_names())
            post_downgrade_tables.discard("alembic_version")
            assert len(post_downgrade_tables) == 0, (
                f"Tables remained after downgrade to base: {post_downgrade_tables}"
            )
        finally:
            sync_engine_post.dispose()
    finally:
        if os.path.exists(db_path):
            os.remove(db_path)


def test_0004_auth_otp_upgrade_and_downgrade_keeps_user_rows():
    """0003 adds nullable columns and new tables, and downgrade restores 0002 without deleting users."""
    from sqlalchemy import text

    with tempfile.NamedTemporaryFile(suffix=".db", delete=False) as tmp:
        db_path = tmp.name
    try:
        backend_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
        cfg = Config(os.path.join(backend_dir, "alembic.ini"))
        cfg.set_main_option("script_location", os.path.join(backend_dir, "migrations"))
        cfg.set_main_option("sqlalchemy.url", f"sqlite+aiosqlite:///{db_path}")
        command.upgrade(cfg, "0003_six_r_entries")
        eng = create_engine(f"sqlite:///{db_path}")
        with eng.begin() as conn:
            conn.execute(text(
                "INSERT INTO users (id, phone_number, name) VALUES ('user-1', '9876543210', 'Ramesh')"
            ))
            conn.execute(text(
                "INSERT INTO refresh_tokens (jti, user_id, expires_at) "
                "VALUES ('jti-1', 'user-1', 9999999999999)"
            ))
        eng.dispose()
        command.upgrade(cfg, "0004_auth_otp")
        eng = create_engine(f"sqlite:///{db_path}")
        insp = inspect(eng)
        assert "devices" in insp.get_table_names()
        assert "auth_events" in insp.get_table_names()
        assert "phone_verified_at" in {col["name"] for col in insp.get_columns("users")}
        refresh_cols = {col["name"] for col in insp.get_columns("refresh_tokens")}
        assert {"device_id", "family_id", "last_used_at", "revoked_reason"} <= refresh_cols
        device_cols = {col["name"] for col in insp.get_columns("devices")}
        assert {
            "id", "user_id", "device_id", "created_at", "last_seen_at", "last_login_at",
            "mpin_fail_count", "trusted_at", "otp_required_at", "revoked_at",
            "revoked_reason", "app_version",
        } <= device_cols
        event_cols = {col["name"] for col in insp.get_columns("auth_events")}
        assert {
            "id", "user_id", "phone_hash", "event", "purpose", "channel", "wamid",
            "status", "error_code", "ip_hash", "device_id", "app_version", "created_at",
        } <= event_cols
        with eng.connect() as conn:
            assert conn.execute(text("SELECT phone_verified_at FROM users WHERE id='user-1'")).scalar() is None
            family = conn.execute(text(
                "SELECT device_id, family_id, revoked_reason FROM refresh_tokens WHERE jti='jti-1'"
            )).one()
            assert family[0] is None and family[2] is None
            assert isinstance(family[1], str) and len(family[1]) >= 8
            assert "whatsapp_webhook_dedupe" in insp.get_table_names()
        eng.dispose()
        command.downgrade(cfg, "0003_six_r_entries")
        eng = create_engine(f"sqlite:///{db_path}")
        insp = inspect(eng)
        names = set(insp.get_table_names())
        assert "devices" not in names and "auth_events" not in names
        assert "whatsapp_webhook_dedupe" not in names
        assert "phone_verified_at" not in {col["name"] for col in insp.get_columns("users")}
        assert "family_id" not in {col["name"] for col in insp.get_columns("refresh_tokens")}
        with eng.connect() as conn:
            assert conn.execute(text("SELECT phone_number FROM users WHERE id='user-1'")).scalar() == "9876543210"
            assert conn.execute(text("SELECT jti FROM refresh_tokens WHERE jti='jti-1'")).scalar() == "jti-1"
        eng.dispose()
        command.upgrade(cfg, "head")
        eng = create_engine(f"sqlite:///{db_path}")
        insp = inspect(eng)
        assert "auth_events" in insp.get_table_names()
        with eng.connect() as conn:
            assert conn.execute(text("SELECT phone_number FROM users WHERE id='user-1'")).scalar() == "9876543210"
        eng.dispose()
    finally:
        if os.path.exists(db_path):
            os.remove(db_path)


def test_baseline_udhaar_defaults_on_insert():
    """A fresh baseline stores GIVEN/LOAN and a null lend link when those columns are omitted."""
    from sqlalchemy import text

    with tempfile.NamedTemporaryFile(suffix=".db", delete=False) as tmp:
        db_path = tmp.name
    try:
        backend_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
        cfg = Config(os.path.join(backend_dir, "alembic.ini"))
        cfg.set_main_option("script_location", os.path.join(backend_dir, "migrations"))
        cfg.set_main_option("sqlalchemy.url", f"sqlite+aiosqlite:///{db_path}")
        command.upgrade(cfg, "head")
        eng = create_engine(f"sqlite:///{db_path}")
        with eng.begin() as conn:
            conn.execute(text(
                "INSERT INTO lend_entries (id, shop_id, party_id) VALUES ('old-lend', 'shop-a', 'party-a')"
            ))
            conn.execute(text(
                "INSERT INTO cash_transactions (id, shop_id, transaction_type, amount_paisa) "
                "VALUES ('old-tx', 'shop-a', 'JAMA_RECEIVED', 100)"
            ))
        with eng.connect() as conn:
            lend = conn.execute(text(
                "SELECT direction, kind, receiver_name, receiver_phone FROM lend_entries WHERE id='old-lend'"
            )).one()
            assert tuple(lend) == ("GIVEN", "LOAN", None, None)
            assert conn.execute(text("SELECT lend_id FROM cash_transactions WHERE id='old-tx'")).scalar() is None
        eng.dispose()
    finally:
        if os.path.exists(db_path):
            os.remove(db_path)
