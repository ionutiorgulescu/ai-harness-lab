# 0008. Service split: Java control plane, Python model gateway

- **Status:** Accepted
- **Date:** 2026-12-08
- **Supersedes:** [0001](0001-framework-free-harness-core.md), [0002](0002-step-level-durable-execution.md)

## Context

The first design was a single TypeScript backend (NestJS, BullMQ, a framework-free
`harness-core` package). The project changed direction: the API is to be built in Java, and
model access in Python, where most of the LLM tooling ecosystem lives (tokenizers, embedding
libraries, evaluation tools).

Splitting a system across languages only pays off if each side has a clear, narrow job.
The main risk is splitting the agent loop itself, so that neither service fully owns a run.

Options considered:

1. **Java only** (Spring AI or a hand-written Ollama client). One runtime, but the model side
   would not use the Python ecosystem.
2. **Python agent, Java CRUD API.** The agent loop, tools and policy in Python; Java just
   stores data. Java becomes a thin wrapper and the interesting work is all in one place.
3. **Java control plane, Python model gateway.** Java owns runs end to end; Python is a
   stateless service that talks to the model and returns validated proposals.

## Decision

Option 3. Each runtime has one job:

| Service                | Language             | Owns                                                                                                                                                                           |
| ---------------------- | -------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `services/api`         | Java 25, Spring Boot | REST + SSE API, run state machine, step queue, the agent loop, tool execution, policy engine, approvals, persistence                                                           |
| `services/ai`          | Python, FastAPI      | Chat with Ollama, tool-call parsing and argument validation against JSON Schema, token counting, context compaction, embeddings. **Stateless:** no database, no tool execution |
| `apps/web`             | TypeScript, React    | Watching runs and approving actions                                                                                                                                            |
| `packages/market-data` | TypeScript           | Downloading the market-data snapshot (done)                                                                                                                                    |

**The gateway proposes, Java decides.** Python never executes a tool and never authorizes
an action. Every tool call it returns is a proposal that Java's policy engine allows, denies
or sends for human approval. Model output is untrusted input to Java, the same as a request
body from the internet.

Two principles from the superseded ADRs carry over unchanged:

- **Framework-free core (from 0001).** The agent loop, tool contract, policy engine and
  context budget live in a Java `core` module with no Spring dependency. Gradle module
  dependencies and ArchUnit tests enforce it (block 3.1), replacing the TypeScript lint rule.
- **Step-level durable execution (from 0002).** A run is a state machine in Postgres and each
  loop step is one queue job, so runs survive crashes and can wait for approval indefinitely.
  BullMQ is dropped; the queue transport is decided in ADR 0013 (block 4.1).

## Consequences

- A prompt-injected or misbehaving model can only produce proposals; authorization stays in
  one service with one policy engine.
- The gateway can be restarted, replaced or scaled without losing run state, and a scripted
  fake model in it makes Java's integration tests deterministic.
- Each step adds a local HTTP hop (milliseconds, against model calls that take seconds).
- The interface between the services must be explicit and versioned: see ADR 0010.
- Two more toolchains (Gradle, uv) and two CI jobs. Accepted: building both services
  properly is an explicit goal of the project.
- Tracing has to cross a process boundary; W3C `traceparent` headers carry the run and
  trace IDs into the gateway's logs.
