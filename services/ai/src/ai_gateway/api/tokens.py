"""POST /v1/tokens/count: how many tokens a chat request's prompt is, before sending it.

Takes the same body as /v1/chat, so the caller counts exactly what it is about to send
(tools and the `think` option change the prompt too). The agent uses it to decide when to
compact a conversation, before /v1/chat would refuse it.
"""

from fastapi import APIRouter
from pydantic import BaseModel

from ai_gateway.api.chat import ChatRequest
from ai_gateway.api.dependencies import ProviderDep, SettingsDep

router = APIRouter(prefix="/v1", tags=["tokens"])


class TokenCount(BaseModel):
    model: str
    prompt_tokens: int
    context_window: int  # prompt plus reply must fit in it


@router.post("/tokens/count")
async def count_tokens(
    request: ChatRequest, provider: ProviderDep, settings: SettingsDep
) -> TokenCount:
    call = request.to_call(settings.ollama_model)
    # A model we can't count exactly is a 422 problem here, never an estimate.
    prompt_tokens = await provider.count_tokens(call)
    return TokenCount(
        model=call.model,
        prompt_tokens=prompt_tokens,
        context_window=provider.context_window(call.model),
    )
