"""POST /v1/chat: one model call, with the tool calls it proposes checked before returning."""

from typing import Annotated, Literal

from fastapi import APIRouter, Depends, Header
from pydantic import BaseModel, ConfigDict, Field, field_validator

from ai_gateway.api.dependencies import ProviderDep, SettingsDep
from ai_gateway.chat.messages import ChatOptions, Message, NotNull, ToolCall, ToolDefinition
from ai_gateway.context_guard import fit_to_context
from ai_gateway.log import get_logger
from ai_gateway.providers.base import ModelCall, ModelReply, Timings, Usage
from ai_gateway.tool_calls import CheckedToolCalls, InvalidToolCall, check_tool_calls

log = get_logger(__name__)

router = APIRouter(prefix="/v1", tags=["chat"])


class ChatRequest(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, strict=True)

    model: Annotated[Annotated[str, Field(min_length=1, max_length=128)] | None, NotNull] = None
    messages: Annotated[list[Message], Field(min_length=1, max_length=500)]
    tools: Annotated[list[ToolDefinition], Field(max_length=64)] = Field(default_factory=list)
    options: ChatOptions = Field(default_factory=ChatOptions)

    @field_validator("tools")
    @classmethod
    def _unique_names(cls, tools: list[ToolDefinition]) -> list[ToolDefinition]:
        names = [tool.name for tool in tools]
        if duplicates := sorted({name for name in names if names.count(name) > 1}):
            raise ValueError(f"tool names must be unique; repeated: {duplicates}")
        return tools

    def to_call(self, default_model: str) -> ModelCall:
        return ModelCall(
            model=self.model or default_model,
            messages=self.messages,
            tools=self.tools,
            options=self.options,
        )


class ReplyMessage(BaseModel):
    role: Literal["assistant"] = "assistant"
    content: str
    thinking: str | None = Field(default=None, exclude_if=lambda value: value is None)
    tool_calls: tuple[ToolCall, ...]


class ChatResponse(BaseModel):
    model: str
    message: ReplyMessage
    invalid_tool_calls: tuple[InvalidToolCall, ...]
    finish_reason: Literal["stop", "tool_calls", "length"]
    usage: Usage
    timings: Timings


def _valid_run_id(
    _run_id: Annotated[
        str | None, Header(alias="x-run-id", pattern=r"^[A-Za-z0-9_-]+$", max_length=64)
    ] = None,
) -> None:
    """Rejects a malformed x-run-id with 422: it comes from our own caller, so a bad one is
    a bug there. (The request middleware adds it to the logs.)"""


@router.post("/chat", dependencies=[Depends(_valid_run_id)])
async def chat(request: ChatRequest, provider: ProviderDep, settings: SettingsDep) -> ChatResponse:
    # Raises ContextOverflowError if it can't fit; every error becomes a problem response.
    call = await fit_to_context(request.to_call(settings.ollama_model), provider)
    reply = await provider.chat(call)
    checked = check_tool_calls(reply.tool_calls, request.tools)
    _log_call(reply, checked)
    return ChatResponse(
        model=reply.model,
        message=ReplyMessage(
            content=reply.content, thinking=reply.thinking, tool_calls=checked.valid
        ),
        invalid_tool_calls=checked.invalid,
        finish_reason=_finish_reason(reply, checked),
        usage=reply.usage,
        timings=reply.timings,
    )


def _finish_reason(
    reply: ModelReply, checked: CheckedToolCalls
) -> Literal["stop", "tool_calls", "length"]:
    if checked.valid or checked.invalid:
        return "tool_calls"
    return "length" if reply.stopped_by == "max_tokens" else "stop"


def _log_call(reply: ModelReply, checked: CheckedToolCalls) -> None:
    """Numbers only: prompts and replies never go to the logs."""
    log.info(
        "model call",
        model=reply.model,
        prompt_tokens=reply.usage.prompt_tokens,
        completion_tokens=reply.usage.completion_tokens,
        model_ms=round(reply.timings.total_ms, 1),
        load_ms=round(reply.timings.load_ms, 1),
        tool_calls=len(checked.valid),
        invalid_tool_calls=len(checked.invalid),
        repairs=sum(len(call.repairs) for call in checked.valid),
        stopped_by=reply.stopped_by,
    )
