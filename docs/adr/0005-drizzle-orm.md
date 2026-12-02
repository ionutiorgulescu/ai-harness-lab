# 0005. Drizzle for persistence

- **Status:** Accepted
- **Date:** 2026-12-02

## Context

The system stores runs, steps, an append-only event log, approvals, a paper portfolio and the market-data snapshot in Postgres. Candidates: Prisma, TypeORM, Drizzle, raw SQL.

## Decision

Use **Drizzle** with SQL migrations, in a dedicated `packages/db`.

## Consequences

- Schema in TypeScript with inferred types, no code-generation step and no separate engine binary.
- SQL-first queries suit the analytical queries over price data.
- Smaller ecosystem than Prisma; acceptable at this scale.
