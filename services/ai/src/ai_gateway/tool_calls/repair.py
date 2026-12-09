"""Lossless repairs: type conversions the schema asks for that can't change a value's meaning.

Small models often write `"5"` where the schema wants the number 5, or send the arguments
object as JSON text. Converting those is safe. Anything that could change meaning is never
"repaired": "KO" stays "KO" even if the schema wants "ko", "007" is not turned into 7,
and a value that matches none of an `anyOf`'s options is left for the model to fix.
"""

import json
import re
from collections.abc import Sequence
from copy import deepcopy
from decimal import Decimal

from jsonschema import Draft202012Validator

MAX_ROUNDS = 5  # a repair can reveal a type error deeper inside the repaired value

_INTEGER_TEXT = re.compile(r"-?(0|[1-9][0-9]*)")  # no leading zeros: "007" may be an id
_NUMBER_TEXT = re.compile(r"-?(0|[1-9][0-9]*)(\.[0-9]+)?")


class _NotConvertible:
    """Marks "no lossless conversion" (None can't: null is a real JSON value)."""


NOT_CONVERTIBLE = _NotConvertible()


def repair(arguments: object, validator: Draft202012Validator) -> tuple[object, list[str]]:
    """Return the arguments with every possible lossless conversion applied, and a
    description of each one. The input is not modified."""
    current = deepcopy(arguments)
    repairs: list[str] = []
    for _ in range(MAX_ROUNDS):
        round_repairs: list[str] = []
        for error in list(validator.iter_errors(current)):
            if error.validator != "type":  # only type mismatches can be converted
                continue
            converted = convert(error.instance, _type_names(error.validator_value))
            if converted is NOT_CONVERTIBLE:
                continue
            current = _replace(current, error.absolute_path, converted)
            round_repairs.append(
                _describe(json_pointer(error.absolute_path), error.instance, converted)
            )
        if not round_repairs:
            break
        repairs += round_repairs
    return current, repairs


def convert(value: object, expected: Sequence[str]) -> object:
    """`value` converted to the first expected JSON type that it converts to losslessly."""
    for type_name in expected:
        converted = _convert_to(value, type_name)
        if converted is not NOT_CONVERTIBLE:
            return converted
    return NOT_CONVERTIBLE


def _convert_to(value: object, type_name: str) -> object:
    if isinstance(value, str):
        return _from_text(value, type_name)
    if isinstance(value, float) and type_name == "integer" and value.is_integer():
        return int(value)  # 3.0 -> 3
    return NOT_CONVERTIBLE


def _from_text(text: str, type_name: str) -> object:
    match type_name:
        case "integer" if _INTEGER_TEXT.fullmatch(text):
            return int(text)
        case "number" if _NUMBER_TEXT.fullmatch(text):
            number = float(text)
            # Only if the float holds exactly the written value ("0.1" yes, 20 digits no).
            return number if Decimal(repr(number)) == Decimal(text) else NOT_CONVERTIBLE
        case "boolean" if text in ("true", "false"):
            return text == "true"
        case "object" | "array":
            try:
                parsed = json.loads(text)
            except ValueError:
                return NOT_CONVERTIBLE
            wanted = dict if type_name == "object" else list
            return parsed if isinstance(parsed, wanted) else NOT_CONVERTIBLE
        case _:
            return NOT_CONVERTIBLE


def json_pointer(path: Sequence[str | int]) -> str:
    """RFC 6901: "/a/0/b" for a -> item 0 -> b; "" for the whole document."""
    return "".join("/" + str(part).replace("~", "~0").replace("/", "~1") for part in path)


def _type_names(schema_type: object) -> list[str]:
    if isinstance(schema_type, str):
        return [schema_type]
    if isinstance(schema_type, list):
        return [name for name in schema_type if isinstance(name, str)]
    return []


def _replace(root: object, path: Sequence[str | int], value: object) -> object:
    """Set the value at `path` (in place) and return the root, which changes if path is []."""
    if not path:
        return value
    *steps, last = path  # works for any sequence; jsonschema's paths are deques
    parent = root
    for step in steps:
        parent = parent[step]  # type: ignore[index]  # the path comes from validating root
    parent[last] = value  # type: ignore[index]
    return root


def _describe(pointer: str, before: object, after: object) -> str:
    if isinstance(after, dict | list):  # JSON text parsed: don't repeat the whole value
        kind = "object" if isinstance(after, dict) else "array"
        return f"{pointer or '(arguments)'}: JSON text parsed into an {kind}"
    return f"{pointer}: {_json(before)} → {_json(after)}"


def _json(value: object) -> str:
    return json.dumps(value, ensure_ascii=False)
