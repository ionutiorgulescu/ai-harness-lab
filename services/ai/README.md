# ai-gateway

Python model gateway: the stateless service between the Java control plane and Ollama.
See [ADR 0008](../../docs/adr/0008-service-split.md) for its role.

```bash
pnpm ai:serve    # from the repository root: start on http://127.0.0.1:8100 using .env

cd services/ai
uv sync          # create .venv and install the locked dependencies
uv run pytest    # tests
uv run ruff check . && uv run ruff format --check . && uv run mypy && uv run lint-imports
```

Configuration comes from environment variables, validated at start-up by
[`config.py`](src/ai_gateway/config.py). The variables and their defaults are listed in the
repository's [`.env.example`](../../.env.example).

Logs are human-readable in a terminal and one JSON object per line otherwise (Docker, CI).

## Scripted mode (no model)

`AI_PROVIDER=fake` replaces Ollama with replies played in order from the JSON file in
`AI_FAKE_SCRIPT`, one per `/v1/chat` call. Everything else stays real: the tool-call schema
checks and repairs, the problem responses, the logs. The Java service's end-to-end test runs
this image that way, so its test is deterministic without a model.

```json
[
  {
    "tool_calls": [
      {
        "name": "get_prices",
        "arguments": { "symbol": "ACME", "from": "2023-01-01", "to": "2023-12-31" }
      }
    ]
  },
  { "content": "ACME returned 27.50% in 2023." }
]
```

## Docker

```bash
docker build -t ai-gateway services/ai
docker run --rm -p 127.0.0.1:8100:8100 \
  -e OLLAMA_BASE_URL=http://host.docker.internal:11434 ai-gateway
```

The image runs as a non-root user, logs JSON (`LOG_FORMAT=json`), and has a health check on
`/health`. Ollama runs on the host (ADR 0003), so the container reaches it through
`host.docker.internal`.
