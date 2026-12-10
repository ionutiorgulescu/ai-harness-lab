# 0013. The run queue is a table in Postgres

- **Status:** Accepted
- **Date:** 2026-12-10

## Context

A research run is a series of pieces: one model call or one tool call each (block 4.1). After
each piece the run's state is saved, and the next piece has to be picked up by a worker, in this
process or, after a crash or restart, in another one. Model calls take up to several minutes on
local hardware, and a run may later wait hours for a human approval (block 4.2).

ADR 0002 had one BullMQ job per step; the move to a Java service (ADR 0008) left the transport
open. The candidates were a job table in Postgres, read with `SELECT … FOR UPDATE SKIP LOCKED`,
and a message broker: RabbitMQ, or SQS through the LocalStack container we already have for
block 5.1 (ADR 0006).

The deciding point is that **saving a piece and queueing the next one must happen together.**
With a broker they are two writes to two systems. A crash between them either leaves a run
saved with nothing queued, stuck forever, or queues a piece for a state that was never saved.
The usual fix is a transactional outbox: write the message to a Postgres table in the same
transaction, and have a relay copy it to the broker. That is a job table plus a broker plus a
relay.

What a broker gives for free, and what it costs here:

| Need                           | SQS                                          | Postgres job table                         |
| ------------------------------ | -------------------------------------------- | ------------------------------------------ |
| Save and queue atomically      | No: needs an outbox table and a relay        | Yes: one transaction                       |
| One worker per job             | Visibility timeout                           | A lease column, claimed with `SKIP LOCKED` |
| Heartbeat for long model calls | `ChangeMessageVisibility`                    | Extend the lease                           |
| Retries, then give up          | Receive count and a dead-letter queue        | An `attempts` column                       |
| Cancel a queued run            | Not by run id: workers must check anyway     | Delete the row, with the status change     |
| Wait hours for an approval     | Delays end at 15 minutes                     | `run_at` in the future, or no row          |
| See what is waiting            | Approximate counts                           | `select * from run_jobs`                   |
| Runs without extra services    | Needs LocalStack (auth token) at every start | Postgres is already required               |

Throughput is not a factor: a local model produces about one piece per second at best, and a
Postgres job table handles thousands of claims per second.

## Decision

The queue is a table, `run_jobs`, in the same Postgres as the runs: at most one row per run, for
the run's next piece.

- **Enqueue** in the same transaction as the state change: creating a run, saving a piece, or
  cancelling (which deletes the row).
- **Claim** with one statement: pick the oldest due row that is not leased (`for update skip
locked`, so workers never wait on or take each other's rows), set a lease and count the
  attempt, and commit at once. No transaction stays open while the model works.
- **Heartbeat:** a worker extends its lease while it works. If its process dies, the lease runs
  out and another worker picks the run up from its last saved piece.
- **Retries:** a piece that fails or whose worker died is tried again after a back-off; after
  the configured number of attempts the run is marked `failed`.
- Timing uses the database's clock, so leases mean the same thing to every process.
- Two workers that end up on the same piece (a lease that ran out under a live but stalled
  worker) cannot both save it: the run's version check (block 4.1) refuses the second.

The code that touches the table is one class, `RunQueue`. Moving to a broker later means an
outbox plus a relay behind that class; nothing else changes. SQS stays in the plan where it fits,
for events that come from outside the service (block 5.1).

## Consequences

- No dual write: a run is never saved without its next piece queued, or the other way round.
- No new infrastructure; the queue is backed up, inspected and migrated like any other table.
- We own about a hundred lines that a broker would provide: the claim query, the lease, the
  heartbeat and the attempt count. They are covered by tests against a real Postgres.
- Workers poll (every 500 ms by default). That adds up to half a second before a new run starts,
  which is small next to a model call; `LISTEN/NOTIFY` can remove it if it ever matters.
- A piece can still run twice when a worker dies after doing it but before saving it. That is
  safe for today's read-only tools; tools with side effects need idempotency keys (block 4.1.4).
