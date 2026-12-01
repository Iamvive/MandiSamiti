# Handoff: build OTP S4 (new Claude Code session)

You build this yourself. Do not hand it to Antigravity or another AI.

## State (2026-12-01)

- Worktree: `/Users/appworx/Desktop/ms-otp-s2-wt`
- Branch: `claude/otp-s4`, local only, from `feature/otp-login` (`aaae4cf`)
- Plan commit: `d336701`. No product code yet. Nothing in the plan has been run.
- This handoff file is not committed. Commit it with Task 1.
- `vaults/Vivek-K/wiki/hot.md` still lists the old S4 questions. They are answered below. Do not ask them again.

## Read first

1. `CLAUDE.md` in the worktree (repo rules)
2. `docs/superpowers/plans/2026-12-01-otp-s4-enforcement.md`
3. `docs/auth-otp-contract.md`

Read the plan one task at a time. It is over 1,300 lines.

## Do

Run Tasks 1 to 8 in order with `superpowers:executing-plans`, inline, without subagents unless Vivek asks. For each task: write the tests, see them fail, implement, run them, tick the checkboxes, commit locally.

From `backend/`:

```bash
PYTHONPATH=. /Users/appworx/Desktop/Vivek-K/projects/MandiSamiti/backend/.venv/bin/python -m pytest
```

Baseline: 369 passed, 1 skipped. One Alembic head: `0006_six_r_other_serials`.

## Decisions (confirmed by Vivek, do not change)

- With `OTP_MODE` not `off`, a session ends 30 days after sign-in. A refresh never extends it.
- Device trust lasts 30 days from `trusted_at`. Signing in after that needs OTP plus MPIN, enforced in `required` mode. In `optional`, MPIN alone still works.
- The app locks only when the server rejects the session, and keeps local entries. This is a later app slice, not part of this build.
- `OTP_MODE=off` keeps today's behaviour and stays the default.
- A phone is trusted only after an OTP.
- A mistyped MPIN keeps the `login_pass` until the fifth wrong try.
- An MPIN reset clears the 24 hour lock.

## Limits

- Backend only. No app code.
- No new Alembic revision, no edits to `0001` to `0006`, no new dependency.
- No deploy and no server access.
- No push, PR or merge without Vivek's yes. The PR targets `feature/otp-login`.
- No `hot.md` or submodule pointer change until the feature is tested and Vivek approves it.
- Never print secrets.
- Ask one question at a time. If the plan's code does not match the branch, or a test cannot pass as written, stop and ask.

## Done means

- Full backend pytest run, with the real numbers reported, and one Alembic head.
- Diff from `d336701` reviewed for pass reuse, refresh reuse, session expiry, revoke paths and `off` mode behaviour.
- `PROGRESS.md`, `FEATURES.json` (OTP status `failing`) and the `docs/STATUS.md` row updated as Task 8 says.
- Report lists the commits, any deviation from the plan and what is unverified: Postgres, real Redis, real WhatsApp, device, deploy.

## Next session (updated 2026-12-01, after the merge)

Worktree `/Users/appworx/Desktop/ms-otp-s2-wt`, branch `claude/otp-s4`. PR #83 is merged into `feature/otp-login` (`37d99ce`).

Done:

- Tasks 1 to 8 and the parallel MPIN guess fix.
- A pass works only on the device that did the OTP (`backend/app/core/auth_pass.py`).
- A replay removes device trust only when it ends a live session (`backend/app/core/session_revoke.py`).
- Vivek decided to leave the valid pass limit as it is: the phone lock (10 in 24 hours) is the only bound.
- Staging and prod refuse `SESSION_DAYS=0` (`backend/app/config.py`). No review point is left.
- Backend pytest 412 passed, 1 skipped. One head `0006_six_r_other_serials`.

Integration checks ran 2026-12-01 19:55 IST (details in `PROGRESS.md`). Vivek chose Colima and Docker. Containers `ms-otp-pg` (port 55432) and `ms-otp-redis` (port 56379) exist; start with `colima start`, then `docker start ms-otp-pg ms-otp-redis`. The harness was in a session scratchpad and may be gone.

Open, not fixed:

- Mixed `/sync/push` fails on Postgres with a foreign key error, on this branch and `main`. The app sends one kind per request, so it is not affected today.
- `tests/test_migrations.py` Postgres test builds `+psycopg22` from a `+asyncpg` URL.
- 20 tests and 4 test setups seed no parent rows, so they only pass on SQLite.

After that, still open: the app screens slice and deploy preparation.

Unverified: real WhatsApp, device, deploy, client IP behind Docker.

Before a deploy: an env file with `DEVICE_TRUST_DAYS=180` overrides the new default of 30.

No `hot.md` or submodule pointer change until Vivek tests and approves.
