import pytest
from pydantic import TypeAdapter, ValidationError

from ai_gateway.chat.messages import (
    AssistantMessage,
    ChatOptions,
    Message,
    ToolDefinition,
    ToolMessage,
)

messages = TypeAdapter(list[Message])  # validates a list of the union, like zod's z.array()


def test_role_selects_the_message_type() -> None:
    parsed = messages.validate_python(
        [
            {"role": "system", "content": "Be brief."},
            {
                "role": "assistant",
                "content": "",
                "tool_calls": [{"id": "c1", "name": "get_quote", "arguments": {"symbol": "KO"}}],
            },
            {"role": "tool", "tool_call_id": "c1", "content": '{"price": 61.2}'},
        ]
    )

    assert isinstance(parsed[1], AssistantMessage)
    assert parsed[1].tool_calls[0].arguments == {"symbol": "KO"}
    assert isinstance(parsed[2], ToolMessage)


@pytest.mark.parametrize(
    ("message", "problem"),
    [
        ({"role": "tool", "content": "{}"}, "tool_call_id"),  # required for tool results
        ({"role": "user", "content": "hi", "name": "x"}, "Extra inputs"),  # strict
        ({"role": "robot", "content": "hi"}, "does not match any of the expected tags"),
        ({"role": "user", "content": "x" * 200_001}, "at most 200000"),
    ],
)
def test_rejects_invalid_messages(message: dict[str, object], problem: str) -> None:
    with pytest.raises(ValidationError, match=problem):
        messages.validate_python([message])


def test_tool_names_are_restricted() -> None:
    with pytest.raises(ValidationError, match="should match pattern"):
        ToolDefinition(name="get quote!", description="x", parameters={"type": "object"})


def test_tool_parameters_must_describe_an_object() -> None:
    with pytest.raises(ValidationError, match='"type": "object"'):
        ToolDefinition(name="t", description="x", parameters={"type": "string"})


def test_options_are_bounded_and_immutable() -> None:
    with pytest.raises(ValidationError):
        ChatOptions(temperature=3)

    options = ChatOptions()
    with pytest.raises(ValidationError):
        options.think = True  # type: ignore[misc]


@pytest.mark.parametrize(
    "parameters",
    [
        {"type": "object", "properties": {"n": {"type": "integr"}}},
        {"type": "object", "then": None},  # found by the contract test: `then` needs a schema
    ],
)
def test_tool_parameters_must_be_a_valid_json_schema(parameters: dict[str, object]) -> None:
    with pytest.raises(ValidationError, match="not a valid JSON Schema"):
        ToolDefinition(name="t", description="x", parameters=parameters)


def test_tool_parameters_may_only_use_local_refs() -> None:
    local: dict[str, object] = {
        "type": "object",
        "$defs": {"symbol": {"type": "string"}},
        "properties": {"symbol": {"$ref": "#/$defs/symbol"}},
    }
    ToolDefinition(name="t", description="x", parameters=local)  # accepted

    with pytest.raises(ValidationError, match=r"only local \$ref.*https://example.com/s.json"):
        ToolDefinition(
            name="t",
            description="x",
            parameters={
                "type": "object",
                "properties": {"s": {"prefixItems": [{"$ref": "https://example.com/s.json"}]}},
            },
        )
