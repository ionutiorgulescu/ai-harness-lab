# 0005. Drizzle for persistence

- **Status:** Superseded by [0009](0009-persistence-flyway-jdbcclient.md) on 2026-12-08
- **Date:** 2026-12-02

> **Superseded.** Persistence moved to the Java service: Flyway migrations and Spring `JdbcClient`. Kept as a record of the original design.

## Context

The system stores runs, steps, an append-only event log, approvals, a paper portfolio and the market-data snapshot in Postgres. Candidates: Prisma, TypeORM, Drizzle, raw SQL.

## Decision

Use **Drizzle** with SQL migrations, in a dedicated `packages/db`.

## Consequences

- Schema in TypeScript with inferred types, no code-generation step and no separate engine binary.
- SQL-first queries suit the analytical queries over price data.
- Smaller ecosystem than Prisma; acceptable at this scale.
