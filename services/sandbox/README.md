# Sandbox image

The Python environment the agent's `run_python` tool runs code in: Python 3.14 with pandas,
numpy and matplotlib, run as an unprivileged user. Nothing else is installed.

The Java service starts one container from this image per call, with the network off, the
filesystem read-only and limits on memory, CPU, processes and time. Why, and what each lock
stops: [ADR 0014](../../docs/adr/0014-sandbox-for-agent-code.md).

## What code running here can use

| Path         | Access     | Contents                                                                                                     |
| ------------ | ---------- | ------------------------------------------------------------------------------------------------------------ |
| `/data`      | read-only  | Market data as CSV files, described in its own `README.md` (mounted by the runner; absent before any import) |
| `/workspace` | read-write | Scratch space and charts, a small tmpfs, gone after the call                                                 |
| `/tmp`       | read-write | A small tmpfs; matplotlib keeps its cache here                                                               |

## Commands

From the repository root:

| Command                                    | Does                                                                                                                                                 |
| ------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------- |
| `docker build -t sandbox services/sandbox` | Builds the image                                                                                                                                     |
| `services/sandbox/smoke/run.sh`            | Builds the image and runs `smoke/check.py` in it under the runner's locks: the libraries work, the network, the filesystem and root are out of reach |

## Changing the libraries

The versions are exact pins in `pyproject.toml`, because what the agent's code can import is
part of the tool. To change one, edit `pyproject.toml`, run `uv lock` in this folder, and
check every locked package is at least two weeks old. Dependabot does the same weekly.
