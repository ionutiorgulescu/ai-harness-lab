# 0016. Web console: React, Vite, a typed client from the API contract

- **Status:** Accepted
- **Date:** 2026-12-10

## Context

Block 4.3 adds a browser UI to the research agent: ask a question, watch the run live (each
model call, tool call and save), read the answer, cancel a run. Later blocks add a runs list,
a live system map, approval cards and charts. The Java API already exists (block 4.1): `POST
/runs` queues a run, `GET /runs/{id}` reads it, and `GET /runs/{id}/events/stream` sends its
events as Server-Sent Events.

The UI is one page of live data, not a content site: no server rendering, no SEO, no logins. Its
risks are drift between the UI and the Java API, and live updates that are missed or shown twice
after a reconnect.

Options considered:

1. **Next.js / React Router framework mode.** Server rendering and file routing, which this app
   doesn't need, and a Node server next to the Java one.
2. **React + Vite, client only,** talking to the Java API through Vite's proxy in development.
3. **Plain TypeScript, no framework.** Small, but every list, form and live view by hand.

## Decision

Option 2.

- **React 19 + Vite** in `apps/web`. A static bundle (`pnpm build`); in development `pnpm
web:dev` serves it and forwards `/api/*` to the Java service, so the browser sees one origin
  (no CORS) and the event stream goes straight through.
- **Contract-first, like the gateway (ADR 0010):** `contracts/api.openapi.yaml` describes the
  Java API. The TypeScript types are generated from it (`openapi-typescript`, `pnpm web:types`)
  and the client is `openapi-fetch`, so paths, parameters and bodies are checked by `tsc`. A test
  fails if the committed types no longer match the contract. On the Java side, every response in
  the controller tests is validated against the contract (`ApiContract`, JSON Schema 2020-12).
- **Server state with TanStack Query; no global store.** A run is read with `GET /runs/{id}` and
  read again after each event; the conversation (runs asked in this tab) is a small React context.
- **Live events with the browser's `EventSource`.** Each message is the whole event (`seq`,
  `type`, `data`, `createdAt`), the same as `GET /runs/{id}/events`. On a dropped connection
  `EventSource` reconnects with `Last-Event-ID`; events are merged by `seq`, so none is shown
  twice. The client closes the stream after the run's last event.
- **React Router** (library mode): `/` and `/runs/:id`, with the runs list beside both.
- **The runs list pages with a cursor, not an offset.** `GET /runs?cursor=…` continues after
  the last run the client saw (by creation time, then id), so runs asked meanwhile don't shift
  the pages. The list is read again every 3 s only while one of its runs is queued or running;
  a run's own page has the live stream.
- **CSS Modules and CSS variables**, no UI kit: the console's dark HUD look is our own design
  (`docs/design/run-console-prototype.html`).
- **Vitest + Testing Library** in jsdom, with a fake `EventSource` and a stubbed `fetch`.
- **The system map is drawn from events alone.** A pure function maps each event to the wires
  it really used (a model call through the gateway to Ollama, a save to Postgres, the SSE message
  to the browser) and to which services are busy. The worker saves a `started` event before each
  piece, with its process and try, so the map can show work in progress and a takeover after a
  crash. Packets are SVG moved with `requestAnimationFrame` outside React; with reduced motion,
  only the busy nodes light up.
- The model's answer is Markdown, rendered with `react-markdown` without raw HTML, so a reply
  can't inject markup or scripts.

## Consequences

- The UI can't call an endpoint or read a field the contract doesn't have, and the Java service
  can't answer differently from the contract without a failing test.
- Changing the API means changing the contract first, then `pnpm web:types`: one more step, on
  purpose.
- One more Node build in CI (`vite build`), and the TypeScript job now also covers the UI.
- No server rendering: the first paint waits for the bundle. Fine for a local tool.
- `openapi-typescript` 7 declares TypeScript 5 as its peer; we run it on TypeScript 6 (allowed in
  `pnpm-workspace.yaml`), and the drift test shows its output is right.
