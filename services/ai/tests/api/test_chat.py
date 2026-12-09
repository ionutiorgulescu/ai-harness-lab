from dataclasses import replace

import pytest
from fastapi.testclient import TestClient

from ai_gateway.chat.messages import ChatOptions, ToolDefinition, UserMessage
from ai_gateway.providers.base import (
    ModelNotFoundError,
    ModelReply,
    ModelResponseError,
    ModelTimeoutError,
    ModelUnavailableError,
    ProviderError,
    Timings,
    Usage,
)
from ai_gateway.providers.fake import FakeProvider, scripted_reply
from tests.support import LogLines

QUOTE_TOOL = {
    "name": "get_quote",
    "description": "Latest price",
    "parameters": {
        "type": "object",
        "properties": {"symbol": {"type": "string"}, "limit": {"type": "integer"}},
        "required": ["symbol"],
    },
}
HELLO = {"messages": [{"role": "user", "content": "Hello"}]}
REPLY = ModelReply(
    model="qwen3:8b",
    content="Hi!",
    thinking=None,
    tool_calls=(),
    stopped_by="end",
    usage=Usage(prompt_tokens=12, completion_tokens=3),
    timings=Timings(total_ms=250.5, load_ms=1.5, prompt_ms=40, generation_ms=200),
)


def test_returns_the_reply_in_the_contract_shape(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    fake_provider.will_reply(REPLY)

    response = client.post("/v1/chat", json=HELLO)

    assert response.status_code == 200
    assert response.json() == {
        "model": "qwen3:8b",
        "message": {"role": "assistant", "content": "Hi!", "tool_calls": []},  # no thinking
        "invalid_tool_calls": [],
        "finish_reason": "stop",
        "usage": {"prompt_tokens": 12, "completion_tokens": 3},
        "timings": {"total_ms": 250.5, "load_ms": 1.5, "prompt_ms": 40, "generation_ms": 200},
    }


def test_passes_the_request_to_the_provider(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    fake_provider.will_reply(REPLY)

    client.post(
        "/v1/chat",
        json=HELLO | {"tools": [QUOTE_TOOL], "options": {"temperature": 0, "max_tokens": 50}},
    )

    [call] = fake_provider.calls
    assert call.model == "qwen3:8b"  # the configured default
    assert call.messages == [UserMessage(role="user", content="Hello")]
    assert call.tools == [ToolDefinition.model_validate(QUOTE_TOOL)]
    assert call.options == ChatOptions(temperature=0, max_tokens=50)


def test_without_max_tokens_the_reply_gets_the_room_left(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    fake_provider.window = 100  # the fake counts one token per word: "Hello" is 1
    fake_provider.will_reply(REPLY)

    client.post("/v1/chat", json=HELLO)

    [call] = fake_provider.calls
    assert call.options.max_tokens == 99


def test_a_conversation_that_does_not_fit_is_a_422_problem(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    fake_provider.window = 10
    body = {"messages": [{"role": "user", "content": "one two three four"}]}

    response = client.post("/v1/chat", json=body | {"options": {"max_tokens": 7}})

    assert response.status_code == 422
    assert response.headers["content-type"] == "application/problem+json"
    assert response.json() == {
        "type": "urn:ai-gateway:problem:context-overflow",
        "title": "Context overflow",
        "status": 422,
        "detail": "The prompt is 4 tokens of the model's 10, which leaves no room for a reply "
        "of 7.",
        "prompt_tokens": 4,
        "max_tokens": 7,
        "context_window": 10,
    }
    assert fake_provider.calls == []  # the model is never called


def test_the_request_can_choose_the_model(client: TestClient, fake_provider: FakeProvider) -> None:
    fake_provider.will_reply(REPLY)

    client.post("/v1/chat", json=HELLO | {"model": "llama3.2:3b"})

    assert fake_provider.calls[0].model == "llama3.2:3b"


def test_tool_calls_are_checked_before_they_are_returned(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    fake_provider.will_reply(
        scripted_reply(
            tool_calls=[
                ("get_quote", {"symbol": "KO", "limit": "5"}),  # repairable
                ("get_quote", {"limit": 5}),  # missing symbol
                ("buy_stock", {"symbol": "KO"}),  # never offered
            ]
        )
    )

    body = client.post("/v1/chat", json=HELLO | {"tools": [QUOTE_TOOL]}).json()

    assert body["finish_reason"] == "tool_calls"
    assert body["message"]["tool_calls"] == [
        {
            "id": "call_0",
            "name": "get_quote",
            "arguments": {"symbol": "KO", "limit": 5},
            "repairs": ['/limit: "5" → 5'],
        }
    ]
    assert [(call["id"], call["name"]) for call in body["invalid_tool_calls"]] == [
        ("call_1", "get_quote"),
        ("call_2", "buy_stock"),
    ]
    assert body["invalid_tool_calls"][0] == {
        "id": "call_1",
        "name": "get_quote",
        "raw_arguments": {"limit": 5},
        "errors": [{"path": "", "message": "'symbol' is a required property"}],
    }


def test_a_reply_cut_off_by_max_tokens(client: TestClient, fake_provider: FakeProvider) -> None:
    fake_provider.will_reply(replace(REPLY, stopped_by="max_tokens"))

    assert client.post("/v1/chat", json=HELLO).json()["finish_reason"] == "length"


def test_thinking_is_returned_when_the_model_thought(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    fake_provider.will_reply(replace(REPLY, thinking="The user greets me."))

    body = client.post("/v1/chat", json=HELLO | {"options": {"think": True}}).json()

    assert body["message"]["thinking"] == "The user greets me."


def test_logs_numbers_but_never_the_conversation(
    client: TestClient, fake_provider: FakeProvider, json_logs: LogLines
) -> None:
    fake_provider.will_reply(REPLY)

    client.post("/v1/chat", json={"messages": [{"role": "user", "content": "my secret plan"}]})

    [line] = [line for line in json_logs() if line["event"] == "model call"]
    assert line["prompt_tokens"] == 12
    assert line["tool_calls"] == 0
    everything_logged = str(json_logs())
    assert "secret" not in everything_logged  # the prompt
    assert "Hi!" not in everything_logged  # the reply


# --- Errors -----------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("body", "path", "message"),
    [
        ({"messages": []}, "/messages", "at least 1 item"),
        ({}, "/messages", "Field required"),
        (HELLO | {"stream": True}, "/stream", "Extra inputs are not permitted"),
        (HELLO | {"options": {"temperature": 5}}, "/options/temperature", "less than or equal"),
        (
            HELLO | {"tools": [QUOTE_TOOL, QUOTE_TOOL]},
            "/tools",
            "tool names must be unique; repeated: ['get_quote']",
        ),
        (
            HELLO | {"tools": [QUOTE_TOOL | {"parameters": {"type": "object", "required": 1}}]},
            "/tools/0/parameters",
            "not a valid JSON Schema",
        ),
    ],
)
def test_an_invalid_request_is_a_422_problem(
    client: TestClient, body: dict[str, object], path: str, message: str
) -> None:
    response = client.post("/v1/chat", json=body)

    assert response.status_code == 422
    assert response.headers["content-type"] == "application/problem+json"
    problem = response.json()
    assert problem["type"] == "urn:ai-gateway:problem:invalid-request"
    assert (problem["title"], problem["status"]) == ("Invalid request", 422)
    assert any(e["path"] == path and message in e["message"] for e in problem["errors"]), problem


def test_a_422_never_echoes_the_input(client: TestClient) -> None:
    response = client.post(
        "/v1/chat", json={"messages": [{"role": "user", "content": "my secret plan", "x": 1}]}
    )

    assert response.status_code == 422
    assert "secret" not in response.text


def test_a_body_that_is_not_json_is_a_422_problem(client: TestClient) -> None:
    response = client.post(
        "/v1/chat", content=b"{not json", headers={"content-type": "application/json"}
    )

    assert response.status_code == 422
    assert response.json()["type"] == "urn:ai-gateway:problem:invalid-request"


@pytest.mark.parametrize(
    ("error", "status", "slug", "detail"),
    [
        (
            ModelNotFoundError("qwen9:1t"),
            404,
            "model-not-found",
            "Model 'qwen9:1t' is not installed.",
        ),
        (
            ModelUnavailableError("Can't reach Ollama"),
            503,
            "model-unavailable",
            "Can't reach Ollama",
        ),
        (
            ModelTimeoutError("Ollama did not answer in time"),
            504,
            "model-timeout",
            "Ollama did not answer in time",
        ),
        # May quote model output, so it is logged but never returned:
        (ModelResponseError("can't read: 'my secret plan'"), 502, "model-error", None),
        (ProviderError("something new"), 502, "model-error", None),
    ],
)
def test_provider_errors_become_problems(
    client: TestClient,
    fake_provider: FakeProvider,
    error: ProviderError,
    status: int,
    slug: str,
    detail: str | None,
) -> None:
    fake_provider.will_reply(error)

    response = client.post("/v1/chat", json=HELLO)

    assert response.status_code == status
    assert response.headers["content-type"] == "application/problem+json"
    assert response.json()["type"] == f"urn:ai-gateway:problem:{slug}"
    assert response.json().get("detail") == detail


# --- Strictness (found by the contract test) ------------------------------------------


@pytest.mark.parametrize(
    ("options", "path"),
    [
        ({"think": 0}, "/options/think"),  # no 0/1 for booleans
        ({"temperature": "0.5"}, "/options/temperature"),  # no numbers as text
        ({"max_tokens": "100"}, "/options/max_tokens"),
        ({"seed": None}, "/options/seed"),  # leave it out instead of null
        ({"max_tokens": 1.5}, "/options/max_tokens"),
    ],
)
def test_options_are_not_coerced(client: TestClient, options: dict[str, object], path: str) -> None:
    response = client.post("/v1/chat", json=HELLO | {"options": options})

    assert response.status_code == 422
    assert path in {error["path"] for error in response.json()["errors"]}


def test_model_may_be_left_out_but_not_null(client: TestClient) -> None:
    response = client.post("/v1/chat", json=HELLO | {"model": None})

    assert response.status_code == 422
    assert response.json()["errors"][0]["path"] == "/model"


def test_a_whole_number_float_is_an_integer(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    # JSON has one number type: 100.0 is the integer 100.
    fake_provider.will_reply(REPLY)

    response = client.post("/v1/chat", json=HELLO | {"options": {"max_tokens": 100.0}})

    assert response.status_code == 200
    assert fake_provider.calls[0].options.max_tokens == 100


def test_a_malformed_run_id_is_rejected(client: TestClient) -> None:
    response = client.post("/v1/chat", json=HELLO, headers={"x-run-id": "has spaces"})

    assert response.status_code == 422
    assert response.json()["errors"][0]["path"] == "/header/x-run-id"


def test_a_malformed_traceparent_is_ignored(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    fake_provider.will_reply(REPLY)

    response = client.post("/v1/chat", json=HELLO, headers={"traceparent": "garbage"})

    assert response.status_code == 200


def test_a_body_that_is_not_utf8_is_a_422_problem(client: TestClient) -> None:
    response = client.post(
        "/v1/chat", content=b"\xff\xfe", headers={"content-type": "application/json"}
    )

    assert response.status_code == 422
    assert response.json()["type"] == "urn:ai-gateway:problem:invalid-request"
