"""Our token counts against Ollama's own, on the conversation shapes the agent produces.

Needs a local Ollama with qwen3:8b: `uv run pytest -m ollama` (skipped by default and in CI).
Each case is counted by the gateway, then sent to Ollama's /api/chat (which renders the
chat template itself) for one generated token; the prompt token count Ollama reports must
match exactly. The same check proves our raw generation sends the prompt /api/chat would.
"""

from collections.abc import AsyncIterator

import httpx2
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
from ai_gateway.providers.ollama import (
    LoadOptions,
    OllamaProvider,
    create_ollama_client,
    wire,
)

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
async def client() -> AsyncIterator[httpx2.AsyncClient]:
    async with create_ollama_client("http://127.0.0.1:11434", 300) as client:
        yield client


async def chat_prompt_tokens(client: httpx2.AsyncClient, call: ModelCall) -> int:
    """Prompt tokens as Ollama's own /api/chat counts them, rendering its template itself."""
    response = await client.post("/api/chat", json=wire.chat_request(call, LoadOptions()))
    response.raise_for_status()
    return wire.parse_chat_reply(response.content).usage.prompt_tokens


@pytest.mark.parametrize("case", CASES)
async def test_count_matches_ollama(client: httpx2.AsyncClient, case: str) -> None:
    messages, tools, think = CASES[case]
    call = ModelCall(MODEL, messages, tools, ChatOptions(think=think))
    one_token = ModelCall(MODEL, messages, tools, ChatOptions(think=think, max_tokens=1))

    counted = await OllamaProvider(client).count_tokens(call)

    assert counted == await chat_prompt_tokens(client, one_token)


@pytest.mark.parametrize("case", CASES)
async def test_raw_generation_sends_the_prompt_chat_would(
    client: httpx2.AsyncClient, case: str
) -> None:
    messages, tools, think = CASES[case]
    one_token = ModelCall(MODEL, messages, tools, ChatOptions(think=think, max_tokens=1))

    raw = await OllamaProvider(client).chat(one_token)  # Qwen3: generated raw

    assert raw.usage.prompt_tokens == await chat_prompt_tokens(client, one_token)
