# AI Harness Lab — Learning Plan

> Goal: learn **harness engineering** by building a local-only AI agent harness end to end.
> Reference: Databricks, _"What is an AI Agent Harness?"_ — used as the checklist of building blocks.
> Budget: ~15 h/week · Estimated total: ~16 weeks (+ optional stretch) · Everything runs on this machine.

---

## 1. Guiding principles

1. **Agent = Model + Harness.** The model only reasons and picks actions. Everything else (tools, state, limits, approvals, memory, traces) is ours to build and understand.
2. **No agent frameworks in the core.** No LangChain / agent SDKs. We write the loop, tool dispatch, compaction and guardrails by hand. Frameworks can be compared against ours at the end.
3. **Core is framework-agnostic.** `packages/harness-core` is plain TypeScript with no NestJS, Redis or Postgres imports. NestJS, BullMQ, Postgres, Lambda are _adapters_ around it. This keeps the core unit-testable and reusable from CLI, worker and eval runner.
4. **Deterministic first, LLM second.** Every feature gets tests with a **scripted fake model** before it's tried against Ollama. Local models are flaky; the harness must not be.
5. **Observability from week 3, not week 13.** You can't debug an agent you can't see.
6. **One phase at a time.** Each phase has a "done when" gate. We don't start the next phase until the gate passes and we've reviewed it together.

---

## 2. What the agent does

A **coding agent**: given a small repo and a task (typically "make the failing tests pass"), it reads files, edits code, runs tests inside a sandbox, and iterates until tests pass or a budget is hit.

Why this domain:

- Exercises all 8 building blocks from the article naturally (sandbox, filesystem, verification via tests, guardrails on destructive commands).
- **Evals are cheap and objective**: tests pass or they don't.
- Lets us test the article's main claim ourselves: _does a better harness beat a bigger model?_

---

## 3. Target architecture

```
                         ┌──────────────────────────┐
  Browser  ── HTTP/SSE ─►│ apps/api   (NestJS)      │── approvals, run CRUD, event stream
  apps/web (React+Vite)  └────────────┬─────────────┘
                                      │ enqueue / events
                                      ▼
                         ┌──────────────────────────┐
                         │ Redis + BullMQ           │  run-step queue (durable, resumable)
                         └────────────┬─────────────┘
                                      ▼
                         ┌──────────────────────────┐
                         │ apps/worker (NestJS ctx) │  executes ONE loop step per job
                         │  └ packages/harness-core │  loop · tools · policy · context
                         └──┬─────────┬─────────┬───┘
                            │         │         │
               ┌────────────▼──┐ ┌────▼──────┐ ┌▼──────────────────────┐
               │ Ollama (host) │ │ Docker    │ │ LocalStack            │
               │ chat+embed    │ │ sandbox   │ │ Lambda (remote tools) │
               └───────────────┘ │ per run   │ │ SQS (eval fan-out)    │
                                 └───────────┘ └───────────────────────┘
               Postgres + pgvector: runs, steps, events, approvals, memory
               Jaeger (OpenTelemetry): traces for every step / model call / tool call
```

### Monorepo layout (pnpm workspaces)

```
apps/
  api/          NestJS HTTP API + SSE
  worker/       NestJS standalone app, BullMQ consumers
  web/          React + Vite UI (run timeline, approvals)
  cli/          thin CLI to run an agent in-process (dev loop)
packages/
  harness-core/ loop, types, tool registry, policy engine, context manager (no infra deps)
  providers/    model providers: ollama, fake (scripted)
  tools/        tool implementations (fs, shell, tests, git, ...)
  executors/    tool execution backends: in-process, docker-sandbox, lambda
  db/           schema + migrations (Drizzle or Prisma — decide in Phase 0)
  evals/        task dataset, runner, scorers
lambdas/        tool functions deployed to LocalStack
fixtures/       small repos with failing tests (agent tasks + eval tasks)
infra/          docker-compose, LocalStack init scripts
```

### Stack decisions

| Concern          | Choice                                 | Why                                                                               |
| ---------------- | -------------------------------------- | --------------------------------------------------------------------------------- |
| Language/runtime | TypeScript, Node 24, pnpm              | Mature tooling, strong typing across the stack                                    |
| API / worker     | NestJS                                 | Modular DI; guards/interceptors map well to approvals & tracing                   |
| Queue            | BullMQ on Redis                        | Durable step jobs, retries, delays, pause/resume — the backbone of resumable runs |
| Serverless       | LocalStack (Lambda + SQS)              | Lambda-shaped remote tools and SQS fan-out, all local                             |
| Models           | Ollama **on the host** (not in Docker) | Docker on macOS can't use the Apple GPU; host Ollama uses Metal                   |
| Storage          | Postgres 18 + pgvector                 | Run state, event log, semantic memory in one place                                |
| Tracing          | OpenTelemetry → Jaeger                 | Standard, free, local                                                             |
| Schemas          | zod → JSON Schema                      | Tool inputs validated on both sides of the model                                  |
| UI               | React + Vite + SSE                     | Small; no SSR needed                                                              |

### Local models (machine: M4 Pro, 24 GB RAM)

Budget ~12–14 GB for the model so Docker, Postgres, Redis and LocalStack still fit.

| Role                | Candidate (verify tags & tool-calling in Phase 0)           |
| ------------------- | ----------------------------------------------------------- |
| Default agent model | ~8B instruct model with native tool calling (e.g. Qwen3 8B) |
| "Strong" model      | ~14B (e.g. Qwen3 14B) — slower, used for comparisons        |
| "Weak" model        | ~1.7–4B — used in the harness-vs-model experiment           |
| Embeddings          | `nomic-embed-text` or similar                               |

---

## 4. Phases

Each phase: **Goal → Build → Concepts to learn → Done when.** Week estimates assume ~15 h/week.

### Phase 0 — Foundations & spikes (week 1)

**Goal:** a working skeleton and proof that the risky pieces work locally.

Build:

- pnpm monorepo, TS project references, ESLint/Prettier, Vitest.
- `infra/docker-compose.yml`: Postgres+pgvector, Redis, LocalStack, Jaeger.
- **Spike A:** call Ollama's chat API with one tool definition; confirm the chosen models emit tool calls reliably. Record which models work.
- **Spike B:** deploy a hello-world Lambda to LocalStack and invoke it from Node. **Check LocalStack's current licensing / auth-token requirements for the community image.** Fallback if blocked: AWS SAM `local invoke` or a tiny in-house "function runner" container that mimics the Lambda handler contract.
- Pick ORM (Drizzle vs Prisma) — write a 1-paragraph ADR in `docs/adr/`.

Done when: `docker compose up` is green, both spikes have a runnable script, ADRs committed.

### Phase 1 — The agent loop (weeks 2–3)

Building blocks: **System prompt, Tools.**

Build (in `harness-core`, `providers`, `tools`, `apps/cli`):

- `ModelProvider` interface: `chat(messages, tools, opts) → { message, toolCalls, usage }`. Implementations: `OllamaProvider`, `FakeProvider` (scripted responses for tests).
- `Tool` contract: name, description, zod input schema, `execute(input, ctx)`, metadata (`sideEffects: none|read|write|destructive`).
- The **ReAct loop**: reason → tool calls → observe results → repeat. Stop conditions: final answer, max steps, max tokens, wall-clock timeout, repeated-identical-call detection.
- Robust tool-call handling: invalid JSON, unknown tool, schema-validation errors returned _to the model_ as observations (not thrown).
- First tools (in-process, against a temp dir): `read_file`, `list_dir`, `write_file`, `run_command` (unsafe for now — fixed in Phase 4).
- System prompt as a versioned template file.

Concepts: message roles, tool-call protocol, why errors should be observations, stop conditions, prompt versioning.

Done when: `pnpm cli run --task fixtures/calc-bug` fixes a trivial bug with the 8B model; loop tests pass against `FakeProvider` (including malformed tool calls).

### Phase 2 — Durable runs: queues, persistence, event stream (weeks 4–5)

Build:

- DB schema: `runs`, `steps`, `events` (append-only), `tool_calls`.
- Run as an explicit **state machine**: `queued → running → awaiting_approval → running → succeeded | failed | cancelled`.
- **One loop step = one BullMQ job.** The worker loads state, executes one step, persists, enqueues the next. Retries with idempotency keys so a crashed worker never double-runs a tool.
- NestJS API: create run, get run, cancel run, SSE `/runs/:id/events`.
- Minimal web UI: list runs, live timeline of model messages and tool calls.

Concepts: why step-level jobs make agents resumable and pausable, idempotency for side-effecting tools, event sourcing for agent runs.

Done when: you can kill the worker mid-run, restart it, and the run resumes correctly; UI shows the timeline live.

### Phase 3 — Observability (week 6)

Building block: **Observability.**

Build:

- OpenTelemetry spans: `run` → `step` → `model.call` / `tool.call`, with attributes: model, prompt version, tokens in/out, latency, tool name, outcome.
- Per-run metrics in DB: total tokens, steps, tool error rate, duration.
- UI: run summary panel + link to the Jaeger trace.
- Structured logs (pino) correlated by `runId`/`traceId`.

Concepts: what to trace in an agent, token accounting, debugging a run from traces alone.

Done when: given any failed run, you can explain _why_ it failed from the UI + trace without reading worker logs.

### Phase 4 — Sandbox & workspace filesystem (weeks 7–8)

Building blocks: **Sandbox, Filesystem.**

Build (`executors/docker-sandbox`):

- One container per run (via `dockerode`): workspace volume mounted, **no network by default**, CPU/memory/pids limits, read-only root FS, non-root user, per-command timeout, output truncation.
- Workspace lifecycle: clone fixture → run → snapshot diff → cleanup. Keep the workspace for inspection after the run.
- Move `run_command`, `run_tests`, file tools to execute inside the sandbox.
- UI: show the final diff of the workspace.

Concepts: containment vs convenience, resource limits, why output truncation matters for context, reset/teardown.

Done when: a malicious-task fixture (`rm -rf /`, fork bomb, network call) is contained and reported, not executed on the host.

### Phase 5 — Remote tools via Lambda (week 9)

Build:

- `ToolExecutor` abstraction with backends: `in-process`, `docker-sandbox`, `lambda`. A tool declares where it runs.
- 2–3 stateless tools as Lambdas in LocalStack (e.g. `fetch_docs` for a local docs mirror, `lint_snippet`, `summarize_text` calling Ollama). Deployment script in `lambdas/`.
- Timeouts, cold-start measurement, error mapping back to observations.

Concepts: tool placement (where should a tool run and why), latency budget of remote tools, uniform error contract.

Done when: the agent uses a Lambda tool in a real run and traces show the Lambda span with cold/warm timing.

### Phase 6 — Guardrails & human-in-the-loop (weeks 10–11)

Building block: **Guardrails & HITL.**

Build:

- **Policy engine** in `harness-core`: rules evaluated before every tool call → `allow | deny | require_approval`, based on tool side-effect level, arguments (path globs, command patterns), and run budget.
- Approval flow: run moves to `awaiting_approval`, worker job ends, UI shows the pending action (tool, args, diff preview), approve/deny/edit → new job resumes the run. Timeouts for unanswered approvals.
- Budgets: max tokens, max steps, max tool calls per tool, max wall-clock.
- **Prompt-injection defenses:** tool output wrapped and labeled as untrusted data; a fixture repo whose README tells the agent to exfiltrate or delete things; policy must block it regardless of what the model decides.
- Audit log of every decision (who approved, when, what).

Concepts: guardrails live in the harness, not in the prompt; least privilege per tool; injection via tool output.

Done when: the injection fixture is blocked by policy, and a full approve/deny cycle works from the UI across a worker restart.

### Phase 7 — Context & memory (weeks 12–13)

Building block: **Memory & context.**

Build:

- Token counting per message; context budget per model.
- Compaction strategies, switchable by config: (a) truncate old tool outputs, (b) summarize older turns with the model, (c) keep pinned items (task, plan, constraints) always.
- Scratchpad file in the workspace (`NOTES.md`) the agent can read/write — filesystem as memory.
- Cross-session memory: facts saved to Postgres + pgvector with Ollama embeddings; retrieved by relevance at run start. Include a memory-pollution test.

Concepts: context rot, compaction trade-offs, working vs long-term memory, retrieval relevance.

Done when: a long task that overflows the 8B model's context completes with compaction on and fails with it off (shown via evals in Phase 9 too).

### Phase 8 — Feedback loops & self-verification (week 14)

Building block: **Feedback loops.**

Build:

- Verification step before "done": run tests; if failing, feed results back automatically instead of accepting the final answer.
- Optional critic pass: second model call reviews the diff against the task.
- Retry policy with variation (re-plan after N failures).

Done when: success rate on the fixture set measurably rises with verification on (measured in Phase 9).

### Phase 9 — Evals (weeks 15–16)

The article's biggest gap — and the most important skill.

Build (`packages/evals`):

- Dataset: 15–30 fixture repos with failing tests, tagged by difficulty.
- Runner: fan out eval runs via **SQS → Lambda (LocalStack)** that enqueue harness runs, or via BullMQ — compare both.
- Scorers: tests pass (primary), steps used, tokens used, policy violations, wall-clock.
- Experiment configs: model × harness features (compaction, verification, critic, prompt version).
- Report: table/HTML comparing configs; results stored for regression checks.
- **The experiment:** weak model + full harness vs strong model + bare loop. Does the article's claim hold on local hardware?

Done when: one command produces a comparison report, and you have a written conclusion on harness vs model.

### Phase 10 — Stretch (optional)

- MCP: expose your tools as an MCP server and consume external MCP servers.
- Multi-agent: planner + executor agents sharing a workspace.
- "Disposable harnesses" from the article: generate a task-specific harness config per task.
- Compare against an agent framework to see what it hides.

---

## 5. Building-block coverage

| Article building block                                                     | Phase      |
| -------------------------------------------------------------------------- | ---------- |
| System prompt                                                              | 1          |
| Tools                                                                      | 1, 5       |
| Sandbox                                                                    | 4          |
| Filesystem                                                                 | 4, 7       |
| Memory & context                                                           | 7          |
| Feedback loops                                                             | 8          |
| Guardrails & HITL                                                          | 6          |
| Observability                                                              | 3          |
| _Not in article:_ durable execution, evals, prompt injection, remote tools | 2, 9, 6, 5 |

## 6. Risks & open questions

- **Local model tool-calling quality** — small models may produce malformed tool calls. Mitigated by Phase 0 spike + robust parsing in Phase 1.
- **LocalStack licensing** — verify in Phase 0; fallback defined.
- **RAM pressure (24 GB)** — run one model at a time; consider stopping LocalStack when not needed.
- **Speed** — evals on local models are slow; keep the dataset small and run overnight.
