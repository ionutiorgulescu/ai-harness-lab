"""How Go prints values, for reproducing Ollama's prompts byte for byte.

Ollama renders chat templates in Go, so the text a model reads contains Go's JSON
(`encoding/json`) and Go's default formatting (`fmt`'s `%v`). Counting tokens exactly
means producing exactly the same text.
"""

import json
import math
from collections.abc import Mapping, Sequence
from decimal import Decimal

# encoding/json escapes these even though JSON doesn't require it (HTML safety).
_GO_EXTRA_ESCAPES = {
    "<": "\\u003c",
    ">": "\\u003e",
    "&": "\\u0026",
    "\u2028": "\\u2028",
    "\u2029": "\\u2029",
}


def go_json(value: object, *, sort_keys: bool = True) -> str:
    """Like Go's `json.Marshal`: compact, map keys sorted, HTML characters escaped.

    JSON numbers arrive in Go as float64, so 5 and 5.0 both print as `5`.
    `sort_keys=False` keeps insertion order (Ollama's ordered maps).
    """
    match value:
        case None:
            return "null"
        case bool():
            return "true" if value else "false"
        case int() | float():
            return _go_float(float(value), json_style=True)
        case str():
            return _go_string(value)
        case Mapping():
            items = sorted(value.items()) if sort_keys else value.items()
            return "{" + ",".join(f"{_go_string(str(k))}:{go_json(v)}" for k, v in items) + "}"
        case Sequence():
            return "[" + ",".join(go_json(item) for item in value) + "]"
        case _:
            raise TypeError(f"not a JSON value: {type(value).__name__}")


def go_fmt(value: object) -> str:
    """Like Go's `fmt.Sprint` for the values JSON decodes to (`%v`)."""
    match value:
        case None:
            return "<nil>"
        case bool():
            return "true" if value else "false"
        case int() | float():
            return _go_float(float(value), json_style=False)
        case str():
            return value
        case Mapping():
            return (
                "map["
                + " ".join(f"{go_fmt(k)}:{go_fmt(v)}" for k, v in sorted(value.items()))
                + "]"
            )
        case Sequence():
            return "[" + " ".join(go_fmt(item) for item in value) + "]"
        case _:
            raise TypeError(f"not a JSON value: {type(value).__name__}")


def _go_string(text: str) -> str:
    escaped = json.dumps(text, ensure_ascii=False)  # quotes, \\, \n, \t, control chars
    for char, escape in _GO_EXTRA_ESCAPES.items():
        escaped = escaped.replace(char, escape)
    return escaped


def _go_float(number: float, *, json_style: bool) -> str:
    """Shortest round-trip digits, laid out the way Go does.

    encoding/json: plain notation, except below 1e-6 or from 1e21 (`1e-7`, `1e+21`).
    fmt's %v (%g, shortest): exponent when the decimal exponent is below -4 or at least 6,
    padded to two digits (`1e-07`, `1.234567e+06`).
    """
    if math.isnan(number) or math.isinf(number):
        raise ValueError("JSON has no NaN or infinity")
    if number == 0:
        return "0"
    sign = "-" if number < 0 else ""
    digits, exponent = _shortest_digits(abs(number))
    if json_style:
        use_exponent = abs(number) < 1e-6 or abs(number) >= 1e21
    else:
        use_exponent = exponent < -4 or exponent >= 6
    if not use_exponent:
        return sign + _plain(digits, exponent)
    mantissa = digits[0] + ("." + digits[1:] if len(digits) > 1 else "")
    exp_digits = str(abs(exponent))
    if not json_style or exponent > 0:
        exp_digits = exp_digits.rjust(2, "0")
    return f"{sign}{mantissa}e{'-' if exponent < 0 else '+'}{exp_digits}"


def _shortest_digits(magnitude: float) -> tuple[str, int]:
    """("15", 2) for 150.0: the shortest digits that round-trip, and the decimal exponent
    of the first digit. Python's repr and Go both produce the shortest round-trip form."""
    decimal = Decimal(repr(magnitude)).normalize()
    _, digit_tuple, exponent = decimal.as_tuple()
    if not isinstance(exponent, int):  # "n" / "F": NaN or infinity
        raise ValueError("JSON has no NaN or infinity")
    digits = "".join(map(str, digit_tuple))
    return digits, exponent + len(digits) - 1


def _plain(digits: str, exponent: int) -> str:
    if exponent < 0:
        return "0." + "0" * (-exponent - 1) + digits
    if exponent + 1 >= len(digits):
        return digits + "0" * (exponent + 1 - len(digits))
    return digits[: exponent + 1] + "." + digits[exponent + 1 :]
