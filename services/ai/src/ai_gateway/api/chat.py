"""POST /v1/chat: one model call, with the tool calls it proposes checked before returning."""

from typing import Annotated, Literal

from fastapi import APIRouter, Depends, Header

from ai_gateway.api.dependencies import ProviderDep, SettingsDep
from ai_gateway.api.schemas import ChatRequest, ChatResponse, ReplyMessage
from ai_gateway.context_guard import fit_to_context
from ai_gateway.log import get_logger
from ai_gateway.providers.base import ModelReply
from ai_gateway.tool_calls import CheckedToolCalls, check_tool_calls

log = get_logger(__name__)

router = APIRouter(prefix="/v1", tags=["chat"])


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
