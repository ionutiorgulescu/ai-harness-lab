# 0019. Runs are hidden from the list, never deleted

- **Status:** Accepted
- **Date:** 2026-12-11

## Context

The runs list grows with every question, and a person wants to clear it. But a run is also the
record of what the agent did: its events say which tools ran, which calls a rule held, and who
approved or denied them (ADR 0017). Paper orders point at the calls that placed them (ADR 0018).
Deleting a run would leave a position in the account with no record of who approved it.

## Decision

- **`DELETE /runs/{id}` hides the run** (204): it sets `runs.hidden_at`, and `GET /runs` leaves
  hidden runs out. Like a soft delete (TypeORM's `@DeleteDateColumn`), but the run stays readable
  by its id, with `hiddenAt`, so an old link still opens it.
- **Only a finished run.** A run that is queued, running or waiting for approval is a 409: cancel
  it first. The check is in the update itself, so a worker can't move the run on in between.
- **Hiding is idempotent:** a second call keeps the first time.
- There is no un-hide for now; the column can be cleared by hand.

## Consequences

- The console can offer an × on each run without risking the audit trail.
- Hidden runs still take space; a later retention job could delete old ones, together with their
  events, once nothing points at them.
