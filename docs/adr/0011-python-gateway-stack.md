# 0011. Python gateway stack: uv, FastAPI, Pydantic, async httpx2, strict checks

- **Status:** Accepted
- **Date:** 2026-12-09 (decided in block 2.1, recorded after the gateway was built)

## Context

The model gateway (ADR 0008) sits between the Java service and Ollama. It is stateless and
never executes or authorizes tools: it renders prompts, counts tokens, calls the model and
validates the tool calls the model proposes. Python is the language of that ecosystem
(tokenizers, model tooling), but Python projects are easy to leave loosely typed and loosely
packaged, and this service must honour a hand-written contract (ADR 0010).

Choices to make:

1. **Packaging and environments.** pip with requirements files, Poetry, or uv.
2. **Web framework.** Flask, Django, or FastAPI.
3. **HTTP client to Ollama.** `requests` (blocking) or an async client.
4. **How strict the checks are**, and whether module boundaries are enforced.

## Decision

- **Python 3.14, managed by [uv](https://docs.astral.sh/uv/).** The interpreter is pinned in
  `.python-version`, dependencies are locked in `uv.lock`, and `uv run` executes everything in
  the project's environment: one tool in place of pyenv, pip, venv and Poetry, much faster. The
  code lives in a `src/` layout, so tests import the installed package, never loose files.
- **FastAPI with Pydantic v2** for HTTP. Requests and responses are Pydantic models, validated
  on the way in and out. FastAPI's own generated OpenAPI is switched off: the hand-written
  contract is the truth (ADR 0010), and Schemathesis tests the service against it.
- **Async all the way: [httpx2](https://pypi.org/project/httpx2/)** calls Ollama with explicit
  timeouts, so one slow model call never blocks other requests.
- **Configuration with pydantic-settings**, validated at start-up (fail fast), with the same
  rule as the rest of the repository: error messages never include secret values.
- **Logs with structlog:** JSON unless the output is a terminal, numbers only (token counts,
  timings), never prompt or reply text.
- **Errors as RFC 9457 problem responses** with a stable `type` per error.
- **Checks that fail CI:**
  - ruff for linting and formatting (ESLint and Prettier in one tool), including security
    rules and a ban on `print`;
  - mypy `--strict` with no hand-written `Any`, like `tsc --strict` with `no-explicit-any`;
  - import-linter for layers: each module imports only from the layers below it, and only the
    HTTP layer and the composition root know about FastAPI;
  - pytest with warnings as errors; tests that need a real Ollama are marked and skipped by
    default.
- **Docker image** built with uv from pinned base images (by digest), running as a non-root
  user.

## Consequences

- One command (`uv run …`) gives every developer and CI the same interpreter and packages.
- Type errors and layer violations show up in CI, not at runtime; the provider and check
  layers can be tested without starting a web server.
- Strict typing costs time with libraries that ship weak types (stubs such as
  `types-jsonschema` fill the gaps).
- httpx2 is younger than httpx; if it stalls, the provider layer is the only code to change,
  since it alone talks HTTP to Ollama.
- The Python and Java services follow the same rules (fail-fast configuration, JSON logs,
  problem responses), so operating them feels the same.
