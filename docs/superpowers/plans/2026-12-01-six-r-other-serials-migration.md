# 0006 `six_r_entries.other_serials` Repair Migration Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every database that upgrades to head has `six_r_entries.other_serials`, including one stamped `0003` before the column existed.

**Architecture:** A new revision `0006_six_r_other_serials` on top of `0005_webhook_dedupe` adds the column only when it is missing. `0003` to `0005` stay unchanged, so Alembic keeps one head.

**Tech Stack:** Alembic, SQLAlchemy, pytest, SQLite (Postgres in deployments).

## Root cause

`fc9a2a0` (#78) added the column by editing `0003_six_r_entries` after `52ab941` had published that revision. Alembic does not rerun an applied revision. The model `SixREntry` selects the column, so a database without it fails on 6R sync (read from the code, not run).

Evidence (2026-12-01, SQLite, scratch copy of `dab29e7`):

- `0003` from `52ab941`, then upgrade to head with current code: version `0005_webhook_dedupe`, no `other_serials`.
- Same database with the `0006` below: column present. A fresh database also reaches head.
- The test below: 1 failed, 5 passed, 1 skipped without `0006`; 6 passed, 1 skipped with it.

Server state:

- Staging: `PROGRESS.md` on `docs/6r-staging-sync` records `0002` before the deploy of `882100c`, which contains the edit. So staging should have the column. Not rechecked on the server.
- Production: unknown.

## Rejected options

- New revision directly after `0003` on `main`: needs `0004_auth_otp` repointed (databases already at `0004` or `0005` would skip it) or leaves two heads.
- Reverting the `0003` edit: changes a published revision a second time and fixes nothing, since `0006` already handles both schemas.

## Global Constraints

- Do not edit `0001` to `0005`.
- One Alembic head after the change: `0006_six_r_other_serials`.
- Branch from `origin/feature/otp-login` (`dab29e7`); PR base is `feature/otp-login`.
- Ask Vivek before pushing and before merging. No deploy.

## Task 1: Repair migration

**Files:**
- Create: `backend/migrations/versions/0006_six_r_other_serials.py`
- Modify: `backend/tests/test_migrations.py` (append one test)
- Modify: `PROGRESS.md`, `FEATURES.json` (`emandi-6r-autofill` evidence), `docs/STATUS.md`

**Interfaces:**
- Consumes: `_alembic_config(db_url: str)` in `test_migrations.py`; revision `0005_webhook_dedupe`.
- Produces: revision `0006_six_r_other_serials`.

- [x] **Step 1: Create the branch** (in `~/Desktop/ms-otp-s2-wt`)

```bash
git fetch origin && git switch -c claude/otp-0006-six-r-other-serials origin/feature/otp-login
```

- [x] **Step 2: Write the failing test** (append to `backend/tests/test_migrations.py`)

```python
def test_0006_adds_other_serials_to_a_database_stamped_before_the_0003_edit():
    """#78 added other_serials by editing 0003, so a database already past 0003 never got it."""
    from sqlalchemy import text

    row = dict.fromkeys(
        ("id", "shop_id", "status", "buy_entry_id", "lot_id", "farmer_id", "trade_mandi",
         "seller_details", "seller_mobile", "district", "crop_name", "crop_code",
         "variety_code", "variety_name", "grade_code"), "x")
    row.update(dict.fromkeys(("weight_grams", "rate_paisa_per_quintal", "mandi_fee_paisa", "cess_paisa"), 0))

    with tempfile.NamedTemporaryFile(suffix=".db", delete=False) as tmp:
        db_path = tmp.name
    try:
        cfg = _alembic_config(f"sqlite+aiosqlite:///{db_path}")
        command.upgrade(cfg, "0005_webhook_dedupe")
        eng = create_engine(f"sqlite:///{db_path}")
        with eng.begin() as conn:
            conn.execute(text("ALTER TABLE six_r_entries DROP COLUMN other_serials"))
            conn.execute(text(
                f"INSERT INTO six_r_entries ({', '.join(row)}) VALUES ({', '.join(':' + k for k in row)})"
            ), row)
        eng.dispose()
        command.upgrade(cfg, "head")
        eng = create_engine(f"sqlite:///{db_path}")
        with eng.connect() as conn:
            assert conn.execute(text("SELECT id, other_serials FROM six_r_entries")).all() == [("x", "")]
        eng.dispose()
        command.downgrade(cfg, "0005_webhook_dedupe")
        command.upgrade(cfg, "head")
    finally:
        if os.path.exists(db_path):
            os.remove(db_path)
```

- [x] **Step 3: Run it and see it fail** (in `backend/`)

```bash
PYTHONPATH=. /Users/appworx/Desktop/Vivek-K/projects/MandiSamiti/backend/.venv/bin/python -m pytest tests/test_migrations.py -q
```

Expected: 1 failed (`no such column: other_serials`).

- [x] **Step 4: Add `backend/migrations/versions/0006_six_r_other_serials.py`**

```python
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
```

- [x] **Step 5: Run the full backend suite and check the head**

```bash
PY=/Users/appworx/Desktop/Vivek-K/projects/MandiSamiti/backend/.venv/bin/python
PYTHONPATH=. $PY -m pytest tests -q
PYTHONPATH=. $PY -m alembic heads
```

Expected: 369 passed, 1 skipped; one head, `0006_six_r_other_serials`.

- [x] **Step 6: Record evidence** in `PROGRESS.md`, `FEATURES.json` and `docs/STATUS.md`, with Postgres, server state, device and deploy listed as unverified.

- [x] **Step 7: Commit locally, then ask Vivek before pushing** (2026-12-01: `8efc4a4`, merged as #82 `deb9180`)

```bash
git add backend/migrations/versions/0006_six_r_other_serials.py backend/tests/test_migrations.py PROGRESS.md FEATURES.json docs/STATUS.md docs/superpowers/plans/2026-12-01-six-r-other-serials-migration.md
git commit -m "fix(6r): add other_serials to databases stamped before the 0003 edit" -m "Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

## Before any production deploy (needs Vivek's OK, read only)

`main` does not get `0006` until `feature/otp-login` merges. On the production database:

```sql
select version_num from alembic_version;
select column_name from information_schema.columns
 where table_name = 'six_r_entries' and column_name = 'other_serials';
```

| Result | Meaning |
|---|---|
| Version `0001` or `0002` | The current `0003` creates the column. Nothing extra needed. |
| `0003` or later, column returned | Fine. |
| `0003` or later, no column | Deploy only code that includes `0006`. |
| `0008_udhaar_fields` | Stamp `0001_baseline` first (`backend/migrations/README.md`). |

**Result, 2026-12-01 (read only):** none of the rows above apply. Production has no `alembic_version` table and no `six_r_entries`; it holds only `cash_transactions`, `deals`, `parties`, `shop_profiles`, `users`. Production was never released to end users (Vivek, 2026-12-01), so at first release it starts from an empty database; no data migration (see `PROGRESS.md`).

## Unverified

Postgres upgrade to `0006` (no local server or Docker), device, deploy. Staging checked read only on 2026-12-01: version `0003_six_r_entries`, column present.
