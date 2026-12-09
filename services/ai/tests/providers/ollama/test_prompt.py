from ai_gateway.chat.messages import (
    AssistantMessage,
    ChatOptions,
    SystemMessage,
    ToolCall,
    ToolDefinition,
    ToolMessage,
    UserMessage,
)
from ai_gateway.providers.base import ModelCall
from ai_gateway.providers.ollama.prompt import render_qwen3

QUOTE = ToolDefinition(
    name="get_quote",
    description="Latest price",
    parameters={
        "type": "object",
        "properties": {"symbol": {"type": "string", "pattern": "^[A-Z]+$"}},
        "required": ["symbol"],
    },
)


def test_renders_a_tool_round_trip_like_ollama() -> None:
    call = ModelCall(
        model="qwen3:8b",
        messages=[
            SystemMessage(role="system", content="Be brief."),
            UserMessage(role="user", content="KO?"),
            AssistantMessage(
                role="assistant",
                content="",
                tool_calls=(ToolCall(id="c1", name="get_quote", arguments={"symbol": "KO"}),),
            ),
            ToolMessage(role="tool", tool_call_id="c1", content="61.2"),
        ],
        tools=[QUOTE],
    )

    assert render_qwen3(call) == (
        "<|im_start|>system\n\nBe brief.\n\n# Tools\n\n"
        "You may call one or more functions to assist with the user query.\n\n"
        "You are provided with function signatures within <tools></tools> XML tags:\n<tools>\n"
        # Go's fmt prints the struct (no field names); `pattern` is dropped by Ollama.
        '{"type": "function", "function": {get_quote Latest price '
        '{object <nil> <nil> [symbol] {"symbol":{"type":"string"}}}}}\n'
        "</tools>\n\nFor each function call, return a json object with function name and "
        "arguments within <tool_call></tool_call> XML tags:\n<tool_call>\n"
        '{"name": <function-name>, "arguments": <args-json-object>}\n</tool_call><|im_end|>\n'
        "<|im_start|>user\nKO? /no_think<|im_end|>\n"
        '<|im_start|>assistant\n<tool_call>\n{"name": "get_quote", "arguments": {"symbol":"KO"}}\n'
        "</tool_call><|im_end|>\n"
        "<|im_start|>user\n<tool_response>\n61.2\n</tool_response><|im_end|>\n"
        "<|im_start|>assistant\n<think>\n\n</think>\n\n"
    )


def test_thinking_changes_the_last_user_turn_and_the_reply_start() -> None:
    call = ModelCall(
        model="m",
        messages=[UserMessage(role="user", content="Hi")],
        options=ChatOptions(think=True),
    )

    assert render_qwen3(call) == "<|im_start|>user\nHi /think<|im_end|>\n<|im_start|>assistant\n"


def test_merges_consecutive_turns_of_the_same_role_but_not_tool_results() -> None:
    call = ModelCall(
        model="m",
        messages=[
            SystemMessage(role="system", content="A."),
            SystemMessage(role="system", content="B."),
            UserMessage(role="user", content="one"),
            UserMessage(role="user", content="two"),
            ToolMessage(role="tool", tool_call_id="x", content="r1"),
            ToolMessage(role="tool", tool_call_id="y", content="r2"),
        ],
    )

    prompt = render_qwen3(call)

    assert prompt.startswith("<|im_start|>system\n\nA.\n\nB.<|im_end|>\n")
    # One merged user turn, and the last one (tool results don't count as user turns).
    assert "<|im_start|>user\none\n\ntwo /no_think<|im_end|>\n" in prompt
    assert prompt.count("<tool_response>") == 2


def test_nested_properties_keep_their_order_and_top_level_ones_are_sorted() -> None:
    tool = ToolDefinition(
        name="t",
        description="d",
        parameters={
            "type": "object",
            "properties": {
                "z": {"type": "object", "properties": {"b": {"type": "string"}, "a": {}}},
                "a": {"type": ["string", "null"], "enum": ["x"], "description": "<a>"},
            },
        },
    )

    prompt = render_qwen3(ModelCall("m", [UserMessage(role="user", content="x")], [tool]))

    assert (
        '{"a":{"type":["string","null"],"description":"\\u003ca\\u003e","enum":["x"]},'
        '"z":{"type":"object","properties":{"b":{"type":"string"},"a":{}}}}'
    ) in prompt
