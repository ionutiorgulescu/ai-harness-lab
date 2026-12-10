# 0014. Sandbox for the agent's code: a locked-down Docker container per call

- **Status:** Accepted
- **Date:** 2026-12-10

## Context

The read-only market tools (block 3.2) answer fixed questions. Anything else, such as a
maximum drawdown, a rolling volatility or a chart, needs computation, and small local models
are bad at arithmetic (ADR 0003). The `run_python` tool lets the agent write pandas code and
run it.

That code is untrusted. A confused model can write a loop that never ends or load more data
than fits in memory. A prompt-injected model (through a news headline, for example) can try
to delete files, read secrets, or send data out. The code must run somewhere it can do none
of that, and the host must stay responsive whatever it does.

Options considered:

1. **Run it in-process or as a child process of the service.** Fast, but nothing stops it
   reading the service's files and environment or opening connections.
2. **A container per call, locked down with Docker's own options.** Every call starts clean;
   the locks are enforced by the Linux kernel (namespaces, cgroups, seccomp).
3. **A stronger runtime: gVisor (`runsc`), Firecracker or Kata microVMs.** A separate kernel
   or a user-space kernel between the code and the host's kernel.
4. **A hosted code-execution service.** Contradicts local-only (ADR 0003).

## Decision

**A fresh Docker container per `run_python` call**, from a dedicated image
(`services/sandbox`), started by the Java service through `docker-java` (block 3.3).

- **The image** holds Python 3.14 with pandas, numpy and matplotlib at exact versions from a
  lockfile, nothing else: no compilers, no network tools. It runs as user 10001. Base image
  pinned by digest; Dependabot proposes updates after a 14-day cooldown.
- **The locks are set by the runner, not the image**, so code in the container cannot remove
  them:

  | Lock                 | Setting                                                 | Stops                                                                   |
  | -------------------- | ------------------------------------------------------- | ----------------------------------------------------------------------- |
  | No network           | `--network none`                                        | Sending data out, downloading code                                      |
  | Read-only filesystem | `--read-only`; small `tmpfs` at `/workspace` and `/tmp` | Changing the image, keeping anything                                    |
  | Not root             | `--user 10001:10001`                                    | Root inside the container                                               |
  | No privileges        | `--cap-drop ALL`, `--security-opt no-new-privileges`    | Escalating through capabilities, setuid                                 |
  | Process limit        | `--pids-limit 64`                                       | Fork bombs                                                              |
  | Memory and CPU       | 512 MB with no swap, 1 CPU                              | Exhausting the host                                                     |
  | Wall-clock timeout   | The runner kills the container (30 s)                   | Infinite loops                                                          |
  | Output cap           | stdout and stderr truncated                             | Flooding the model's context                                            |
  | Isolated interpreter | `python -I`                                             | Environment variables and the current folder changing what Python loads |

- **Data comes in read-only.** The container can't reach Postgres. The service exports the
  market data to CSV files (one price file per ticker, plus securities, dividends, splits and
  financials) and copies them into a Docker volume through Docker's archive API, mounted
  read-only at `/data`. The volume is named after a hash of its content: new data goes into a
  new volume, so a run never sees a half-written refresh, and old volumes are removed once
  unused. News is left out: headlines are untrusted text and code has no use for them.
- **Every container is removed** after the call, whatever happened, so no state carries from
  one call to the next.

## Consequences

- The agent can compute what no fixed tool offers, and every computation is reproducible:
  same code, same data, same image, same result. Reproducible is not correct: a small model
  often writes the wrong formula, so the figures asked for most (drawdown, volatility) are a
  tested tool, `get_risk_stats`, and `run_python` covers the rest.
- Each call costs about a second (container start plus importing pandas). Fine for an agent
  step that already waits seconds on the model.
- The service needs the Docker socket. Whoever holds it controls Docker on the host, so it is
  given to the Java service only, never to the sandbox, and the sandbox never sees it.
- **A container is not a VM**: it shares the host's Linux kernel, so a kernel bug could let
  code escape. On macOS, Docker Desktop adds a Linux VM between the container and the Mac.
  For a local research tool running a local model's code this is an acceptable boundary; the
  next step up is gVisor (`--runtime runsc`), a one-setting change in the runner once
  installed. Recorded in the threat model (block 4.2).
- `services/sandbox/smoke/run.sh` checks the image and the locks in CI; the runner's own
  tests run hostile code (block 3.3) to prove each lock holds.
