from ai_gateway.chat.messages import ToolCall, ToolDefinition
from ai_gateway.providers.base import ProposedToolCall
from ai_gateway.tool_calls import InvalidToolCall, ValidationIssue, check_tool_calls

TOOLS = [
    ToolDefinition(
        name="get_quote",
        description="Latest price",
        parameters={
            "type": "object",
            "properties": {"symbol": {"type": "string", "pattern": "^[A-Z]{1,5}$"}},
            "required": ["symbol"],
            "additionalProperties": False,
        },
    ),
    ToolDefinition(
        name="get_history",
        description="Daily closes",
        parameters={
            "type": "object",
            "properties": {"symbol": {"type": "string"}, "days": {"type": "integer"}},
            "required": ["symbol", "days"],
        },
    ),
]


def proposed(name: str, arguments: object, call_id: str = "c1") -> ProposedToolCall:
    return ProposedToolCall(id=call_id, name=name, arguments=arguments)


def test_a_valid_call_passes_unchanged() -> None:
    checked = check_tool_calls([proposed("get_quote", {"symbol": "KO"})], TOOLS)

    assert checked.valid == (ToolCall(id="c1", name="get_quote", arguments={"symbol": "KO"}),)
    assert checked.invalid == ()


def test_a_repairable_call_is_valid_and_lists_its_repairs() -> None:
    checked = check_tool_calls([proposed("get_history", {"symbol": "KO", "days": "30"})], TOOLS)

    [call] = checked.valid
    assert call.arguments == {"symbol": "KO", "days": 30}
    assert call.repairs == ('/days: "30" → 30',)


def test_an_invalid_call_reports_every_problem_in_what_the_model_wrote() -> None:
    arguments = {"symbol": "coca cola", "exchange": "NYSE"}

    checked = check_tool_calls([proposed("get_quote", arguments)], TOOLS)

    assert checked.valid == ()
    [call] = checked.invalid
    assert call.raw_arguments == arguments
    assert [issue.path for issue in call.errors] == ["", "/symbol"]
    assert "'exchange' was unexpected" in call.errors[0].message
    assert "does not match" in call.errors[1].message


def test_errors_refer_to_the_original_arguments_even_after_partial_repairs() -> None:
    arguments = {"days": "30"}  # "30" is repairable, the missing symbol is not

    [call] = check_tool_calls([proposed("get_history", arguments)], TOOLS).invalid

    assert call.raw_arguments == {"days": "30"}
    assert call.errors == (
        ValidationIssue("", "'symbol' is a required property"),
        ValidationIssue("/days", "'30' is not of type 'integer'"),
    )


def test_an_unknown_tool_is_invalid_and_names_the_offered_ones() -> None:
    [call] = check_tool_calls([proposed("buy_stock", {"symbol": "KO"})], TOOLS).invalid

    assert call == InvalidToolCall(
        id="c1",
        name="buy_stock",
        raw_arguments={"symbol": "KO"},
        errors=(
            ValidationIssue("", "unknown tool 'buy_stock'; offered tools: get_history, get_quote"),
        ),
    )


def test_arguments_that_are_not_an_object_are_invalid() -> None:
    [call] = check_tool_calls([proposed("get_quote", "KO")], TOOLS).invalid

    assert call.errors == (ValidationIssue("", "'KO' is not of type 'object'"),)


def test_long_error_messages_are_shortened() -> None:
    [call] = check_tool_calls([proposed("get_quote", {"symbol": "X" * 1000})], TOOLS).invalid

    assert len(call.errors[0].message) == 300
    assert call.errors[0].message.endswith("…")


def test_unusable_ids_are_replaced_and_order_is_kept() -> None:
    checked = check_tool_calls(
        [
            proposed("get_quote", {"symbol": "KO"}, call_id=""),
            proposed("nope", {}, call_id="x" * 65),
            proposed("get_quote", {"symbol": "PEP"}, call_id="keep-me"),
        ],
        TOOLS,
    )

    assert [call.id for call in checked.valid] == ["call_0", "keep-me"]
    assert [call.id for call in checked.invalid] == ["call_1"]


def test_a_call_that_could_not_be_read_is_invalid_with_the_reason() -> None:
    unreadable = ProposedToolCall(
        id="c1",
        name="get_quote",
        arguments='{"name": "get_quote", "arguments": {',
        problem="The tool call was cut off.",
    )

    checked = check_tool_calls([unreadable], TOOLS)

    assert checked.valid == ()
    assert checked.invalid == (
        InvalidToolCall(
            id="c1",
            name="get_quote",
            raw_arguments='{"name": "get_quote", "arguments": {',
            errors=(ValidationIssue("", "The tool call was cut off."),),
        ),
    )


def test_repairs_made_while_reading_the_call_are_kept() -> None:
    read = ProposedToolCall(
        id="c1",
        name="get_history",
        arguments={"symbol": "KO", "days": "30"},
        repairs=("1 escape(s) JSON doesn't have (like \\') kept as written",),
    )

    [call] = check_tool_calls([read], TOOLS).valid

    assert call.repairs[0] == "1 escape(s) JSON doesn't have (like \\') kept as written"
    assert len(call.repairs) == 2  # plus "30" -> 30
