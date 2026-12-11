# 0004. Market data as a local snapshot

- **Status:** Accepted; changed by [0020](0020-market-data-on-demand.md): tickers are now fetched when
  they are asked about, and the snapshot is the starting data
- **Date:** 2026-12-02

## Context

The agent needs US market data: prices, financial statements, key statistics and news. `yahoo-finance2` (v4) covers all of these, but it is an unofficial API that can change, rate-limit or break, and Yahoo's data is for personal use. Evals need answers that don't change between runs.

## Decision

A snapshot script fetches data once per ticker (modules `chart`, `quoteSummary`, `fundamentalsTimeSeries`, `search`, `quote`) into JSON and loads it into Postgres. **Runs and evals read only the snapshot.** The snapshot and generated eval answers are **gitignored**; the repo contains the script, the ticker universe and the questions. Tests use small synthetic fixtures. The library version is pinned.

## Consequences

- Runs are offline, fast and reproducible; evals are stable.
- Yahoo data is never redistributed through the repository.
- The data is stale by design; "live" questions are out of scope.
