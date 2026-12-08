# 0007. Model roles: fast default, large model for evals only

- **Status:** Accepted
- **Date:** 2026-12-08
- **Refines:** [0003](0003-local-models-via-ollama.md) (model sizes)

## Context

ADR 0003 planned a ~14B "large" model. Newer 27–30B open models are available and the
harness-vs-model experiment is more meaningful with a bigger gap between model sizes.
Their smallest official builds are 17–19 GB, on a 24 GB machine that also runs Docker,
an IDE and a browser. Measurements are in [docs/notes/local-models.md](../notes/local-models.md).

## Decision

Three model roles, configured by name rather than hard-coded:

- **Default: `qwen3:8b`** — development and normal agent runs (0.8 s median per call).
- **Strong: `qwen3.8:27b`** — eval comparisons only, run when the machine is otherwise idle.
- **Weak: ~1.7B model** — chosen when the evals are built (block 3.4).

Ollama runs with memory-saving settings from `scripts/ollama-serve.sh`.

## Consequences

- Development stays fast; the large model never slows the inner loop.
- The headline experiment compares an 8B model with the full harness against a 27B model
  with a bare loop: a 3.4× parameter gap instead of ~1.75×.
- Eval runs with the strong model are slow and sensitive to memory pressure; the eval
  runner must warm the model up, run sequentially and record timings separately from
  accuracy so that swapping doesn't distort results.
- The tool-calling spike didn't separate the models (both 15/15); model quality differences
  will only show in multi-step evals.
