# AI Harness Lab

> A local-first **AI agent harness** built from first principles in TypeScript — an equity-research agent for US stocks with durable queue-driven runs, a hardened code sandbox, policy-based guardrails, human approvals and evals.

![status](https://img.shields.io/badge/status-in%20progress-yellow)
![node](https://img.shields.io/badge/node-%3E%3D24-339933)
![license](https://img.shields.io/badge/license-MIT-blue)

---

## Why this project

Models are converging; what makes an agent reliable is increasingly the **harness** around the model — the tools, sandbox, memory, guardrails, verification and observability that turn reasoning into dependable work (`Agent = Model + Harness`).

This repo builds that harness **without agent frameworks**, so every mechanism is explicit, tested and explained. It runs **entirely on a laptop**: local models via Ollama, AWS-style Lambda and SQS via LocalStack, queues via BullMQ.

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
    web[Web UI<br/>React + Vite] -- HTTP / SSE --> api[API<br/>NestJS]
    api -- enqueue --> q[(BullMQ<br/>Redis)]
    q -- one job = one loop step --> worker[Worker<br/>NestJS]
    worker --> core[harness-core<br/>loop · tools · policy · context]
    core --> llm[Ollama<br/>local models]
    core --> sandbox[Docker sandbox<br/>Python, no network]
    core --> lambda[LocalStack<br/>Lambda + SQS]
    worker --> db[(Postgres<br/>runs · events · approvals · portfolio)]
```

Key design choices (see [`docs/adr/`](docs/adr/)):

- **Framework-free core.** `packages/harness-core` is plain TypeScript with no infrastructure imports; NestJS, BullMQ, Postgres and Docker are adapters around it. Enforced by lint rules.
- **Durable, step-level execution.** Each reasoning step is a queue job, so runs survive crashes and can pause for human approval for as long as needed.
- **Guardrails live in the harness, not the prompt.** A policy engine evaluates every tool call before it runs; untrusted text (e.g. news) can't trigger actions.
- **Reproducible data.** Market data is snapshotted once with [`yahoo-finance2`](https://github.com/gadicc/yahoo-finance2); runs and evals never hit the network.

## Harness building blocks

| Building block    | Implementation                                                  | Status |
| ----------------- | --------------------------------------------------------------- | ------ |
| System prompt     | Versioned prompt templates                                      | ⬜     |
| Tools             | Typed tool contract (zod), errors returned as observations      | ⬜     |
| Sandbox           | Per-run Docker container: no network, resource limits, non-root | ⬜     |
| Filesystem        | Run workspace + agent scratchpad                                | ⬜     |
| Memory & context  | Token budgeting and compaction                                  | ⬜     |
| Feedback loops    | Grounding check on every reported number                        | ⬜     |
| Guardrails & HITL | Policy engine + approval queue + injection defenses             | ⬜     |
| Observability     | Append-only event log, per-step tokens and latency              | ⬜     |
| Evals             | Question set with computed answers, model × config matrix       | ⬜     |

## Tech stack

TypeScript · Node 24 · pnpm workspaces · NestJS · BullMQ/Redis · Postgres + Drizzle · Docker (dockerode) · LocalStack · Ollama · React + Vite · Vitest · Testcontainers · GitHub Actions

## Getting started

> 🚧 Setup instructions land with milestone `v0.1.0`.
>
> LocalStack (Lambda + SQS) is optional and only used in the final week. It needs a free
> LocalStack account: put your token in `.env` as `LOCALSTACK_AUTH_TOKEN`, then run
> `pnpm infra:up:serverless`. See [ADR 0006](docs/adr/0006-localstack-for-serverless.md).

Prerequisites: Node 24, pnpm 9, Docker, [Ollama](https://ollama.com).

## Roadmap

- [ ] **v0.1.0** — Data snapshot, agent loop, Python sandbox
- [ ] **v0.2.0** — Durable runs, guardrails and approvals, web UI
- [ ] **v1.0.0** — Lambda tools and event-triggered runs, context compaction, verification, evals

Detailed plan: [`docs/plan/sprint-plan.md`](docs/plan/sprint-plan.md).

## Disclaimer

This is an engineering project. It uses **paper trading only** and never connects to a brokerage. Nothing it produces is investment advice. Market data comes from Yahoo Finance via an unofficial library, is for personal use, and is not redistributed in this repository.

## License

[MIT](LICENSE)
