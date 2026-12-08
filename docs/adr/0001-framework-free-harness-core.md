# 0001. Framework-free harness core

- **Status:** Superseded by [0008](0008-service-split.md) on 2026-12-08
- **Date:** 2026-12-02

> **Superseded.** The agent loop moved to Java. The principle survives: the Java `core` module has no Spring dependency, enforced by Gradle and ArchUnit. Kept as a record of the original design.

## Context

Agent frameworks (LangChain, provider agent SDKs) hide the mechanisms this project exists to build and evaluate: the reasoning loop, tool dispatch, context management and guardrails. At the same time the system needs real infrastructure — HTTP API, queues, database, containers — which tends to leak into business logic.

## Decision

`packages/harness-core` is plain TypeScript with **no imports** from NestJS, BullMQ, Drizzle, Docker or any model SDK. It defines interfaces (`ModelProvider`, `Tool`, `ToolExecutor`, `RunStore`, `PolicyEngine`) and pure logic. Infrastructure lives in adapter packages and apps. The rule is enforced by lint (`no-restricted-imports` / dependency-cruiser), so CI fails on a violation.

## Consequences

- The core is unit-testable with a scripted fake model: fast, deterministic, no LLM in CI.
- The same core runs from the CLI, the queue worker and the eval runner.
- More interfaces and wiring code than using a framework; accepted, since the mechanisms are the point.
