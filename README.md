# AI Harness Lab

> A local-first **AI agent harness** built from first principles — an equity-research agent for US stocks. A **Java** service runs the agent loop, tools, guardrails and durable runs; a **Python** gateway talks to local models; a **TypeScript** UI shows runs and asks a human to approve actions.

![status](https://img.shields.io/badge/status-in%20progress-yellow)
![java](https://img.shields.io/badge/java-25-ED8B00)
![python](https://img.shields.io/badge/python-3.14-3776AB)
![node](https://img.shields.io/badge/node-%3E%3D24-339933)
![license](https://img.shields.io/badge/license-MIT-blue)

![The console answering a question: the live system map while the agent works, then the answer with its chart, sources and timeline](docs/media/console-demo.gif)

<sub>A new question in the console, recorded locally with qwen3:8b on Ollama. The agent works in the background while the system map lights up each part it uses (sped up 3× in the clip); the answer comes with a chart, its sources and a timeline of every model call, tool call and save.</sub>

---

## Why this project

Models are converging; what makes an agent reliable is increasingly the **harness** around the model — the tools, sandbox, memory, guardrails, verification and observability that turn reasoning into dependable work (`Agent = Model + Harness`).

This repo builds that harness **without agent frameworks**, so every mechanism is explicit, tested and explained. It runs **entirely on a laptop**: local models via Ollama, AWS-style Lambda and SQS via LocalStack, everything else in Docker.

The end goal is an experiment: **does a small model with a strong harness beat a larger model with a bare loop?**

## What the agent does

You ask a research question about US stocks — _"Compare AAPL and MSFT operating margin over the last 4 years"_ — and the agent:

1. gathers data with typed tools (prices, financial statements, key stats, news),
2. writes and runs pandas code in an isolated, network-less Docker sandbox,
3. returns a short report with a chart, where **every number is checked against tool output**,
4. may propose **paper-trading** actions (watchlist, simulated orders) that a human approves in the UI.

## Architecture

```mermaid
flowchart LR
    web[Web UI<br/>React + Vite] -- HTTP / SSE --> api

    subgraph api[services/api · Java 25 · Spring Boot]
        direction TB
        core[core module<br/>agent loop · tool contract<br/>policy engine · context budget]
        app[app module<br/>REST · step queue · tools<br/>approvals · persistence]
        app --> core
    end

    api -- "POST /v1/chat<br/>(OpenAPI contract)" --> ai[services/ai · Python · FastAPI<br/>model gateway: chat · tool-call validation<br/>tokens · compaction]
    ai --> llm[Ollama on the host<br/>qwen3:8b · qwen3.8:27b]

    api --> db[(Postgres<br/>runs · events · approvals<br/>portfolio · market data)]
    api --> sandbox[Docker sandbox<br/>Python + pandas, no network]
    api --> ls[LocalStack<br/>Lambda + SQS]

    md[packages/market-data<br/>TypeScript] -- "snapshot files<br/>(JSON Schema contract)" --> api
```

One agent step: Java loads the run from Postgres and sends the conversation and tool definitions to the gateway. The gateway calls the model and returns **validated tool-call proposals**. Java's policy engine allows, denies or sends each one for human approval, executes the allowed calls, stores every event, and enqueues the next step.

Key design choices (see [`docs/adr/`](docs/adr/)):

- **The gateway proposes, Java decides.** The Python service is stateless and never executes a tool or authorizes an action; model output is treated as untrusted input ([ADR 0008](docs/adr/0008-service-split.md)).
- **Framework-free core.** The agent loop lives in a Java module with no Spring dependency, enforced by Gradle module boundaries and ArchUnit tests.
- **Durable, step-level execution.** Each reasoning step is a queue job over a state machine in Postgres, so runs survive crashes and can wait for approval as long as needed.
- **Contracts between languages.** Java and Python agree on a hand-written OpenAPI spec; market-data files on a JSON Schema generated from the TypeScript source and guarded by a drift test ([ADR 0010](docs/adr/0010-contract-first-api.md)).
- **Explicit SQL.** Flyway migrations and Spring `JdbcClient` instead of an ORM, because state transitions and the event log need visible, reviewable queries ([ADR 0009](docs/adr/0009-persistence-flyway-jdbcclient.md)).
- **Fresh, but reproducible when it matters.** Market data comes from [`yahoo-finance2`](https://github.com/gadicc/yahoo-finance2) into Postgres, which the tools read like a cache: a ticker is fetched the first time it is asked about and again once it is 12 hours old (ADR 0020). Evals and tests run offline, on pinned data.

## Harness building blocks

| Building block    | Implementation                                                                     | Status |
| ----------------- | ---------------------------------------------------------------------------------- | ------ |
| System prompt     | Versioned prompt templates                                                         | ⬜     |
| Tools             | JSON Schema tool definitions; arguments validated by the gateway, run by Java      | ⬜     |
| Sandbox           | Per-run Docker container: no network, resource limits, non-root                    | ⬜     |
| Filesystem        | Run workspace + agent scratchpad                                                   | ⬜     |
| Memory & context  | Token budgeting (real tokenizer counts from the gateway) and compaction            | ⬜     |
| Feedback loops    | Grounding check on every reported number                                           | ⬜     |
| Guardrails & HITL | Policy engine + approval queue + injection defenses                                | ⬜     |
| Observability     | Append-only event log, per-step tokens and latency, trace IDs across both services | ⬜     |
| Evals             | Question set with computed answers, model × configuration matrix                   | ⬜     |

## Tech stack

| Area               | Stack                                                                                                                                                |
| ------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------- |
| API and agent loop | Java 25 · Spring Boot 4 (virtual threads) · Gradle 9 · Flyway · JdbcClient · Error Prone · NullAway · Spotless · ArchUnit · JUnit 6 · Testcontainers |
| Model gateway      | Python 3.14 · uv · FastAPI · Pydantic v2 · httpx2 · pytest · mypy (strict) · ruff · Schemathesis                                                     |
| UI and data        | TypeScript · Node 24 · pnpm · React + Vite · zod · Vitest                                                                                            |
| Infrastructure     | Postgres 18 · Docker Compose · LocalStack · Ollama · GitHub Actions                                                                                  |

## Repository layout

```
services/api/          Java: core (agent loop, no Spring) + app (Spring Boot)    — week 3
services/ai/           Python: FastAPI model gateway                             — week 2
services/sandbox/      Python image the agent's code runs in, locked down        — week 3
apps/web/              React console: ask, watch a run live, read the answer     ✅ (4.3.1)
packages/market-data/  TypeScript: yahoo-finance2 snapshot downloader            ✅
contracts/             market-snapshot.schema.json · ai-gateway.openapi.yaml · api.openapi.yaml ✅
infra/                 Docker Compose: Postgres, Redis, LocalStack               ✅
docs/                  plan, ADRs, notes
```

## Getting started

Works today: infrastructure, the market-data snapshot and the contract tooling. The services are added week by week (see the [plan](docs/plan/sprint-plan.md)).

Prerequisites: Node 24 (pnpm comes through `corepack`), Docker, [Ollama](https://ollama.com), [uv](https://docs.astral.sh/uv/) (it installs Python 3.14 itself) and JDK 25 (`brew install --cask temurin@25`; the Java build uses it and never downloads one). Gradle needs no install: `services/api/gradlew` fetches the pinned version.

```bash
corepack enable && pnpm install
cp .env.example .env
pnpm infra:up          # Postgres + Redis
pnpm data:snapshot     # download the starting market data (~20 MB, not committed); builds the script the API fetches with
pnpm data:import       # validate it and load it into Postgres (needs JDK 25)
pnpm check             # every check CI runs, for all three stacks (ts:check, java:check, ai:check)
```

LocalStack (Lambda + SQS) is optional and only used in the final week. It needs a free LocalStack account: put your token in `.env` as `LOCALSTACK_AUTH_TOKEN`, then run `pnpm infra:up:serverless`. See [ADR 0006](docs/adr/0006-localstack-for-serverless.md).

## Roadmap

- [ ] **v0.1.0** — Data snapshot, Python model gateway, Java agent loop and sandbox
- [ ] **v0.2.0** — Durable runs, guardrails and approvals, web UI
- [ ] **v1.0.0** — Lambda tools and event-triggered runs, context compaction, verification, evals

Detailed plan: [`docs/plan/sprint-plan.md`](docs/plan/sprint-plan.md).

## Disclaimer

This is an engineering project. It uses **paper trading only** and never connects to a brokerage. Nothing it produces is investment advice. Market data comes from Yahoo Finance via an unofficial library, is for personal use, and is not redistributed in this repository.

## License

[MIT](LICENSE)
