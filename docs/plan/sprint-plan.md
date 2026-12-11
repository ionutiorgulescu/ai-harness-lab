# AI Harness Lab — 5-Week Plan

> Goal: learn **harness engineering** by building a local-only AI research agent for US stocks,
> as a small polyglot system: a **Java** API and agent runtime, a **Python** model gateway,
> and a **TypeScript** web UI and data tooling.
> Reference: Databricks, _"What is an AI Agent Harness?"_ — its 8 building blocks are the checklist.
> Budget: **5 weeks × ~15 h = ~75 h.** A shorter version is possible by stopping at the **cut line** (§5).
> A longer, deeper backlog is kept in [full-plan-16w.md](full-plan-16w.md).

---

## 1. Why the plan changed (2026-12-08)

The first version used NestJS for the API and a TypeScript agent core. It now splits into
services by responsibility, each in the language that suits it best:

| Concern                                                | Language / stack                            | Why                                                                                                                                              |
| ------------------------------------------------------ | ------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------ |
| API, agent loop, tools, guardrails, persistence, queue | **Java 25 + Spring Boot 4**                 | Long-running, stateful, security-critical orchestration: strong typing, mature transactions, virtual threads for many concurrent blocking calls. |
| Everything about talking to models                     | **Python 3 + FastAPI**                      | The AI ecosystem lives in Python (tokenizers, model clients, eval and data tooling). Isolating it keeps model concerns out of the control plane. |
| Web UI, market-data snapshot tooling                   | **TypeScript** (already built for the data) | React for the UI; the `yahoo-finance2` snapshot downloader from block 1.1 stays as is.                                                           |

**The key security property:** the service that talks to the model (Python) never authorizes
actions. It returns _proposed_ tool calls; the Java service checks them against policy, asks a
human when needed, and executes them. A compromised or confused model can't bypass guardrails
by going through the gateway.

What moves where:

- The TypeScript `harness-core` and `config` packages (empty / unused by the new design) are
  removed. Their principles carry over: a framework-free core module and fail-fast validated
  config now exist in Java and Python.
- ADRs 0001 (TS core), 0002 (BullMQ) and 0005 (Drizzle) are superseded by ADRs 0008 and 0009 (block 1.2).
  The decisions behind them — framework-free core, one step per queue job — still stand.

### Sprint simplifications vs the 16-week backlog (unchanged)

| Area          | 16-week plan                                | This plan                                                                     |
| ------------- | ------------------------------------------- | ----------------------------------------------------------------------------- |
| Observability | OpenTelemetry + Jaeger                      | Own event log + per-step tokens/latency; trace IDs propagated across services |
| Memory        | Compaction + pgvector long-term memory      | Compaction + a `NOTES.md` scratchpad only                                     |
| Verification  | Tests + critic model + re-planning          | Grounding check: every number must come from a tool result                    |
| Lambda / SQS  | Several Lambda tools + SQS eval fan-out     | One Lambda tool + one SQS-triggered "new data" flow                           |
| Evals         | 15–30 tasks, experiment matrix, HTML report | 10–15 questions, a comparison table                                           |
| UI            | Timeline, diffs, trace links                | Runs list, live timeline, approve/deny, final report                          |

### Delivery process

Each block follows the same rhythm: design notes before code, small focused commits, a working
demo (test, HTTP call or UI), and a short engineering note in `docs/notes/<block>.md` covering
what was built, the key concepts and trade-offs, and where to look in the code. For the Java and
Python services, the notes also map each concept to its TypeScript/NestJS equivalent.

---

## 2. Engineering standards (public, portfolio-grade repo)

Applies to every stack from its first commit.

**Docs:** `README.md` front page · ADRs in `docs/adr/` · engineering notes in `docs/notes/` ·
`docs/threat-model.md` (block 4.2) · an API contract in `contracts/`.

| Standard           | Java service (`services/api`)                                    | Python service (`services/ai`)                       | TypeScript (`apps/web`, `packages/market-data`) |
| ------------------ | ---------------------------------------------------------------- | ---------------------------------------------------- | ----------------------------------------------- |
| Toolchain pinning  | Gradle wrapper + Java toolchain (JDK 25 auto-provisioned)        | `uv` + `.python-version` + `uv.lock`                 | `.nvmrc`, pinned pnpm (done)                    |
| Build              | Gradle 9 (Kotlin DSL), multi-module                              | `uv` project, `src/` layout                          | pnpm workspace, `tsc --build` (done)            |
| Formatting         | Spotless (palantir-java-format)                                  | ruff format                                          | Prettier (done)                                 |
| Static analysis    | Error Prone + NullAway (null safety at compile time)             | ruff (lint) + mypy `--strict`                        | ESLint strict type-checked (done)               |
| Architecture rules | `core` module has no Spring dependency (Gradle) + ArchUnit tests | import-linter: providers never import the HTTP layer | —                                               |
| Config             | `@ConfigurationProperties` + Bean Validation, fail fast          | `pydantic-settings`, fail fast                       | zod (snapshot tooling)                          |
| Tests              | JUnit 5, AssertJ, Testcontainers, WireMock                       | pytest, respx (HTTP mocks), schemathesis (contract)  | Vitest (done)                                   |
| Logging            | Structured JSON logs, `runId` + trace ID in MDC                  | structlog, same IDs from request headers             | —                                               |
| Container          | Multi-stage Dockerfile, non-root, layered jar                    | Multi-stage Dockerfile, non-root, slim base          | —                                               |

**Cross-service:**

- **Contract-first API between Java and Python:** `contracts/ai-gateway.openapi.yaml` is the
  source of truth. Python is tested for conformance against it; Java generates its client from it.
- **Snapshot data contract:** the zod snapshot schema is exported as JSON Schema
  (`contracts/market-snapshot.schema.json`) and validated by the Java importer.
- **Correlation:** every request carries a W3C `traceparent` header and a run ID, logged on both sides.

**CI and git:** one GitHub Actions workflow with a job per stack (path filters, so a Python-only
change doesn't rebuild Java) · Conventional Commits (commitlint, done) · one branch + PR per block,
squash-merged · tags `v0.1.0` … `v1.0.0` with `CHANGELOG.md`.

**Security and data:** no secrets in git, gitleaks in CI (done) · Yahoo data never committed (done)
· sandbox hardening tested · "paper trading only, not investment advice" disclaimer.

---

## 3. What the agent does

**An equity research analyst for US stocks.** You ask a question in the UI; the agent gathers data
with tools, runs analysis code in a sandbox, and returns a short report with numbers, a chart and
the source of every figure. It can also take a few **paper-trading actions** that need your approval.

Example questions:

- "Compare AAPL and MSFT revenue growth and operating margin over the last 4 years."
- "Of these 10 tickers, which had the deepest drawdown in 2022, and how long did each take to recover?"
- "What's NVDA's 1-year return vs QQQ, and its annualized volatility?"
- "Build a watchlist of the 3 lowest forward P/E names among these 15 large caps."

### Data (built in block 1.1)

A `yahoo-finance2` snapshot of 47 tickers (40 stocks, 7 ETFs): ~10 years of daily prices, profile,
key stats, annual and quarterly statements, news headlines. Stored as validated JSON in
`fixtures/data/` (gitignored), imported into Postgres by the Java service. Since 4.4 (ADR 0020)
the snapshot is the starting data: a ticker that is missing or stale is fetched when it is asked
about. Evals run offline, on pinned data.

### Tools (all executed by the Java service)

| Tool                                                                 | Side effect                         | Runs in                         |
| -------------------------------------------------------------------- | ----------------------------------- | ------------------------------- |
| `list_tickers`, `get_profile`, `get_quote`, `get_key_stats`          | none                                | Java (Postgres)                 |
| `get_prices(ticker, from, to)`, `get_financials(ticker, period)`     | none                                | Java (Postgres)                 |
| `get_news(ticker, limit)`                                            | none (output is **untrusted text**) | Java (Postgres)                 |
| `run_python(code)` — pandas/numpy/matplotlib, data mounted read-only | none on host                        | Docker sandbox                  |
| `compute_indicators(ticker, indicators)`                             | none                                | **LocalStack Lambda** (Python)  |
| `write_note` / `read_notes` (`NOTES.md` scratchpad)                  | write (run workspace)               | Java                            |
| `add_to_watchlist`                                                   | write                               | Java, **policy-gated**          |
| `place_paper_order(ticker, side, qty)`                               | write, money-like                   | Java, **always needs approval** |
| `publish_report`                                                     | write                               | Java, needs approval            |

---

## 4. Architecture

```
  apps/web (React + Vite) ── HTTP / SSE ──►  services/api  (Java 25, Spring Boot 4)
                                               │  REST API · run state machine · step queue
                                               │  agent loop (core module) · tools · policy · approvals
                                               │
                                               ├── HTTP (OpenAPI contract) ──► services/ai  (Python, FastAPI)
                                               │                                 model gateway: chat + tool-call
                                               │                                 validation, tokens, compaction,
                                               │                                 embeddings ──► Ollama (host)
                                               ├── Docker sandbox (Python + pandas, per run)
                                               ├── LocalStack: Lambda tool, SQS events
                                               └── Postgres: market data · runs · steps · events · approvals · portfolio

  packages/market-data (TypeScript): yahoo-finance2 → fixtures/data/*.json → imported by services/api
```

### One agent step, end to end

1. A step job is picked from the queue by the Java worker; it loads the run's state from Postgres.
2. Java builds the context (system prompt, history, compaction if over budget) and calls
   `POST /v1/chat` on the Python gateway with the messages and tool definitions.
3. Python calls Ollama, parses the response, validates each tool call's arguments against the
   tool's JSON Schema (repairing simple formatting errors), and returns the assistant message,
   proposed tool calls and token usage.
4. Java's **policy engine** decides per call: allow, deny, or require approval.
5. Allowed calls execute (Postgres, sandbox, Lambda); results and events are persisted.
6. The next step is enqueued — or the run pauses for approval, or finishes.

### Repository layout (target)

```
services/
  api/            Java: Gradle multi-module
    core/         agent loop, tool contract, policy engine, context budget — plain Java, no Spring
    app/          Spring Boot: REST + SSE, persistence (Flyway), queue, tool adapters, gateway client
  ai/             Python: FastAPI model gateway
    src/ai_gateway/
    tests/
apps/web/         React + Vite UI
packages/market-data/   TypeScript snapshot downloader (done)
contracts/        ai-gateway.openapi.yaml · market-snapshot.schema.json
lambdas/          compute-indicators (Python)
infra/  scripts/  fixtures/  docs/
```

### Stack decisions

| Concern         | Decision                                                                                                                                       | ADR               |
| --------------- | ---------------------------------------------------------------------------------------------------------------------------------------------- | ----------------- |
| Service split   | Java control plane, Python model gateway, TypeScript UI + data tooling                                                                         | 0008              |
| Java            | Java 25 (LTS), Spring Boot 4.2, Spring MVC on **virtual threads**, Gradle 9 Kotlin DSL                                                         | 0012 (block 3.1)  |
| Persistence     | Postgres 18, **Flyway** migrations, **Spring `JdbcClient`** (explicit SQL, no ORM magic for an event log and state machine)                    | 0009              |
| Java ↔ Python   | HTTP/JSON, **contract-first OpenAPI**; Java client generated from the spec                                                                     | 0010              |
| Python          | Python 3.14, `uv`, FastAPI, Pydantic v2, `httpx2` (async), `pydantic-settings`                                                                 | 0011 (block 2.1)  |
| Step queue      | Postgres `SKIP LOCKED` job table with leases (enqueue in the same transaction as the state change, no dual write); RabbitMQ and SQS considered | 0013 (block 4.1)  |
| Events / Lambda | LocalStack SQS + Lambda                                                                                                                        | 0006              |
| Models          | Ollama on the host; `qwen3:8b` default, `qwen3.8:27b` for evals                                                                                | 0003, 0007 (done) |
| Sandbox         | Docker via `docker-java`, Python image with pandas, no network                                                                                 | 0014, 0015 (3.3)  |

---

## 5. Schedule

Hours are estimates at ~15 h/week. Every block ends with a **done when** check we verify together.

### Week 1 — Foundations + polyglot restructure ✅

**1.1 Foundations** ✅ — pnpm workspace, strict TS, ESLint/Prettier, Vitest, commitlint + hooks,
CI, Docker Compose (Postgres, Redis, LocalStack), validated config, yahoo-finance2 snapshot of
47 tickers, local model selection (ADR 0007).

- Step 8 done: LocalStack verified (Hobby plan, auth token in `.env`), ADR 0006 accepted.

**1.2 Polyglot restructure (3 h)** ✅

- New layout (`services/`, `apps/`, `contracts/`); remove the unused TS `harness-core` and `config` packages and the TS boundary lint rule.
- ADRs: 0008 service split, 0009 persistence, 0010 contract-first API; mark 0001/0002/0005 as superseded.
- Export the snapshot schema to `contracts/market-snapshot.schema.json` (zod `toJSONSchema`).
- README: new architecture diagram and stack.
- CI: split into per-stack jobs with path filters.
- Done: also grouped `market-data` into `contract/`, `snapshot/` and `bin/` with a lint-enforced dependency direction; CI not yet run on GitHub (no remote yet).
- _Done when:_ the repo layout matches §4, CI is green, every superseded ADR links to its successor.

### Week 2 — Python model gateway (~15 h)

**2.1 Python foundations (5 h)** ✅

- `uv`-managed Python 3.14, `src/` layout, ruff, mypy `--strict`, pytest; `pydantic-settings` config (same fail-fast, no-secrets-in-errors rules as the TS config); FastAPI app with `/health`; structlog; Dockerfile; CI job.
- Concepts (with TypeScript/NestJS mappings): virtual environments vs `node_modules`, `pyproject.toml` vs `package.json`, type hints vs TS types, Pydantic vs zod, `async`/`await` and the event loop, FastAPI dependency injection vs NestJS providers.
- _Done when:_ `uv run pytest` and the CI job pass; `GET /health` works locally and in Docker.

**2.2 Contract and chat endpoint (7 h)** — the heart of the gateway

- `contracts/ai-gateway.openapi.yaml`: `POST /v1/chat`, `GET /v1/models`, error model.
- `ModelProvider` protocol; `OllamaProvider` (async `httpx2`, timeouts, retries, cancellation); scripted `FakeProvider` for deterministic tests (also used later by Java integration tests).
- Tool-call handling: parse, validate arguments against each tool's JSON Schema, repair simple formatting errors, otherwise return a structured error the agent loop can feed back to the model.
- Usage and timings in every response; trace/run IDs from headers into logs.
- Tests: unit (respx-mocked Ollama), contract conformance (schemathesis against the spec).
- _Done when:_ a `curl` to `/v1/chat` with our market tools returns validated tool calls from `qwen3:8b`; the fake provider makes the same call deterministic.

**2.3 Tokens and warm-up (3 h)**

- `POST /v1/tokens/count` with the model's real tokenizer (so Java can budget context); model warm-up on startup or on demand (the 27B model's first call takes minutes).
- _Done when:_ token counts match Ollama's reported prompt tokens within a small tolerance.

### Week 3 — Java service and the agent loop (~15 h)

**3.1 Java foundations (4 h)**

- Gradle wrapper, Kotlin DSL, Java 25 toolchain, modules `core` and `app`; Spring Boot 4.2 with virtual threads; Spotless, Error Prone + NullAway, JUnit 5 + AssertJ; ArchUnit + Gradle dependencies enforcing that `core` has no Spring; validated `@ConfigurationProperties`; Actuator health; Dockerfile; CI job.
- Concepts (with NestJS mappings): beans and DI vs Nest providers, `@Configuration` vs modules, records and sealed interfaces vs TS discriminated unions, virtual threads vs the Node event loop, checked exceptions and how we avoid them.
- _Done when:_ `./gradlew check` and the CI job pass; ArchUnit fails if `core` imports Spring.

**3.2 Agent loop (7 h)** — building blocks: System prompt, Tools

- In `core`: `ModelGateway` port, `Tool` contract (records + JSON Schema), ReAct loop with stop conditions (final answer, max steps, token budget, timeout, repeated-call detection), errors fed back as observations, versioned system prompt.
- In `app`: gateway adapter using the client generated from the OpenAPI contract; Flyway schema for market data + importer validating snapshot files against the JSON Schema; read-only market tools.
- Tests: loop tests in `core` with a scripted fake gateway (no HTTP, no LLM); adapter tests with WireMock; one end-to-end test Java → Python (fake provider) via Testcontainers.
- _Done when:_ `POST /runs` with "What was AAPL's total return in 2023?" returns the correct answer through Java → Python → Ollama.

**3.3 Sandbox (4 h)** — building blocks: Sandbox, Filesystem

- `docker-java`: one container per run, data mounted read-only, writable workspace, no network, CPU/memory/pids limits, non-root, timeout, truncated output. `run_python` tool.
- _Done when:_ the agent answers a drawdown question by writing pandas code; a hostile snippet (delete files, fork bomb, network call) is contained and reported.
- _Outcome:_ qwen3:8b's code-carrying tool calls were dropped by Ollama, so the gateway now reads Qwen3 tool calls from the raw output (ADR 0015). Its pandas drawdowns were right 1 time in 3, so drawdown and volatility became a tested tool (`get_risk_stats`); `run_python` covers the rest. Hostile code through the agent is contained and reported (`RunPythonAgentTest`).

### Week 4 — Durable runs, guardrails, UI (~15 h)

**4.1 Durable runs (6 h)**

- Flyway schema: `runs`, `steps`, `events` (append-only), `approvals`, `watchlist`, `paper_orders`, `paper_positions`.
- Run state machine with optimistic locking; **one loop step = one queue job** (ADR 0013 decided here with a short spike); idempotency keys so a retried job never places the same order twice.
- REST: create / get / cancel run; SSE `/runs/{id}/events`. Per-step tokens and latency in events.
- _Done when:_ killing the Java service mid-run and restarting it resumes the run with no duplicated side effects.
- _Outcome:_ the loop runs in pieces (one model call or one tool call) saved as `RunState` JSON with an optimistic version; the queue is a Postgres job table with leases and heartbeats (ADR 0013), written in the same transaction as the state. `POST /runs` answers 202 and takes an `Idempotency-Key`; tool calls get a key that is stable across retries; events stream over SSE and resume with `Last-Event-ID`. `RestartTest` kills the service with SIGKILL mid-tool-call and checks the run finishes with the trade recorded once; done live with qwen3:8b too. The approvals, watchlist and paper tables move to the blocks that use them.

**4.2 Guardrails and approvals (5 h)** — building block: Guardrails & HITL

- Policy engine in `core`, checked before every tool call: allow / deny / require approval (side-effect level, argument rules, budgets).
- Approval flow across restarts; untrusted news labelled for the model; injection fixture must be blocked.
- `docs/threat-model.md`: prompt injection, sandbox escape, tool misuse, runaway cost, compromised gateway.
- _Done when:_ the injection fixture is blocked and audited; an approval survives a restart.
- _Progress:_ 4.2.1 done: the policy engine (ADR 0017). Each tool declares its side effect;
  a refused call is saved as `DENIED` with its rule, on record in the run and its `tool.finished`
  event, and the model is told why. 4.2.2 done: approvals. A trade pauses the run
  (`awaiting_approval`, no job) until `POST /runs/{id}/approval`; the restart test kills the
  service during the pause and again mid-trade, and the trade is recorded once. 4.2.3 done:
  the paper account (ADR 0018). `get_portfolio`, `add_to_watchlist` and `place_paper_order`;
  orders fill at the snapshot price once approved, once per call, one at a time; cash and
  positions are worked out from the orders; `GET /portfolio`. 4.2.4 done: the approval card. A paused
  run shows the waiting call in words ("Buy 10 KO"), why it waits, and Approve / Deny with an
  optional note for the agent; a call that is refused or waits never gets a `tool.started`.
  4.2.5 done: prompt injection. `get_news` declares its output untrusted; after it, every change
  waits for a person (rule `untrusted-input`). Headlines are cleaned and labelled. The INJX
  fixture's injected headline is held and audited even when the model follows it.
  `docs/threat-model.md` covers injection, sandbox escape, tool misuse, runaway cost and a
  compromised gateway. Block 4.2 is done.

**4.3 Web UI (4 h)**

- React + Vite: ask a question, runs list, live timeline, approval card, report with chart, paper portfolio.
- _Done when:_ the whole flow works from the browser.
- _Progress:_ 4.3.1 done: the console (`apps/web`, ADR 0016). Ask a question, watch the run's
  events live over SSE with a timeline of model calls, tool calls and saves, read the answer,
  cancel. The Java API now has its own contract (`contracts/api.openapi.yaml`), checked on both
  sides. 4.3.2 done: the live system map. The worker saves a `model.started` / `tool.started`
  event (which process, which try) before each piece, so the map shows packets moving between
  browser, Java, gateway, Ollama, Postgres and sandbox as they happen, and a `kill -9` shows as
  another process taking the run over. Timeline bars run from start to result; finished runs
  can be replayed at 4×. 4.3.3 done: the runs list. `GET /runs` pages newest first with a
  cursor (keyset on `created_at, id`), and the console has a Runs rail on every page that
  refreshes itself while a run is going. The approval card came with block 4.2 (4.2.4). 4.3.4
  done: the report. Under an answer, a chart of the adjusted closes behind it (the symbols and
  periods of the run's own price calls, from `GET /market/prices`; several symbols start at 100,
  a measured drawdown is marked), and Sources: one line per data call, with the news articles
  the run read linked from the database (`GET /runs/{id}/sources`; the model only sees their
  ids). Nothing in the report comes from the model's text. 4.3.5 done: the paper portfolio
  page (`/portfolio`, linked from the header): value, cash and profit against the start, the
  positions, the latest orders (`GET /portfolio/orders`) and the watchlist. Each order and
  watchlist entry links to the run it came from, where its approval is on record; the run id is
  read from the call's idempotency key, so no new column. Read-only: orders still come only from
  the agent, each approved by a person. Block 4.3 is done.

**4.4 Market data on demand (added 2026-12-11)** — done. The snapshot had aged (it stopped at
2026-12-01) and only covered 48 tickers. Now Postgres is a read-through cache (ADR 0020): a market
tool fetches a ticker that is missing or more than 12 hours old from Yahoo (through the snapshot
script, then the importer), and every result says how recent its data is. Caps: 3 new tickers per
run, 200 in all. News is kept across fetches. The header shows the data's date and "Refresh all".
`MARKET_DATA_LIVE=false` keeps to the stored data, for tests and evals. Named periods: asked "this
year", qwen3:8b sent 2025-01-01 (its training year) and "last month" became two months, so
`get_prices` and `get_risk_stats` take `period` (ytd, 1m … 10y, or a year), worked out in Java from
today's date; the prompt says to use it instead of computing dates.

### ✂️ Cut line — stopping here gives a complete harness in ~4 weeks

### Week 5 — Lambda, context, verification, evals (~15 h)

**5.1 Lambda tool and event-triggered runs (3 h)** — `compute_indicators` as a Python Lambda in LocalStack; SQS "new data" message starts a run.

**5.2 Context and memory (3 h)** — Java decides _when_ and _what_ to compact (token budget, pinned items); the gateway's `POST /v1/compact` does the summarization; `NOTES.md` scratchpad.

**5.3 Verification (1.5 h)** — grounding check in Java: every number in the report must match a tool result.

**5.4 Evals (5 h)** — a Python eval runner calling the Java API: 10–15 questions with answers computed from the snapshot plus the injection case; model × config matrix (`qwen3:8b` + full harness vs `qwen3.8:27b` + bare loop); results table and a written conclusion.

**5.5 Retro and polish (2 h)** — `docs/retro.md`, README demo GIF and eval results, tag `v1.0.0`.

---

## 6. Building-block coverage

| Article building block                                                               | Where                       |
| ------------------------------------------------------------------------------------ | --------------------------- |
| System prompt                                                                        | 3.2                         |
| Tools                                                                                | 3.2, 5.1                    |
| Sandbox                                                                              | 3.3                         |
| Filesystem                                                                           | 3.3, 5.2                    |
| Memory & context                                                                     | 2.3, 5.2                    |
| Feedback loops                                                                       | 2.2 (tool-call repair), 5.3 |
| Guardrails & HITL                                                                    | 4.2                         |
| Observability                                                                        | 2.2, 4.1, 4.3               |
| _Not in the article:_ service boundaries, durable execution, prompt injection, evals | 1.2, 4.1, 4.2, 5.4          |

## 7. Risks

- **Three stacks in five weeks.** Mitigation: the TypeScript side is already done except the UI; each stack gets a foundations block before features; tooling choices are fixed up front.
- **Network hop per step (Java → Python → Ollama).** Local HTTP adds milliseconds against seconds of model time; timeouts and retries are explicit on both sides.
- **Contract drift between Java and Python.** Contract-first spec, generated Java client, schemathesis conformance tests in CI.
- **Memory on 24 GB.** Two JVM/Python services add ~1 GB; the 27B model only runs for evals (ADR 0007).
- **`yahoo-finance2` is unofficial.** Snapshot once, never call Yahoo during runs (done).
- **LocalStack licensing.** Resolved in step 1.1.8: free Hobby plan (non-commercial, needs an account token). If terms change, the open-source fallback in ADR 0006 applies.
- **Schedule.** If a week runs over, drop 5.1 first, then shrink 5.4.

## 8. After the sprint (backlog)

OpenTelemetry + Jaeger across both services, pgvector long-term memory (embeddings already in the
gateway), critic model, larger eval set, streaming tokens to the UI, MCP, multi-agent.
