"""Reading a Qwen3 model's raw output: its thinking, its answer and its tool calls.

Ollama's /api/chat does this for us, but drops a tool call whose JSON it can't parse without a
trace: the agent sees an empty reply. Generating raw and parsing here keeps every call. One we
can read (with lenient_json's lossless repairs) is proposed as usual; one we can't goes back
as a problem the model is told about, so it can write the call again.

The format, as the Qwen3 chat template asks for it:

    <think>reasoning</think>          (only when thinking; empty otherwise)
    text of the answer
    <tool_call>
    {"name": "get_quote", "arguments": {"symbol": "KO"}}
    </tool_call>
"""

import json
import re
import secrets
from collections.abc import Iterator
from dataclasses import dataclass

from ai_gateway.providers.base import ProposedToolCall
from ai_gateway.providers.lenient_json import loads_all

_THINK_START, _THINK_END = "<think>", "</think>"
_CALL_START, _CALL_END = "<tool_call>", "</tool_call>"
_NAME = re.compile(r'"name"\s*:\s*"([^"\\]{1,64})"')  # to name a call we can't parse
_FORMAT = 'Write each call as {"name": "<tool>", "arguments": {...}} in valid JSON.'


@dataclass(frozen=True, slots=True)
class RawOutput:
    content: str
    thinking: str | None
    tool_calls: tuple[ProposedToolCall, ...]


def parse_raw_output(text: str) -> RawOutput:
    thinking, rest = _split_thinking(text)
    content: list[str] = []
    calls: list[ProposedToolCall] = []
    position = 0
    while (start := rest.find(_CALL_START, position)) >= 0:
        content.append(rest[position:start])
        end = rest.find(_CALL_END, start)
        block = rest[start + len(_CALL_START) : end if end >= 0 else len(rest)]
        calls.extend(_calls(block, finished=end >= 0))
        position = len(rest) if end < 0 else end + len(_CALL_END)
    content.append(rest[position:])
    return RawOutput("".join(content).strip(), thinking, tuple(calls))


def _split_thinking(text: str) -> tuple[str | None, str]:
    stripped = text.lstrip()
    if not stripped.startswith(_THINK_START):
        return None, text
    body = stripped[len(_THINK_START) :]
    end = body.find(_THINK_END)
    if end < 0:  # cut off while thinking
        return body.strip() or None, ""
    return body[:end].strip() or None, body[end + len(_THINK_END) :]


def _calls(block: str, *, finished: bool) -> Iterator[ProposedToolCall]:
    try:
        values, repairs = loads_all(block)
    except json.JSONDecodeError as error:
        name = match.group(1) if (match := _NAME.search(block)) else "unknown"
        why = "was cut off" if not finished else f"is not valid JSON ({error})"
        yield _problem(name, block.strip(), f"The tool call {why}. {_FORMAT}")
        return
    if not values:
        yield _problem("unknown", "", f"The tool call is empty. {_FORMAT}")
    for value in values:
        if (
            isinstance(value, dict)
            and isinstance(name := value.get("name"), str)
            and "arguments" in value
        ):
            yield ProposedToolCall(
                id=_new_id(), name=name, arguments=value["arguments"], repairs=tuple(repairs)
            )
        else:
            name = value.get("name") if isinstance(value, dict) else None
            yield _problem(
                name if isinstance(name, str) else "unknown",
                value,
                f"The tool call needs a name and arguments. {_FORMAT}",
            )


def _problem(name: str, raw: object, problem: str) -> ProposedToolCall:
    return ProposedToolCall(id=_new_id(), name=name, arguments=raw, problem=problem)


def _new_id() -> str:
    return f"call_{secrets.token_hex(4)}"  # like Ollama's ids: unique within a conversation
