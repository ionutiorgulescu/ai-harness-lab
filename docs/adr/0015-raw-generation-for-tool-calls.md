# 0015. Read Qwen3 tool calls from the raw output

- **Status:** Accepted
- **Date:** 2026-12-10

## Context

A model writes a tool call as text: `<tool_call>{"name": …, "arguments": …}</tool_call>`.
Ollama's `/api/chat` parses that text into structured tool calls. When the JSON inside is
broken, it drops the call without a trace, and the gateway receives an empty reply.

With `run_python` this became the common case. Code inside a JSON string is where a small
model slips: qwen3:8b writes Python's `\'` (`print('NVDA\'s drawdown')`), which is not a JSON
escape. With the real prompt and tool, 3 out of 3 recorded replies were broken this way, and
the agent ended runs with "no answer". A line in the tool description asking the model not
to write `\'` made no difference (6 of 8 broken with and without it). The gateway's argument
repair (ADR 0011) never ran, because the call never reached it.

## Decision

**For a chat template we reproduce exactly, the gateway generates raw and reads the output
itself.**

- The gateway already renders the exact Qwen3 prompt to count tokens (`prompt.py`, tied to
  Ollama 0.40.2's template by its SHA-256). For a model with that template, a chat goes to
  `/api/generate` with `raw: true` and that prompt, and returns the model's text unparsed.
  Any other template still goes through `/api/chat`.
- `raw_output.py` splits the text into thinking, answer and `<tool_call>` blocks.
- `lenient_json.py` reads each block with two repairs that keep every character the model
  wrote: a raw line break inside a string is read as a line break, and an escape JSON doesn't
  have (`\'`, `\d`) is read as a backslash followed by that character, which is what it means
  in the code. `\'` → `'` would be wrong: `'NVDA's'` is a Python syntax error.
- A block that still can't be read becomes an invalid tool call with the reason. The agent
  loop already sends those back to the model, which writes the call again. Nothing is dropped
  silently.

## Consequences

- qwen3:8b's broken calls now run: the three recorded replies parse, and their code compiles.
- We own the prompt text for Qwen3 chats, not only for counting. An integration test proves
  it matches: for 8 conversation shapes, the raw prompt's token count equals the one
  `/api/chat` builds itself. A new Ollama template changes the hash, and that model falls
  back to `/api/chat` until we add it.
- Repairs are reported like the argument repairs (`ToolCall.repairs`), so the logs show how
  often the model needed one.
- This fixes the calls, not the code in them. The model can still write a wrong formula: see
  `get_risk_stats` in the Java service, and evals (block 9.x).
