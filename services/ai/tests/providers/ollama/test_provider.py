import json
from collections.abc import AsyncIterator, Callable
from contextlib import asynccontextmanager
from pathlib import Path

import httpx2
import pytest

from ai_gateway.chat.messages import UserMessage
from ai_gateway.providers.base import (
    ModelCall,
    ModelNotFoundError,
    ModelProvider,
    ModelResponseError,
    ModelTimeoutError,
    ModelUnavailableError,
    TokenCountingUnsupportedError,
)
from ai_gateway.providers.ollama import LoadOptions, OllamaProvider, create_ollama_client
from ai_gateway.providers.ollama.prompt import render_qwen3

from .samples import (
    MODEL_LIST,
    MODEL_NOT_FOUND,
    QWEN3_TEMPLATE,
    TOOL_CALL_REPLY,
    tiny_show_response,
    tiny_tokenizer,
)

pytestmark = pytest.mark.anyio

type Handler = Callable[[httpx2.Request], httpx2.Response]

CALL = ModelCall(model="qwen3:8b", messages=[UserMessage(role="user", content="Price of KO?")])


@asynccontextmanager
async def ollama_answering(
    handler: Handler, load: LoadOptions | None = None
) -> AsyncIterator[OllamaProvider]:
    """An OllamaProvider whose HTTP requests are answered by `handler`, not a server."""
    transport = httpx2.MockTransport(handler)
    async with httpx2.AsyncClient(transport=transport, base_url="http://ollama.test") as client:
        yield OllamaProvider(client, load)


OTHER_TEMPLATE = b'{"template": "{{ .Prompt }}"}'  # /api/show of a model we can't render
QWEN3_SHOW = json.dumps({"template": QWEN3_TEMPLATE}).encode()
RECORDED = Path(__file__).parent / "recorded" / "qwen3-8b-run-python-seed0.json"


def show_then(template: bytes, reply: bytes, requests: list[httpx2.Request]) -> Handler:
    """Answers /api/show with `template`, and the chat or generate call with `reply`."""

    def handler(request: httpx2.Request) -> httpx2.Response:
        requests.append(request)
        return httpx2.Response(200, content=template if request.url.path == "/api/show" else reply)

    return handler


def raising(error: Exception) -> Handler:
    def handler(request: httpx2.Request) -> httpx2.Response:
        raise error

    return handler


async def test_chat_posts_to_ollama_and_parses_the_reply() -> None:
    requests: list[httpx2.Request] = []

    async with ollama_answering(show_then(OTHER_TEMPLATE, TOOL_CALL_REPLY, requests)) as p:
        reply = await p.chat(CALL)

    show, chat = requests
    assert (show.url.path, show.content) == ("/api/show", b'{"model":"qwen3:8b"}')
    assert (chat.method, chat.url.path) == ("POST", "/api/chat")
    assert b'"model":"qwen3:8b"' in chat.content
    assert reply.tool_calls[0].name == "get_quote"


async def test_a_qwen3_chat_is_generated_raw_and_its_tool_calls_read_by_us() -> None:
    requests: list[httpx2.Request] = []
    recorded = RECORDED.read_bytes()  # a call /api/chat would have dropped

    async with ollama_answering(show_then(QWEN3_SHOW, recorded, requests)) as provider:
        reply = await provider.chat(CALL)
        await provider.chat(CALL)

    assert [r.url.path for r in requests] == ["/api/show", "/api/generate", "/api/generate"]
    sent = json.loads(requests[1].content)
    assert sent["raw"] is True
    assert sent["prompt"] == render_qwen3(CALL)  # the prompt /api/chat would have built
    assert "messages" not in sent
    assert "tools" not in sent
    [call] = reply.tool_calls
    assert call.name == "run_python"
    assert call.problem is None
    assert reply.usage.completion_tokens > 0


async def test_warming_up_also_tells_chat_which_way_to_go() -> None:
    requests: list[str] = []

    def handler(request: httpx2.Request) -> httpx2.Response:
        requests.append(request.url.path)
        if request.url.path == "/api/show":
            return httpx2.Response(200, content=tiny_show_response())  # the Qwen3 template
        return httpx2.Response(200, content=RECORDED.read_bytes())

    async with ollama_answering(handler) as provider:
        await provider.count_tokens(CALL)
        await provider.chat(CALL)

    assert requests == ["/api/show", "/api/generate"]  # no second /api/show


async def test_a_missing_model_is_model_not_found() -> None:
    async with ollama_answering(lambda _: httpx2.Response(404, content=MODEL_NOT_FOUND)) as p:
        with pytest.raises(ModelNotFoundError) as caught:
            await p.chat(CALL)

    assert caught.value.model == "qwen3:8b"


async def test_other_http_errors_carry_ollamas_message() -> None:
    body = b'{"error":"json: cannot unmarshal string"}'
    async with ollama_answering(lambda _: httpx2.Response(400, content=body)) as provider:
        with pytest.raises(ModelResponseError, match="HTTP 400: json: cannot unmarshal string"):
            await provider.chat(CALL)


@pytest.mark.parametrize(
    ("network_error", "expected"),
    [
        (httpx2.ConnectError("refused"), ModelUnavailableError),
        (httpx2.ConnectTimeout("slow connect"), ModelUnavailableError),
        (httpx2.ReadTimeout("slow model"), ModelTimeoutError),
        (httpx2.RemoteProtocolError("dropped"), ModelUnavailableError),
    ],
)
async def test_network_failures_become_provider_errors(
    network_error: Exception, expected: type[Exception]
) -> None:
    async with ollama_answering(raising(network_error)) as provider:
        with pytest.raises(expected):
            await provider.chat(CALL)


async def test_lists_models() -> None:
    def handler(request: httpx2.Request) -> httpx2.Response:
        assert (request.method, request.url.path) == ("GET", "/api/tags")
        return httpx2.Response(200, content=MODEL_LIST)

    async with ollama_answering(handler) as provider:
        models = await provider.list_models()

    assert [model.name for model in models] == ["qwen3:8b"]


async def test_ready_when_ollama_answers() -> None:
    async with ollama_answering(lambda _: httpx2.Response(200, json={"version": "0.40.2"})) as p:
        await p.check_ready()


@pytest.mark.parametrize(
    "handler",
    [lambda _: httpx2.Response(500), raising(httpx2.ConnectError("refused"))],
    ids=["server error", "unreachable"],
)
async def test_not_ready_when_ollama_fails(handler: Handler) -> None:
    async with ollama_answering(handler) as provider:
        with pytest.raises(ModelUnavailableError):
            await provider.check_ready()


async def test_the_client_is_configured_for_a_local_model_server() -> None:
    async with create_ollama_client("http://127.0.0.1:11434", timeout_seconds=300) as client:
        provider: ModelProvider = OllamaProvider(client)  # mypy checks it fits the protocol

        assert provider is not None
        assert client.timeout.connect == 5.0
        assert client.timeout.read == 300
        assert client.trust_env is False


# --- Context window and token counting ----------------------------------------------------


async def test_sends_its_load_options_with_every_call() -> None:
    sent: list[bytes] = []

    def handler(request: httpx2.Request) -> httpx2.Response:
        if request.url.path == "/api/show":
            return httpx2.Response(200, content=OTHER_TEMPLATE)
        sent.append(request.content)
        return httpx2.Response(200, content=TOOL_CALL_REPLY)

    load = LoadOptions(context_length=8192, keep_alive_seconds=600)
    async with ollama_answering(handler, load) as provider:
        await provider.chat(CALL)

    assert provider.context_window("any-model") == 8192
    assert b'"num_ctx":8192' in sent[0]
    assert b'"keep_alive":600' in sent[0]


# --- Warm-up -------------------------------------------------------------------------------


async def test_warm_up_loads_the_model_and_its_token_counter_once() -> None:
    requests: list[str] = []

    def handler(request: httpx2.Request) -> httpx2.Response:
        requests.append(request.url.path)
        if request.url.path == "/api/generate":
            return httpx2.Response(200, json={"model": "qwen3:8b", "done_reason": "load"})
        return httpx2.Response(200, content=tiny_show_response())

    async with ollama_answering(handler) as provider:
        await provider.warm_up("qwen3:8b")
        await provider.warm_up("qwen3:8b")  # e.g. after Ollama unloaded it
        await provider.count_tokens(CALL)  # the counter is ready: no further request

    assert requests == ["/api/generate", "/api/show", "/api/generate"]


async def test_warm_up_of_a_model_that_cannot_be_counted_still_succeeds() -> None:
    def handler(request: httpx2.Request) -> httpx2.Response:
        if request.url.path == "/api/generate":
            return httpx2.Response(200, json={"done_reason": "load"})
        return httpx2.Response(200, content=tiny_show_response(tiny_tokenizer(template="x")))

    async with ollama_answering(handler) as provider:
        await provider.warm_up("other:27b")  # no error


async def test_warm_up_of_a_missing_model_is_model_not_found() -> None:
    async with ollama_answering(lambda _: httpx2.Response(404, content=MODEL_NOT_FOUND)) as p:
        with pytest.raises(ModelNotFoundError):
            await p.warm_up("nope:1b")


async def test_counts_tokens_with_the_models_own_tokenizer() -> None:
    requests: list[httpx2.Request] = []

    def handler(request: httpx2.Request) -> httpx2.Response:
        requests.append(request)
        return httpx2.Response(200, content=tiny_show_response())

    async with ollama_answering(handler) as provider:
        first = await provider.count_tokens(CALL)
        second = await provider.count_tokens(CALL)

    assert first == second > 0
    [request] = requests  # the tokenizer is loaded once per model, then reused
    assert (request.method, request.url.path) == ("POST", "/api/show")
    assert request.content == b'{"model":"qwen3:8b","verbose":true}'


async def test_counting_for_a_missing_model_is_model_not_found() -> None:
    async with ollama_answering(lambda _: httpx2.Response(404, content=MODEL_NOT_FOUND)) as p:
        with pytest.raises(ModelNotFoundError):
            await p.count_tokens(CALL)


async def test_counting_for_an_unsupported_model_says_so() -> None:
    body = tiny_show_response(tiny_tokenizer(template="{{ .Prompt }}"))
    async with ollama_answering(lambda _: httpx2.Response(200, content=body)) as provider:
        with pytest.raises(TokenCountingUnsupportedError, match=r"'qwen3:8b'.*chat template"):
            await provider.count_tokens(CALL)
