"""Ollama's JSON format, and conversion between it and our types.

Pure functions, no HTTP: the provider sends what `chat_request` builds and hands the
response body to the `parse_*` functions.
"""

from collections.abc import Sequence
from dataclasses import dataclass

from pydantic import BaseModel, ConfigDict, Field, ValidationError

from ai_gateway.chat.messages import (
    AssistantMessage,
    ChatOptions,
    Message,
    ToolDefinition,
    ToolMessage,
)
from ai_gateway.providers.base import (
    ModelCall,
    ModelInfo,
    ModelReply,
    ModelResponseError,
    ProposedToolCall,
    Timings,
    Usage,
)
from ai_gateway.providers.ollama.tokenizer import TokenizerData

type JsonObject = dict[str, object]

# --- Requests: our types -> Ollama JSON ---------------------------------------------------


@dataclass(frozen=True, slots=True)
class LoadOptions:
    """How Ollama loads a model. Sent identically on every request: a different num_ctx
    reloads the model (~2 s for 8B), and a request without keep_alive resets the model's
    unload timer to Ollama's default of 5 minutes."""

    context_length: int = 16_384
    keep_alive_seconds: int = 1_800


def load_request(model: str, load: LoadOptions) -> JsonObject:
    """/api/generate without a prompt only loads the model into memory."""
    return {
        "model": model,
        "keep_alive": load.keep_alive_seconds,
        "options": {"num_ctx": load.context_length},
    }


def chat_request(call: ModelCall, load: LoadOptions) -> JsonObject:
    request: JsonObject = {
        "model": call.model,
        "messages": _messages(call.messages),
        "stream": False,  # one JSON response; streaming comes later
        "think": call.options.think,
        "keep_alive": load.keep_alive_seconds,
        "options": _options(call.options, load.context_length),
    }
    if call.tools:
        request["tools"] = [_tool(tool) for tool in call.tools]
    return request


def _messages(messages: Sequence[Message]) -> list[JsonObject]:
    tool_names: dict[str, str] = {}  # tool call id -> tool name, filled as we go
    converted: list[JsonObject] = []
    for message in messages:
        entry: JsonObject = {"role": message.role, "content": message.content}
        if isinstance(message, AssistantMessage) and message.tool_calls:
            entry["tool_calls"] = [
                {"id": call.id, "function": {"name": call.name, "arguments": call.arguments}}
                for call in message.tool_calls
            ]
            tool_names.update((call.id, call.name) for call in message.tool_calls)
        elif isinstance(message, ToolMessage):
            entry["tool_call_id"] = message.tool_call_id
            # Ollama's chat templates also use the tool's name; ours only carry the id.
            if name := tool_names.get(message.tool_call_id):
                entry["tool_name"] = name
        converted.append(entry)
    return converted


def _options(options: ChatOptions, context_length: int) -> JsonObject:
    values = {
        # Always sent: past it Ollama silently drops tokens instead of failing. The same value
        # on every call also avoids reloading the model, which a change of num_ctx triggers.
        "num_ctx": context_length,
        "temperature": options.temperature,
        "num_predict": options.max_tokens,  # Ollama's name for the output token limit
        "seed": options.seed,
    }
    return {name: value for name, value in values.items() if value is not None}


def _tool(tool: ToolDefinition) -> JsonObject:
    return {
        "type": "function",
        "function": {
            "name": tool.name,
            "description": tool.description,
            "parameters": tool.parameters,
        },
    }


# --- Responses: Ollama JSON -> our types --------------------------------------------------
# Lenient models: Ollama adds fields between versions, and we read only the ones we use.


class _Lenient(BaseModel):
    model_config = ConfigDict(extra="ignore", frozen=True)


class _Function(_Lenient):
    name: str
    arguments: object = None  # whatever the model produced; validated later by the gateway


class _ToolCall(_Lenient):
    id: str | None = None  # older Ollama versions send no id
    function: _Function


class _Message(_Lenient):
    content: str = ""
    thinking: str | None = None
    tool_calls: tuple[_ToolCall, ...] = ()


class _ChatResponse(_Lenient):
    model: str
    message: _Message
    done_reason: str | None = None
    prompt_eval_count: int = 0
    eval_count: int = 0
    # Durations are in nanoseconds.
    total_duration: int = 0
    load_duration: int = 0
    prompt_eval_duration: int = 0
    eval_duration: int = 0


class _Details(_Lenient):
    quantization_level: str = ""


class _Model(_Lenient):
    name: str
    size: int = 0
    details: _Details = Field(default_factory=_Details)
    capabilities: tuple[str, ...] = ()


class _ModelList(_Lenient):
    models: tuple[_Model, ...] = ()


class _Error(_Lenient):
    error: str


class _ModelDetails(_Lenient):  # /api/show with "verbose": true
    model_info: dict[str, object] = Field(default_factory=dict)
    template: str = ""


def parse_chat_reply(body: bytes) -> ModelReply:
    response = _parse(_ChatResponse, body)
    message = response.message
    return ModelReply(
        model=response.model,
        content=message.content,
        thinking=message.thinking or None,
        tool_calls=tuple(
            ProposedToolCall(
                id=call.id or f"call_{index}",
                name=call.function.name,
                arguments=call.function.arguments,
            )
            for index, call in enumerate(message.tool_calls)
        ),
        # Ollama says "stop" even when the model called tools; only "length" means cut off.
        stopped_by="max_tokens" if response.done_reason == "length" else "end",
        usage=Usage(
            prompt_tokens=response.prompt_eval_count, completion_tokens=response.eval_count
        ),
        timings=Timings(
            total_ms=_ms(response.total_duration),
            load_ms=_ms(response.load_duration),
            prompt_ms=_ms(response.prompt_eval_duration),
            generation_ms=_ms(response.eval_duration),
        ),
    )


def parse_model_list(body: bytes) -> list[ModelInfo]:
    return [
        ModelInfo(
            name=model.name,
            size_bytes=model.size,
            quantization=model.details.quantization_level or None,
            capabilities=model.capabilities,
        )
        for model in _parse(_ModelList, body).models
    ]


def parse_tokenizer_data(model: str, body: bytes) -> TokenizerData:
    details = _parse(_ModelDetails, body)
    info = details.model_info
    return TokenizerData(
        model=model,
        kind=_text(info.get("tokenizer.ggml.model")),
        pre_tokenizer=_text(info.get("tokenizer.ggml.pre")),
        tokens=_list_of(str, info.get("tokenizer.ggml.tokens")),
        token_types=_list_of(int, info.get("tokenizer.ggml.token_type")),
        merges=_list_of(str, info.get("tokenizer.ggml.merges")),
        template=details.template,
    )


def _text(value: object) -> str:
    return value if isinstance(value, str) else ""


def _list_of[T](kind: type[T], value: object) -> list[T]:
    if not isinstance(value, list) or not all(isinstance(item, kind) for item in value):
        return []
    return value


def parse_error_message(body: bytes) -> str:
    """Ollama's `{"error": "..."}` text, or the start of the body if it isn't that shape."""
    try:
        return _Error.model_validate_json(body).error
    except ValidationError:
        return body[:200].decode(errors="replace")


def _parse[T: BaseModel](model: type[T], body: bytes) -> T:
    try:
        return model.model_validate_json(body)
    except ValidationError as exc:
        raise ModelResponseError(f"Ollama sent a response we can't read: {exc}") from exc


def _ms(nanoseconds: int) -> float:
    return nanoseconds / 1_000_000
