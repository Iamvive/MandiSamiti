# Handoff: fix the mixed sync push and the Postgres migration test

Vivek approved both fixes on 2026-12-01. Nothing is fixed yet and no branch exists.

## Setup

- Repo: `/Users/appworx/Desktop/Vivek-K/projects/MandiSamiti`
- New worktree and branch from `origin/main` (was `4676137`), for example:
  `git worktree add /Users/appworx/Desktop/ms-sync-fk-wt -b claude/sync-push-fk origin/main`
- Tests, from `backend/`:
  `PYTHONPATH=. /Users/appworx/Desktop/Vivek-K/projects/MandiSamiti/backend/.venv/bin/python -m pytest`
- Run the suite once before changing anything to get the baseline on `main`.

## Bug 1: mixed `/sync/push` fails on Postgres

One request holding a new parent row and its child rows raises `ForeignKeyViolationError`. Seen on `origin/main` and `claude/otp-s4`. The app is not affected today: `SyncEngine.kt` sends one kind per request, parents first.

Likely cause, not proven: `app/database.py` sets `autoflush=False`, so all inserts flush at commit, and `app/models` declares no `relationship()` from child rows to `Party`, `Deal` or `LendEntry`. All 8 cases passed with `autoflush=True`.

Fix to try: `await db.flush()` in `sync_push` (`backend/app/api/v1/endpoints/sync.py`) after the parties, deals and lend entries sections. One commit at the end stays, so the push stays atomic.

Test first. The sessionmaker must use `autoflush=False` (the one in `tests/conftest.py` does not). Postgres is not needed if the test engine runs `PRAGMA foreign_keys=ON` on connect (not yet tried). Use the `client`, `auth_headers` and `buy_payload` fixtures and expect 200.

```python
FARMER = {"id": "farmer-1", "name": "F", "role": "FARMER"}
BUYER = {"id": "buyer-1", "name": "B", "role": "BUYER"}
DEAL = {"id": "deal-1", "farmer_id": "farmer-1", "commodity": "wheat"}
TX = {"id": "tx-1", "transaction_type": "UDHAR_GIVEN", "amount_paisa": 100,
      "party_id": "farmer-1", "deal_id": "deal-1"}
SELL = {"id": "sell-1", "buyer_id": "buyer-1", "commodity_id": "wheat"}
LEND = {"id": "lend-1", "party_id": "farmer-1"}
SETTLE = {"id": "ls-1", "lend_id": "lend-1"}
```

| Case | Rows in the one push | Result on Postgres before the fix |
|---|---|---|
| party_buy | FARMER, buy_payload | fails |
| party_sell | BUYER, SELL | fails |
| party_lend | FARMER, LEND | fails |
| party_deal | FARMER, DEAL | fails |
| party_tx | FARMER, TX without deal_id | passes |
| deal_tx | FARMER, DEAL, TX | fails |
| lend_settlement | FARMER, LEND, SETTLE | fails |
| everything | all of the above | fails |

## Bug 2: Postgres migration test builds a bad URL

`test_0005_webhook_dedupe_and_family_backfill_on_postgres` in `backend/tests/test_migrations.py` chains two `replace` calls, so `+asyncpg` becomes `+psycopg22`. One option: `re.sub(r"\+(asyncpg|psycopg)\b", "+psycopg2", url)`.

## Verify on Postgres

- `colima start`, then `docker start ms-otp-pg ms-otp-redis`. Postgres is `127.0.0.1:55432`, user `postgres`, trust auth, test data only. `colima stop` afterwards.
- The project venv lacks `psycopg2`: `pip install --target <temp dir> psycopg2-binary` and add that folder to `PYTHONPATH`.
- Migration test: create an empty database, set `TEST_POSTGRES_URL=postgresql+asyncpg://postgres@127.0.0.1:55432/<db>`, run `pytest tests/test_migrations.py -k postgres`.
- The throwaway harness that points the suite at Postgres is in `/private/tmp/claude-501/-Users-appworx-Desktop-Vivek-K/66f0904f-8ec5-4afc-ad32-527276c8c839/scratchpad/harness/` (`-p realstores`, `test_probe_sync.py`). It may be gone.

## Limits

- Only these two fixes. The 20 tests and 4 setups that seed no parent rows are not part of this.
- No push, PR, merge or deploy without Vivek's yes. No `hot.md` or submodule pointer change.
- Never print secrets. Ask one question at a time.

## Done means

- New tests seen failing, then passing. Full backend run with the real numbers.
- The 8 cases and the migration test pass on Postgres.
- `PROGRESS.md`, `FEATURES.json` (`sync-push-mixed-kinds-postgres`) and `docs/STATUS.md` updated. That feature entry exists only in local commit `89cf258` on `claude/otp-s4`, so on the new branch add it at the end with the same id, and expect a merge conflict later.
