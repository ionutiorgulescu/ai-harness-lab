import pytest

from ai_gateway.chat.messages import (
    AssistantMessage,
    ChatOptions,
    SystemMessage,
    ToolCall,
    ToolDefinition,
    ToolMessage,
    UserMessage,
)
from ai_gateway.providers.base import ModelCall, ModelResponseError, ProposedToolCall
from ai_gateway.providers.ollama import LoadOptions
from ai_gateway.providers.ollama.wire import (
    chat_request,
    load_request,
    parse_chat_reply,
    parse_error_message,
    parse_model_list,
)

from .samples import CUT_OFF_REPLY, MODEL_LIST, MODEL_NOT_FOUND, TOOL_CALL_REPLY

QUOTE_TOOL = ToolDefinition(
    name="get_quote",
    description="Latest price",
    parameters={"type": "object", "properties": {"symbol": {"type": "string"}}},
)


def test_builds_a_chat_request_in_ollamas_format() -> None:
    call = ModelCall(
        model="qwen3:8b",
        messages=[
            SystemMessage(role="system", content="Be brief."),
            UserMessage(role="user", content="Price of KO?"),
            AssistantMessage(
                role="assistant",
                content="",
                tool_calls=(ToolCall(id="c1", name="get_quote", arguments={"symbol": "KO"}),),
            ),
            ToolMessage(role="tool", tool_call_id="c1", content='{"price": 61.2}'),
        ],
        tools=[QUOTE_TOOL],
        options=ChatOptions(temperature=0, max_tokens=200),
    )

    assert chat_request(call, LoadOptions(context_length=8192, keep_alive_seconds=600)) == {
        "model": "qwen3:8b",
        "messages": [
            {"role": "system", "content": "Be brief."},
            {"role": "user", "content": "Price of KO?"},
            {
                "role": "assistant",
                "content": "",
                "tool_calls": [
                    {"id": "c1", "function": {"name": "get_quote", "arguments": {"symbol": "KO"}}}
                ],
            },
            {
                "role": "tool",
                "content": '{"price": 61.2}',
                "tool_call_id": "c1",
                "tool_name": "get_quote",  # looked up from the assistant's call
            },
        ],
        "stream": False,
        "think": False,
        "keep_alive": 600,  # on every call, or Ollama unloads the model after 5 idle minutes
        # Unset options are left out; the context length is always sent.
        "options": {"num_ctx": 8192, "temperature": 0, "num_predict": 200},
        "tools": [
            {
                "type": "function",
                "function": {
                    "name": "get_quote",
                    "description": "Latest price",
                    "parameters": QUOTE_TOOL.parameters,
                },
            }
        ],
    }


def test_a_load_request_carries_the_same_load_options_as_a_chat() -> None:
    load = LoadOptions(context_length=8192, keep_alive_seconds=-1)

    assert load_request("qwen3:8b", load) == {
        "model": "qwen3:8b",  # no prompt: Ollama only loads the model
        "keep_alive": -1,
        "options": {"num_ctx": 8192},
    }


def test_leaves_out_tools_when_there_are_none() -> None:
    call = ModelCall(model="m", messages=[UserMessage(role="user", content="hi")])

    request = chat_request(call, LoadOptions(context_length=8192))

    assert "tools" not in request
    assert request["options"] == {"num_ctx": 8192}


def test_parses_a_tool_call_reply() -> None:
    reply = parse_chat_reply(TOOL_CALL_REPLY)

    assert reply.model == "qwen3:8b"
    assert reply.content == ""
    assert reply.thinking is None
    assert reply.tool_calls == (
        ProposedToolCall(id="call_fbny3093", name="get_quote", arguments={"symbol": "KO"}),
    )
    assert reply.stopped_by == "end"  # Ollama said "stop", even with tool calls
    assert (reply.usage.prompt_tokens, reply.usage.completion_tokens) == (139, 20)
    assert reply.timings.total_ms == pytest.approx(3393.991459)  # from nanoseconds
    assert reply.timings.load_ms == pytest.approx(2562.753667)


def test_a_reply_cut_off_by_the_token_limit() -> None:
    reply = parse_chat_reply(CUT_OFF_REPLY)

    assert reply.stopped_by == "max_tokens"
    assert reply.content == "1, 2,"


def test_tool_calls_without_ids_get_one() -> None:
    body = (
        b'{"model":"m","message":{"content":"","tool_calls":['
        b'{"function":{"name":"a","arguments":{}}},{"function":{"name":"b","arguments":"x"}}]}}'
    )

    reply = parse_chat_reply(body)

    assert [call.id for call in reply.tool_calls] == ["call_0", "call_1"]
    assert reply.tool_calls[1].arguments == "x"  # passed on as-is, validated later


@pytest.mark.parametrize("body", [b"not json", b'{"message": {}}', b"[]"])
def test_an_unreadable_reply_is_a_response_error(body: bytes) -> None:
    with pytest.raises(ModelResponseError, match="can't read"):
        parse_chat_reply(body)


def test_parses_the_model_list() -> None:
    [model] = parse_model_list(MODEL_LIST)

    assert model.name == "qwen3:8b"
    assert model.size_bytes == 5_225_388_164
    assert model.quantization == "Q4_K_M"
    assert model.capabilities == ("completion", "tools", "thinking")


def test_reads_ollamas_error_message() -> None:
    assert parse_error_message(MODEL_NOT_FOUND) == "model 'nope:1b' not found"
    assert parse_error_message(b"<html>Bad Gateway</html>") == "<html>Bad Gateway</html>"
