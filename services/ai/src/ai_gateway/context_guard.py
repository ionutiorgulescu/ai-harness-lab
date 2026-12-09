"""Make sure prompt and reply fit in the model's context window before calling it.

Ollama never refuses a call that doesn't fit: it silently drops the oldest tokens, from
the prompt (system prompt included) or, while generating, from the conversation so far.
The model then answers without its instructions, and the response still looks fine. So
the gateway counts first and decides:

- a prompt that leaves no room for a reply, or a `max_tokens` bigger than the room left,
  is rejected (ContextOverflowError), so the caller can shorten the conversation;
- with no `max_tokens`, the reply is limited to the room left.
"""

from dataclasses import dataclass

from ai_gateway.log import get_logger
from ai_gateway.providers.base import ModelCall, ModelProvider, TokenCountingUnsupportedError

log = get_logger(__name__)


@dataclass(frozen=True, slots=True)
class TokenBudget:
    prompt_tokens: int
    max_tokens: int | None  # what the caller asked for; None if it didn't say
    context_window: int

    @property
    def room(self) -> int:
        """Tokens left for the reply."""
        return self.context_window - self.prompt_tokens


class ContextOverflowError(Exception):
    def __init__(self, budget: TokenBudget) -> None:
        self.budget = budget
        wanted = f"a reply of {budget.max_tokens}" if budget.max_tokens else "any reply"
        super().__init__(
            f"The prompt is {budget.prompt_tokens} tokens of the model's "
            f"{budget.context_window}, which leaves no room for {wanted}."
        )


async def fit_to_context(call: ModelCall, provider: ModelProvider) -> ModelCall:
    """The call to send: unchanged, or with max_tokens set to the room left."""
    try:
        prompt_tokens = await provider.count_tokens(call)
    except TokenCountingUnsupportedError as error:
        # Can't count exactly, so don't guess: let the call through, and say so.
        log.warning("context not checked", model=call.model, reason=str(error))
        return call

    budget = TokenBudget(
        prompt_tokens, call.options.max_tokens, provider.context_window(call.model)
    )
    log.debug("context budget", prompt_tokens=budget.prompt_tokens, room=budget.room)
    if budget.room < (budget.max_tokens or 1):
        raise ContextOverflowError(budget)
    if budget.max_tokens is not None:
        return call
    options = call.options.model_copy(update={"max_tokens": budget.room})
    return ModelCall(call.model, call.messages, call.tools, options)
