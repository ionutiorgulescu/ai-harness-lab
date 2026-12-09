import pytest
from jsonschema import Draft202012Validator

from ai_gateway.tool_calls.repair import NOT_CONVERTIBLE, convert, json_pointer, repair


@pytest.mark.parametrize(
    ("value", "expected_type", "result"),
    [
        ("5", "integer", 5),
        ("-12", "integer", -12),
        ("61.2", "number", 61.2),
        ("61.20", "number", 61.2),  # same number, different spelling
        ("7", "number", 7.0),
        ("true", "boolean", True),
        ("false", "boolean", False),
        (3.0, "integer", 3),
        ('{"symbol": "KO"}', "object", {"symbol": "KO"}),
        ('["KO", "PEP"]', "array", ["KO", "PEP"]),
    ],
)
def test_lossless_conversions(value: object, expected_type: str, result: object) -> None:
    assert convert(value, [expected_type]) == result


@pytest.mark.parametrize(
    ("value", "expected_type"),
    [
        ("007", "integer"),  # may be an id: leading zeros carry meaning
        ("5.5", "integer"),
        (3.5, "integer"),
        ("1e3", "number"),  # unusual spelling: leave it to the model
        ("0.12345678901234567890123", "number"),  # a float can't hold all these digits
        ("True", "boolean"),
        ("yes", "boolean"),
        ("1", "boolean"),
        (5, "string"),  # no conversions *to* text: the schema may require a format
        ("null", "null"),
        ("[1, 2]", "object"),  # JSON, but the wrong kind
        ("not json", "object"),
        (True, "integer"),  # a JSON boolean is not a number
    ],
)
def test_conversions_that_could_change_meaning_are_refused(
    value: object, expected_type: str
) -> None:
    assert convert(value, [expected_type]) is NOT_CONVERTIBLE


def test_tries_each_allowed_type_in_order() -> None:
    assert convert("5", ["null", "integer"]) == 5


def test_repairs_nested_values_and_describes_each_repair() -> None:
    validator = Draft202012Validator(
        {
            "type": "object",
            "properties": {
                "limit": {"type": "integer"},
                "filters": {
                    "type": "object",
                    "properties": {"min_price": {"type": "number"}},
                },
            },
        }
    )
    arguments = {"limit": "5", "filters": '{"min_price": "10.5"}'}

    repaired, repairs = repair(arguments, validator)

    assert repaired == {"limit": 5, "filters": {"min_price": 10.5}}
    assert repairs == [
        '/limit: "5" → 5',
        "/filters: JSON text parsed into an object",
        '/filters/min_price: "10.5" → 10.5',  # only visible once /filters was parsed
    ]
    assert arguments == {"limit": "5", "filters": '{"min_price": "10.5"}'}  # input untouched


def test_arguments_sent_as_json_text_are_parsed() -> None:
    validator = Draft202012Validator({"type": "object"})

    repaired, repairs = repair('{"symbol": "KO"}', validator)

    assert repaired == {"symbol": "KO"}
    assert repairs == ["(arguments): JSON text parsed into an object"]


def test_anyof_mismatches_are_not_guessed() -> None:
    validator = Draft202012Validator(
        {"type": "object", "properties": {"n": {"anyOf": [{"type": "integer"}, {"type": "null"}]}}}
    )

    repaired, repairs = repair({"n": "5"}, validator)

    assert (repaired, repairs) == ({"n": "5"}, [])


@pytest.mark.parametrize(
    ("path", "pointer"),
    [([], ""), (["symbol"], "/symbol"), (["items", 0, "a/b~c"], "/items/0/a~1b~0c")],
)
def test_json_pointers(path: list[str | int], pointer: str) -> None:
    assert json_pointer(path) == pointer
