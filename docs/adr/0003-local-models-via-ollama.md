# 0003. Local models via Ollama on the host

- **Status:** Accepted
- **Date:** 2026-12-02
- **Refined by:** [0007](0007-model-roles.md) (model roles and sizes)

## Context

The project must run fully locally at zero API cost, on an Apple Silicon laptop with 24 GB RAM. Docker on macOS cannot use the Apple GPU.

## Decision

Use **Ollama running natively on the host** (Metal acceleration), reached from containers via `host.docker.internal`. Models are chosen in block 1.1 by testing tool-calling reliability: a small, a default (~8B) and a large (~14B) model. The core talks to models only through `ModelProvider`, so hosted providers could be added later.

## Consequences

- No cost, no data leaves the machine, fully reproducible.
- Small local models are weaker at tool calling and arithmetic; the harness must handle malformed tool calls and push computation into tools and the sandbox.
- Only one model fits in memory comfortably at a time; evals run models sequentially.
