import pytest

from ai_gateway.providers.ollama.golang import go_fmt, go_json

# Expected values were printed by Go itself (encoding/json and fmt.Sprint).
GO_NUMBERS = [
    (5, "5", "5"),
    (61.2, "61.2", "61.2"),
    (1e21, "1e+21", "1e+21"),
    (1e20, "100000000000000000000", "1e+20"),
    (1e-7, "1e-7", "1e-07"),
    (0.000001, "0.000001", "1e-06"),
    (0.0001, "0.0001", "0.0001"),
    (-2.5e-8, "-2.5e-8", "-2.5e-08"),
    (0, "0", "0"),
    (100000, "100000", "100000"),
    (1000000, "1000000", "1e+06"),
    (1234567, "1234567", "1.234567e+06"),
    (123456.7, "123456.7", "123456.7"),
]


@pytest.mark.parametrize(("number", "as_json", "as_fmt"), GO_NUMBERS)
def test_numbers_print_like_go(number: float, as_json: str, as_fmt: str) -> None:
    assert go_json(number) == as_json
    assert go_fmt(number) == as_fmt


def test_json_sorts_keys_and_escapes_html_like_go() -> None:
    value = {"b": 1.0, "a": ["x<y&z\u2028", True, None]}

    assert go_json(value) == '{"a":["x\\u003cy\\u0026z\\u2028",true,null],"b":1}'


def test_json_can_keep_insertion_order() -> None:
    assert go_json({"b": 1, "a": 2}, sort_keys=False) == '{"b":1,"a":2}'


def test_fmt_prints_values_like_go() -> None:
    assert go_fmt({"b": [1.0, 2.0], "a": {"c": None}}) == "map[a:map[c:<nil>] b:[1 2]]"
    assert go_fmt(["symbol", "days"]) == "[symbol days]"
    assert go_fmt([]) == "[]"


def test_rejects_values_json_cannot_hold() -> None:
    with pytest.raises(ValueError, match="NaN"):
        go_json(float("nan"))
