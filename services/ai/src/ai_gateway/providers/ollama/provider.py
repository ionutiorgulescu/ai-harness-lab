"""OllamaProvider: calls Ollama over HTTP and turns every failure into a ProviderError."""

import asyncio
import contextlib
from collections.abc import Callable

import httpx2

from ai_gateway.providers.base import (
    ModelCall,
    ModelInfo,
    ModelNotFoundError,
    ModelReply,
    ModelResponseError,
    ModelTimeoutError,
    ModelUnavailableError,
    TokenCountingUnsupportedError,
)
from ai_gateway.providers.ollama import wire
from ai_gateway.providers.ollama.options import LoadOptions
from ai_gateway.providers.ollama.prompt import renderer_for
from ai_gateway.providers.ollama.tokenizer import PromptTokenCounter


def create_ollama_client(base_url: str, timeout_seconds: float) -> httpx2.AsyncClient:
    """The HTTP client for Ollama. Create one per process (it keeps a pool of open
    connections) and close it on shutdown."""
    return httpx2.AsyncClient(
        base_url=base_url,
        # Connecting is quick, or Ollama is down. A reply can take minutes: loading the model
        # into memory, then generating. The longer limit applies to reads, writes and the pool.
        timeout=httpx2.Timeout(timeout_seconds, connect=5.0),
        # Ollama runs locally: ignore HTTP(S)_PROXY and similar environment variables.
        trust_env=False,
    )


class OllamaProvider:
    """Fits the ModelProvider protocol. The client is passed in, so tests can give it a
    mock transport instead of a real server."""

    def __init__(self, client: httpx2.AsyncClient, load: LoadOptions | None = None) -> None:
        self._client = client
        self._load = load or LoadOptions()  # the same for every model, set in config
        self._counters: dict[str, PromptTokenCounter] = {}  # per model, built on first use
        # Per model: how to write its prompt ourselves, or None to let /api/chat do it.
        self._renderers: dict[str, Callable[[ModelCall], str] | None] = {}

    async def chat(self, call: ModelCall) -> ModelReply:
        """For a chat template we reproduce exactly (Qwen3), we send the prompt ourselves and
        read the tool calls out of the raw text: /api/chat drops a call whose JSON it can't
        parse, without a trace. Any other model goes through /api/chat."""
        render = await self._renderer(call.model)
        if render is None:
            request = wire.chat_request(call, self._load)
            response = await self._send("POST", "/api/chat", json=request)
        else:
            request = wire.generate_request(call, render(call), self._load)
            response = await self._send("POST", "/api/generate", json=request)
        if response.status_code == httpx2.codes.NOT_FOUND:  # Ollama's answer for a missing model
            raise ModelNotFoundError(call.model)
        _raise_for_error(response)
        if render is None:
            return wire.parse_chat_reply(response.content)
        return wire.parse_generate_reply(response.content)

    async def _renderer(self, model: str) -> Callable[[ModelCall], str] | None:
        if model not in self._renderers:
            response = await self._send("POST", "/api/show", json={"model": model})
            if response.status_code == httpx2.codes.NOT_FOUND:
                raise ModelNotFoundError(model)
            _raise_for_error(response)
            self._renderers[model] = renderer_for(wire.parse_template(response.content))
        return self._renderers[model]

    async def list_models(self) -> list[ModelInfo]:
        response = await self._send("GET", "/api/tags")
        _raise_for_error(response)
        return wire.parse_model_list(response.content)

    def context_window(self, model: str) -> int:
        return self._load.context_length

    async def warm_up(self, model: str) -> None:
        response = await self._send(
            "POST", "/api/generate", json=wire.load_request(model, self._load)
        )
        if response.status_code == httpx2.codes.NOT_FOUND:
            raise ModelNotFoundError(model)
        _raise_for_error(response)
        # Also build the token counter now. A model that can't be counted still works.
        if model not in self._counters:
            with contextlib.suppress(TokenCountingUnsupportedError):
                await self._load_counter(model)

    async def count_tokens(self, call: ModelCall) -> int:
        counter = self._counters.get(call.model) or await self._load_counter(call.model)
        return counter.count(call)

    async def _load_counter(self, model: str) -> PromptTokenCounter:
        response = await self._send("POST", "/api/show", json={"model": model, "verbose": True})
        if response.status_code == httpx2.codes.NOT_FOUND:
            raise ModelNotFoundError(model)
        _raise_for_error(response)
        data = wire.parse_tokenizer_data(model, response.content)
        self._renderers[model] = renderer_for(data.template)  # saves chat() asking again
        # Building takes ~0.1 s of CPU: run it off the event loop so requests keep flowing.
        counter = await asyncio.to_thread(PromptTokenCounter, data)
        self._counters[model] = counter
        return counter

    async def check_ready(self) -> None:
        response = await self._send("GET", "/api/version")
        if not response.is_success:
            raise ModelUnavailableError(f"Ollama is not ready (HTTP {response.status_code})")

    async def _send(
        self, method: str, path: str, json: wire.JsonObject | None = None
    ) -> httpx2.Response:
        """Send a request; network failures become ProviderErrors. HTTP errors don't."""
        try:
            return await self._client.request(method, path, json=json)
        except (httpx2.ConnectError, httpx2.ConnectTimeout) as exc:
            raise ModelUnavailableError(f"Can't reach Ollama at {self._client.base_url}") from exc
        except httpx2.TimeoutException as exc:
            raise ModelTimeoutError("Ollama did not answer in time") from exc
        except httpx2.TransportError as exc:  # e.g. the connection dropped mid-response
            raise ModelUnavailableError(f"Connection to Ollama failed: {exc!r}") from exc


def _raise_for_error(response: httpx2.Response) -> None:
    if not response.is_success:
        message = wire.parse_error_message(response.content)
        raise ModelResponseError(f"Ollama returned HTTP {response.status_code}: {message}")
