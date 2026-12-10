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

## Tool calls from the raw output

For Qwen3 models the gateway writes the prompt itself (the same text Ollama's `/api/chat`
would build) and asks Ollama for the raw output. It then reads the thinking, the answer and
the `<tool_call>` blocks itself ([`raw_output.py`](src/ai_gateway/providers/ollama/raw_output.py)).
`/api/chat` drops a tool call whose JSON it can't parse without a trace; here a broken call
is repaired when that keeps every character ([`lenient_json.py`](src/ai_gateway/providers/lenient_json.py):
Python's `\'` inside a JSON string, raw line breaks), or else returned as an invalid call the
model is told about. Other models go through `/api/chat`. Why:
[ADR 0015](../../docs/adr/0015-raw-generation-for-tool-calls.md).

`uv run pytest -m ollama` (needs Ollama with qwen3:8b) checks the raw prompt against
Ollama's own: same token count for every conversation shape.

## Docker

```bash
docker build -t ai-gateway services/ai
docker run --rm -p 127.0.0.1:8100:8100 \
  -e OLLAMA_BASE_URL=http://host.docker.internal:11434 ai-gateway
```

The image runs as a non-root user, logs JSON (`LOG_FORMAT=json`), and has a health check on
`/health`. Ollama runs on the host (ADR 0003), so the container reaches it through
`host.docker.internal`.
