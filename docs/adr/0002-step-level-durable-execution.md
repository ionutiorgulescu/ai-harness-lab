# 0002. One loop step per queue job

- **Status:** Superseded by [0008](0008-service-split.md) on 2026-12-08
- **Date:** 2026-12-02

> **Superseded.** Step-level durable execution carries over to the Java service unchanged; BullMQ does not. The queue transport is decided in ADR 0013. Kept as a record of the original design.

## Context

An agent run can take minutes, crash midway, or wait hours for a human approval. Running the whole loop inside one HTTP request or one long-lived job loses progress on failure and holds resources while waiting.

## Decision

A run is an explicit state machine persisted in Postgres (`queued → running → awaiting_approval → … → succeeded | failed | cancelled`). **Each loop step is one BullMQ job**: load state, execute one model call plus its tool calls, persist events, enqueue the next step. Side-effecting tool calls carry idempotency keys.

## Consequences

- Runs survive worker crashes and restarts; approvals are just "don't enqueue the next step until approved".
- Every step is observable and replayable from the append-only event log.
- Each step reloads state from the database (small latency cost), and idempotency must be designed for every side-effecting tool.
