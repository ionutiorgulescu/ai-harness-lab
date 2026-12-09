import pytest

from ai_gateway.chat.messages import ChatOptions, UserMessage
from ai_gateway.context_guard import ContextOverflowError, TokenBudget, fit_to_context
from ai_gateway.providers.base import ModelCall, TokenCountingUnsupportedError
from ai_gateway.providers.fake import FakeProvider
from tests.support import LogLines

pytestmark = pytest.mark.anyio

# The fake provider counts one token per word: this prompt is 4 tokens.
FOUR_WORDS = [UserMessage(role="user", content="one two three four")]


def call_with(max_tokens: int | None = None) -> ModelCall:
    options = ChatOptions() if max_tokens is None else ChatOptions(max_tokens=max_tokens)
    return ModelCall("m", FOUR_WORDS, options=options)


async def test_without_max_tokens_the_reply_is_limited_to_the_room_left() -> None:
    fitted = await fit_to_context(call_with(), FakeProvider(context_window=10))

    assert fitted.options.max_tokens == 6
    assert fitted.messages == FOUR_WORDS


@pytest.mark.parametrize("max_tokens", [1, 6])  # 6 fills the window exactly
async def test_a_max_tokens_that_fits_is_kept(max_tokens: int) -> None:
    call = call_with(max_tokens)

    assert await fit_to_context(call, FakeProvider(context_window=10)) is call


async def test_a_max_tokens_bigger_than_the_room_left_overflows() -> None:
    with pytest.raises(ContextOverflowError) as overflow:
        await fit_to_context(call_with(7), FakeProvider(context_window=10))

    assert overflow.value.budget == TokenBudget(prompt_tokens=4, max_tokens=7, context_window=10)


@pytest.mark.parametrize("window", [3, 4])  # a prompt that fills the window has no room either
async def test_a_prompt_that_leaves_no_room_overflows(window: int) -> None:
    with pytest.raises(ContextOverflowError, match="no room for any reply"):
        await fit_to_context(call_with(), FakeProvider(context_window=window))


async def test_a_model_that_cannot_be_counted_is_let_through_with_a_warning(
    json_logs: LogLines,
) -> None:
    provider = FakeProvider(context_window=1)
    provider.count_error = TokenCountingUnsupportedError("m", "its chat template is not supported")
    call = call_with()

    assert await fit_to_context(call, provider) is call
    [entry] = [e for e in json_logs() if e["event"] == "context not checked"]
    assert entry["level"] == "warning"
    assert entry["model"] == "m"
