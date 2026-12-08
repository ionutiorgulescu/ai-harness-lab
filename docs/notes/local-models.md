# Local models: measurements and choices

Block 1.1, step 7. Machine: Apple M4 Pro, 24 GB unified memory, Ollama 0.40.2.
Ollama started with `pnpm ollama:serve` (one model loaded, one request at a time,
flash attention, 8-bit KV cache, 16K context).

## Tool-calling spike

`pnpm spike:tools --models <model> --runs 3` — 5 cases × 3 runs, temperature 0, thinking off.
Cases: one simple call, picking the right tool out of four, exact date arguments,
two calls in one turn, and answering _without_ a tool when none is needed.

| Model         | Size            | Runtime   | Pass  | Median latency | Tokens/s | Wall time (16 calls) | Free memory while loaded |
| ------------- | --------------- | --------- | ----- | -------------- | -------- | -------------------- | ------------------------ |
| `qwen3:8b`    | 5.2 GB (Q4_K_M) | llama.cpp | 15/15 | 0.8 s          | 44       | 19 s                 | ~52%                     |
| `qwen3.8:27b` | 18 GB (NVFP4)   | MLX       | 15/15 | 3.2 s          | 22       | 2 min 44 s           | ~7%, heavy swapping      |

Observations:

- **Both models aced the spike.** It checks single-turn tool-call mechanics, which modern
  models handle well. It does not separate them on multi-step reasoning; the evals in
  block 3.4 do that.
- **`qwen3.8:27b` fits on the GPU** (`ollama ps`: 100% GPU) without raising macOS's GPU
  memory limit, but it leaves the machine with ~7% free memory. macOS swaps other apps out,
  and prompt processing occasionally stalls: the same short prompt took 35 s once and 0.6 s
  the next time. The first request after loading took over 5 minutes.
- **Warm generation of the 27B model is fine (12–22 tokens/s)**; the problem is memory
  pressure, not compute.
- `qwen3:8b` is about 4× faster per call and ~9× faster in wall time, with the machine
  staying responsive.

## Decision

See [ADR 0007](../adr/0007-model-roles.md).

| Role    | Model                                                 | Used for                                                            |
| ------- | ----------------------------------------------------- | ------------------------------------------------------------------- |
| Default | `qwen3:8b`                                            | Day-to-day development and most agent runs                          |
| Strong  | `qwen3.8:27b`                                         | Eval comparisons, run with nothing else heavy open (e.g. overnight) |
| Weak    | to be chosen (`qwen3:1.7b` or `lfm3:1.7b`, ~1–1.4 GB) | The "small model + strong harness" experiment                       |

## Running the strong model well

- Start Ollama with `pnpm ollama:serve`, not the menu-bar app (which ignores these settings).
- Close memory-heavy apps and stop unrelated Docker containers before eval runs.
- Lowering Docker Desktop's memory limit to ~4 GB caps the VM; Postgres and Redis use < 50 MB.
- Expect the first request after loading to be slow; the eval runner should send a warm-up call.
