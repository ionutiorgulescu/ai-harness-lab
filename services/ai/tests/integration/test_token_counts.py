"""Our token counts against Ollama's own, on the conversation shapes the agent produces.

Needs a local Ollama with qwen3:8b: `uv run pytest -m ollama` (skipped by default and in CI).
Each case is counted by the gateway, then sent to Ollama for one generated token; the
prompt token count Ollama reports must match exactly.
"""

from collections.abc import AsyncIterator

import pytest

from ai_gateway.chat.messages import (
    AssistantMessage,
    ChatOptions,
    Message,
    SystemMessage,
    ToolCall,
    ToolDefinition,
    ToolMessage,
    UserMessage,
)
from ai_gateway.providers.base import ModelCall
from ai_gateway.providers.ollama import OllamaProvider, create_ollama_client

pytestmark = [pytest.mark.ollama, pytest.mark.anyio]

MODEL = "qwen3:8b"

QUOTE = ToolDefinition(
    name="get_quote",
    description="Latest price for a US stock <symbol> & more",
    parameters={
        "type": "object",
        "properties": {
            "symbol": {"type": "string", "pattern": "^[A-Z]{1,5}$", "description": "Ticker"}
        },
        "required": ["symbol"],
        "additionalProperties": False,
    },
)
HISTORY = ToolDefinition(
    name="get_history",
    description="Daily closes",
    parameters={
        "type": "object",
        "properties": {
            "symbol": {"type": "string"},
            "days": {"type": "integer", "minimum": 1},
            "fields": {"type": "array", "items": {"type": "string", "enum": ["open", "close"]}},
            "adjust": {"type": ["boolean", "null"]},
            "window": {
                "type": "object",
                "properties": {"z_end": {"type": "string"}, "a_start": {"type": "string"}},
            },
            "mode": {"anyOf": [{"type": "string"}, {"type": "integer"}]},
            "currency": {"$ref": "#/$defs/currency"},
        },
        "required": ["symbol", "days"],
        "$defs": {"currency": {"type": "string", "enum": ["USD", "EUR"], "x": 1234567.0}},
    },
)
QUOTE_CALL = ToolCall(id="c1", name="get_quote", arguments={"symbol": "KO"})
HISTORY_CALL = ToolCall(
    id="c2",
    name="get_history",
    arguments={
        "symbol": "KO",
        "days": 14,
        "price": 61.2,
        "big": 1e21,
        "tiny": 1e-7,
        "nested": {"z": [1, 2.5, None, True], "a": "x<y&z"},
    },
)
LONG = " ".join(f"On day {i} KO closed at {60 + i % 7}.{i % 10} dollars." for i in range(300))


def user(text: str) -> UserMessage:
    return UserMessage(role="user", content=text)


def system(text: str) -> SystemMessage:
    return SystemMessage(role="system", content=text)


def assistant(text: str = "", *calls: ToolCall) -> AssistantMessage:
    return AssistantMessage(role="assistant", content=text, tool_calls=calls)


def result(call_id: str, text: str) -> ToolMessage:
    return ToolMessage(role="tool", tool_call_id=call_id, content=text)


CASES: dict[str, tuple[list[Message], list[ToolDefinition], bool]] = {
    "user": ([user("Hello there")], [], False),
    "user, thinking": ([user("Hello there")], [], True),
    "two system messages": ([system("Rule one."), system("Rule two."), user("Hi")], [], False),
    "tools": ([system("Be brief."), user("History of KO?")], [QUOTE, HISTORY], False),
    "tool round trip": (
        [
            user("KO?"),
            assistant("", QUOTE_CALL, HISTORY_CALL),
            result("c1", "61.2"),
            result("c2", '{"closes": [60.1]}'),
            assistant("KO is $61.20."),
            user("And PEP?"),
        ],
        [QUOTE, HISTORY],
        False,
    ),
    "repeated roles": ([user("One."), user("Two."), assistant("A"), assistant("B")], [], False),
    "unicode": ([user("Café 📈 中文 — “quotes” \t tabs\r\nnewlines")], [], False),
    "long": ([system("Analyse."), user(LONG)], [QUOTE, HISTORY], False),
}


@pytest.fixture
async def ollama() -> AsyncIterator[OllamaProvider]:
    async with create_ollama_client("http://127.0.0.1:11434", 300) as client:
        yield OllamaProvider(client)


@pytest.mark.parametrize("case", CASES)
async def test_count_matches_ollama(ollama: OllamaProvider, case: str) -> None:
    messages, tools, think = CASES[case]
    call = ModelCall(MODEL, messages, tools, ChatOptions(think=think))
    one_token = ModelCall(MODEL, messages, tools, ChatOptions(think=think, max_tokens=1))

    counted = await ollama.count_tokens(call)
    reply = await ollama.chat(one_token)

    assert counted == reply.usage.prompt_tokens
