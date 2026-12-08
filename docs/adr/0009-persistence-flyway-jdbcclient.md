# 0009. Persistence: Postgres with Flyway and Spring JdbcClient

- **Status:** Accepted
- **Date:** 2026-12-08
- **Supersedes:** [0005](0005-drizzle-orm.md)

## Context

With the API in Java (ADR 0008), Drizzle no longer applies. Postgres stays. It stores runs,
steps, an append-only event log, approvals, a paper portfolio and the imported market data.

The access patterns are not typical CRUD:

- **State machine transitions** must be conditional: `UPDATE runs SET state = 'running'
WHERE id = ? AND state = 'queued'`, checking the affected row count, so two workers never
  run the same step.
- **The event log** is insert-only and read in order.
- **The step queue** may live in Postgres too (`SELECT … FOR UPDATE SKIP LOCKED`, ADR 0013),
  enqueued in the same transaction as the state change.
- **Market data** is read with range and aggregate queries over daily prices.

Options considered:

1. **JPA / Hibernate.** The Spring default. Entity state, dirty checking and lazy loading
   decide when SQL runs, which is exactly what must be explicit here.
2. **Spring Data JDBC.** Simpler than JPA, but aggregate-oriented; conditional updates and
   locking queries end up as `@Query` strings anyway.
3. **jOOQ.** Type-safe SQL, but needs a code-generation step against a live schema.
4. **Spring `JdbcClient`** (Spring 6.1+). Plain SQL with named parameters and a fluent API;
   rows map to Java records.

## Decision

- **Postgres 18** (already in `infra/docker-compose.yml`).
- **Flyway** for schema migrations: versioned, forward-only SQL files in
  `services/api/app/src/main/resources/db/migration`, applied at start-up and in tests.
- **Spring `JdbcClient`** for all queries, with Java records as row types. Repositories live
  in the `app` module behind interfaces defined in `core`.
- **Only the Java service touches the database.** The Python gateway is stateless
  (ADR 0008).
- Market-data snapshot files are imported by Java and validated against
  `contracts/market-snapshot.schema.json` first.

## Consequences

- Every query that runs is visible in the code; locking and concurrency rules are reviewable.
- Integration tests run against real Postgres (Testcontainers), not an in-memory substitute,
  because the SQL is Postgres-specific (`SKIP LOCKED`, JSONB).
- More hand-written mapping than an ORM. Records keep it short.
- Migrations are forward-only: fixing a mistake means a new migration, never editing an
  applied one.
