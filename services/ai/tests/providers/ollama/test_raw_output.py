import json
from pathlib import Path

import pytest

from ai_gateway.providers.ollama.raw_output import parse_raw_output

RECORDED = sorted((Path(__file__).parent / "recorded").glob("*.json"))


@pytest.mark.parametrize("path", RECORDED, ids=lambda path: path.stem)
def test_recorded_calls_ollama_dropped_are_read_and_their_code_compiles(path: Path) -> None:
    # Real qwen3:8b output that /api/chat turned into an empty reply: the JSON has \' in it.
    text = json.loads(path.read_text())["response"]

    output = parse_raw_output(text)

    [call] = output.tool_calls
    assert (call.name, call.problem) == ("run_python", None)
    assert call.repairs == ("1 escape(s) JSON doesn't have (like \\') kept as written",)
    assert isinstance(call.arguments, dict)
    compile(call.arguments["code"], "<run_python>", "exec")  # the code the model meant
    assert output.content == ""
    assert call.id.startswith("call_")


def test_a_plain_answer_has_no_tool_calls() -> None:
    output = parse_raw_output("KO closed at $62.10.")

    assert output.content == "KO closed at $62.10."
    assert (output.thinking, output.tool_calls) == (None, ())


def test_thinking_is_split_from_the_answer() -> None:
    output = parse_raw_output("<think>\nThe quote is in.\n</think>\n\nKO is at $62.10.")

    assert output.thinking == "The quote is in."
    assert output.content == "KO is at $62.10."


def test_thinking_cut_off_by_the_token_limit_is_all_thinking() -> None:
    output = parse_raw_output("<think>\nFirst I need")

    assert (output.thinking, output.content) == ("First I need", "")


def test_an_empty_think_block_is_no_thinking() -> None:
    assert parse_raw_output("<think>\n\n</think>\n\nHi").thinking is None


def test_several_calls_in_one_block_and_across_blocks() -> None:
    output = parse_raw_output(
        "Let me check.\n<tool_call>\n"
        '{"name": "get_quote", "arguments": {"symbol": "KO"}}\n'
        '{"name": "get_quote", "arguments": {"symbol": "PEP"}}\n'
        "</tool_call>\n<tool_call>\n"
        '{"name": "get_news", "arguments": {"symbol": "KO"}}\n</tool_call>'
    )

    assert [(c.name, c.arguments) for c in output.tool_calls] == [
        ("get_quote", {"symbol": "KO"}),
        ("get_quote", {"symbol": "PEP"}),
        ("get_news", {"symbol": "KO"}),
    ]
    assert len({c.id for c in output.tool_calls}) == 3
    assert output.content == "Let me check."


def test_a_call_that_cannot_be_read_becomes_a_problem_for_the_model() -> None:
    block = '{"name": "run_python", "arguments": {"code": "print(1)"}'  # one brace short

    [call] = parse_raw_output(f"<tool_call>\n{block}\n</tool_call>").tool_calls

    assert call.name == "run_python"  # found in the text, so the model knows which call
    assert call.arguments == block
    assert call.problem is not None
    assert call.problem.startswith("The tool call is not valid JSON (")
    assert '{"name": "<tool>", "arguments": {...}}' in call.problem


def test_a_call_cut_off_by_the_token_limit_says_so() -> None:
    [call] = parse_raw_output('<tool_call>\n{"name": "run_python", "argu').tool_calls

    assert call.problem is not None
    assert call.problem.startswith("The tool call was cut off.")


@pytest.mark.parametrize(
    ("block", "name"),
    [('{"name": "get_quote"}', "get_quote"), ('["get_quote"]', "unknown"), ("", "unknown")],
    ids=["no arguments", "not an object", "empty"],
)
def test_a_call_without_a_name_and_arguments_is_a_problem(block: str, name: str) -> None:
    [call] = parse_raw_output(f"<tool_call>\n{block}\n</tool_call>").tool_calls

    assert call.name == name
    assert call.problem is not None
