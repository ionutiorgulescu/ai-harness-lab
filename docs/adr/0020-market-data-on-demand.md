# 0020. Market data fetched when it is asked about

- **Status:** Accepted
- **Date:** 2026-12-11
- **Changes:** [0004](0004-market-data-snapshot.md), whose snapshot was stale by design

## Context

ADR 0004 loaded a snapshot of 48 tickers once and never fetched again: runs were fast, offline
and repeatable. In use, two limits showed. The data aged (ten days after the snapshot, every
answer stopped at 2026-12-01), and a ticker outside the 48 was a dead end: the agent could only
say it had no data. Fetching from Yahoo on every tool call would fix both, but a question makes
several calls, Yahoo rate-limits quickly, its API is unofficial and can fail mid-run, and evals
need data that doesn't move.

## Decision

- **Postgres stays what the tools read; Yahoo fills it on demand** (a read-through cache). Before
  a market tool answers for a ticker, `LiveMarketData` fetches it if it is missing, or if it was
  fetched more than 12 hours ago (`max-age`). Every other call reads Postgres, as before. No
  Redis: the data is queried with SQL (price windows, risk stats), and a second copy would add a
  container for nothing.
- **One downloader.** Java runs the snapshot script (`packages/market-data`) for the one ticker,
  with fixed arguments, then imports its file with the existing importer: the same Yahoo client,
  retries and schema check as `pnpm data:snapshot`. The symbol is checked against
  `[A-Z0-9.^=-]{1,15}` first and passed as one argument, never through a shell.
- **One download per ticker at a time**: a second call for the same ticker waits, then finds it
  fresh.
- **A failed refresh keeps the old data** and the result says so (`dataWarning`); only a ticker
  never fetched can fail outright, with a message the model can act on.
- **Caps**, because the symbol comes from the model (and could come from a planted headline): at
  most 3 new tickers per run (`securities.added_by_run`), 200 in all. No approval: it is a read of
  public data.
- **Every result about a ticker says how recent its data is** (`dataAsOf`), and the report's
  Sources show it, so an old answer stays explainable after the data moves on.
- **News is added to, never replaced**, so a past run's Sources keep their links. Prices,
  dividends, splits and statements are replaced: Yahoo revises adjusted closes after a dividend.
- **Offline mode** (`MARKET_DATA_LIVE=false`) uses only the stored data. Tests run offline; evals
  will too, on data pinned with `pnpm data:snapshot --to <date>`.
- The console's header shows the data's date and **Refresh all**: every ticker, in the
  background, one per second (`POST /market/refresh`, followed with `GET /market/status`).

## Consequences

- Any US ticker Yahoo knows can be asked about; the first question about it that day waits a
  few seconds.
- Answers about the same period can change after a refresh (a revised adjusted close); the
  `dataAsOf` on each result records what the answer used.
- The service now reaches the internet (Yahoo only, through the script), and the model's choice
  of symbol decides what is fetched, within the caps.
- Node.js must be installed where the service runs, and the script built (`pnpm data:build`).
- Yahoo's data stays in the local database, never in the repository (as ADR 0004).
