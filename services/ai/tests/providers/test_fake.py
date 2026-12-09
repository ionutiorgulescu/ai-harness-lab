import pytest

from ai_gateway.chat.messages import UserMessage
from ai_gateway.providers.base import ModelCall, ModelProvider, ModelUnavailableError
from ai_gateway.providers.fake import FakeProvider, scripted_reply

pytestmark = pytest.mark.anyio  # every test in this file is async

CALL = ModelCall(model="fake-model", messages=[UserMessage(role="user", content="Hi")])


async def test_replies_in_script_order_and_records_calls() -> None:
    provider = FakeProvider([scripted_reply("first"), scripted_reply("second")])

    first = await provider.chat(CALL)
    second = await provider.chat(CALL)

    assert (first.content, second.content) == ("first", "second")
    assert provider.calls == [CALL, CALL]


async def test_raises_a_scripted_error() -> None:
    provider = FakeProvider([ModelUnavailableError("Ollama is down")])

    with pytest.raises(ModelUnavailableError):
        await provider.chat(CALL)


async def test_fails_loudly_when_the_script_runs_out() -> None:
    provider = FakeProvider()

    with pytest.raises(LookupError, match="no scripted reply left"):
        await provider.chat(CALL)


def test_scripted_tool_calls_get_unique_ids() -> None:
    reply = scripted_reply(tool_calls=[("get_key_stats", {"symbol": "KO"}), ("x", "not json")])

    assert [call.id for call in reply.tool_calls] == ["call_0", "call_1"]
    assert reply.tool_calls[1].arguments == "not json"  # proposals may be malformed


def test_fits_the_model_provider_interface() -> None:
    # Checked by mypy, not at run time: this line fails type-checking if FakeProvider's
    # methods stop matching the ModelProvider protocol.
    provider: ModelProvider = FakeProvider()
    assert provider is not None


async def test_counts_one_token_per_word() -> None:
    call = ModelCall(model="m", messages=[UserMessage(role="user", content="What is KO worth")])

    assert await FakeProvider().count_tokens(call) == 4
