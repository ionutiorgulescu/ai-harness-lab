"""OllamaProvider: calls Ollama over HTTP and turns every failure into a ProviderError."""

import httpx2

from ai_gateway.providers.base import (
    ModelCall,
    ModelInfo,
    ModelNotFoundError,
    ModelReply,
    ModelResponseError,
    ModelTimeoutError,
    ModelUnavailableError,
)
from ai_gateway.providers.ollama import wire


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

    def __init__(self, client: httpx2.AsyncClient) -> None:
        self._client = client

    async def chat(self, call: ModelCall) -> ModelReply:
        response = await self._send("POST", "/api/chat", json=wire.chat_request(call))
        if response.status_code == httpx2.codes.NOT_FOUND:  # Ollama's answer for a missing model
            raise ModelNotFoundError(call.model)
        _raise_for_error(response)
        return wire.parse_chat_reply(response.content)

    async def list_models(self) -> list[ModelInfo]:
        response = await self._send("GET", "/api/tags")
        _raise_for_error(response)
        return wire.parse_model_list(response.content)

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
