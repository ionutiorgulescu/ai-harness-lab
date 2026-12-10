import json

import pytest

from ai_gateway.providers.lenient_json import loads_all


def test_valid_json_needs_no_repair() -> None:
    assert loads_all('{"a": 1}') == ([{"a": 1}], [])


def test_reads_several_values_in_a_row() -> None:
    assert loads_all(' {"a": 1}\n{"b": 2} ') == ([{"a": 1}, {"b": 2}], [])


def test_empty_text_has_no_values() -> None:
    assert loads_all("  \n") == ([], [])


def test_a_raw_line_break_inside_a_string_is_read_as_written() -> None:
    values, repairs = loads_all('{"code": "x = 1\nprint(x)"}')

    assert values == [{"code": "x = 1\nprint(x)"}]
    assert repairs == ["raw line breaks or tabs inside a string read as written"]


def test_an_escape_json_does_not_have_keeps_its_backslash() -> None:
    # What qwen3:8b writes: Python's \' inside a JSON string.
    values, repairs = loads_all(r"""{"code": "print('NVDA\'s drawdown')"}""")

    assert values == [{"code": r"print('NVDA\'s drawdown')"}]  # valid Python, as meant
    assert repairs == ["1 escape(s) JSON doesn't have (like \\') kept as written"]


def test_valid_escapes_next_to_a_repaired_one_are_left_alone() -> None:
    # \\ is one backslash, \n a line break, \u00e9 an é; only \d is not a JSON escape.
    values, _ = loads_all(r'{"code": "a\\b\nc\u00e9 \d"}')

    assert values == [{"code": "a\\b\nc\u00e9 \\d"}]


def test_a_broken_u_escape_is_kept_as_text() -> None:
    assert loads_all(r'{"path": "C:\users"}')[0] == [{"path": "C:\\users"}]


def test_what_cannot_be_repaired_is_still_an_error() -> None:
    with pytest.raises(json.JSONDecodeError):
        loads_all('{"code": "print(1)"')  # the closing brace is missing
