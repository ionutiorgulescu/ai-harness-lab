"""The ModelProvider interface, the data it exchanges, and the errors it may raise."""

from collections.abc import Sequence
from dataclasses import dataclass, field
from typing import Literal, Protocol

from ai_gateway.chat.messages import ChatOptions, Message, ToolDefinition

# Data passed between our own modules is a frozen dataclass: typed and immutable, but not
# validated (it never comes from outside). Pydantic is for data that does.


@dataclass(frozen=True, slots=True)
class ModelCall:
    """One request to a model."""

    model: str
    messages: Sequence[Message]
    tools: Sequence[ToolDefinition] = ()
    options: ChatOptions = field(default_factory=ChatOptions)


@dataclass(frozen=True, slots=True)
class ProposedToolCall:
    """A tool call exactly as the model produced it. Not validated yet."""

    id: str
    name: str
    arguments: object  # usually a dict, but a model can produce anything
    # Set when the call itself couldn't be read (its JSON is broken): the call is invalid,
    # and this says why. The arguments are then the text the model wrote.
    problem: str | None = None
    repairs: tuple[str, ...] = ()  # lossless repairs already made while reading the call


@dataclass(frozen=True, slots=True)
class Usage:
    prompt_tokens: int
    completion_tokens: int


@dataclass(frozen=True, slots=True)
class Timings:
    total_ms: float
    load_ms: float
    prompt_ms: float
    generation_ms: float


@dataclass(frozen=True, slots=True)
class ModelReply:
    """The model's answer. Tool calls are proposals until the gateway validates them."""

    model: str
    content: str
    thinking: str | None
    tool_calls: tuple[ProposedToolCall, ...]
    stopped_by: Literal["end", "max_tokens"]
    usage: Usage
    timings: Timings


@dataclass(frozen=True, slots=True)
class ModelInfo:
    name: str
    size_bytes: int
    quantization: str | None
    capabilities: tuple[str, ...]


class ModelProvider(Protocol):
    """Anything that can answer a conversation. Like a TypeScript interface: a class fits
    it by having these methods, without declaring that it implements it."""

    async def chat(self, call: ModelCall) -> ModelReply: ...

    async def list_models(self) -> list[ModelInfo]: ...

    async def check_ready(self) -> None:
        """Return if the provider can take calls, raise ModelUnavailableError if not."""
        ...

    async def warm_up(self, model: str) -> None:
        """Get the model ready, so the first real call isn't slow (e.g. load it into memory).
        Raises ModelNotFoundError, or ModelUnavailableError if the server can't be reached."""
        ...

    def context_window(self, model: str) -> int:
        """Tokens the model sees at once: prompt plus reply."""
        ...

    async def count_tokens(self, call: ModelCall) -> int:
        """The prompt tokens `chat(call)` would use: the messages and tools as the model
        reads them. Raises TokenCountingUnsupportedError if this model can't be counted."""
        ...


# --- Errors: one class per kind of failure, mapped to an HTTP problem type by the API ---


class ProviderError(Exception):
    """Base class for every provider failure."""


class ModelUnavailableError(ProviderError):
    """The model server can't be reached. Retrying later may work."""


class ModelNotFoundError(ProviderError):
    def __init__(self, model: str) -> None:
        self.model = model
        super().__init__(f"Model {model!r} is not installed.")


class ModelTimeoutError(ProviderError):
    """The model didn't answer in time."""


class ModelResponseError(ProviderError):
    """The model server answered with an error or something we can't read."""


class TokenCountingUnsupportedError(ProviderError):
    """This model's tokenizer or chat template isn't one the gateway can reproduce."""

    def __init__(self, model: str, reason: str) -> None:
        self.model = model
        super().__init__(f"Can't count tokens for {model!r}: {reason}.")
