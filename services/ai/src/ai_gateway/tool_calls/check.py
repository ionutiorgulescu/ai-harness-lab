"""Sort proposed tool calls into valid (ready for the policy engine) and invalid ones."""

from collections.abc import Iterable, Sequence
from dataclasses import dataclass

from jsonschema import Draft202012Validator, ValidationError

from ai_gateway.chat.messages import ToolCall, ToolDefinition
from ai_gateway.providers.base import ProposedToolCall
from ai_gateway.tool_calls.repair import json_pointer, repair

MAX_ISSUES_PER_CALL = 20
MAX_MESSAGE_CHARS = 300  # error messages quote the value; keep them readable for the model


@dataclass(frozen=True, slots=True)
class ValidationIssue:
    path: str  # JSON Pointer into the arguments; "" for the whole call
    message: str


@dataclass(frozen=True, slots=True)
class InvalidToolCall:
    id: str
    name: str
    raw_arguments: object  # exactly as the model produced them
    errors: tuple[ValidationIssue, ...]


@dataclass(frozen=True, slots=True)
class CheckedToolCalls:
    valid: tuple[ToolCall, ...]
    invalid: tuple[InvalidToolCall, ...]


def check_tool_calls(
    proposed: Sequence[ProposedToolCall], tools: Sequence[ToolDefinition]
) -> CheckedToolCalls:
    # Formats ("date", "email") are not asserted: in JSON Schema 2020-12 they are annotations
    # by default. Meaning is checked later, by the tools themselves.
    validators = {tool.name: Draft202012Validator(tool.parameters) for tool in tools}
    valid: list[ToolCall] = []
    invalid: list[InvalidToolCall] = []
    for index, call in enumerate(proposed):
        call_id = call.id if 0 < len(call.id) <= 64 else f"call_{index}"
        match _check(call_id, call, validators):
            case ToolCall() as checked:
                valid.append(checked)
            case InvalidToolCall() as rejected:
                invalid.append(rejected)
    return CheckedToolCalls(valid=tuple(valid), invalid=tuple(invalid))


def _check(
    call_id: str, call: ProposedToolCall, validators: dict[str, Draft202012Validator]
) -> ToolCall | InvalidToolCall:
    if call.problem is not None:  # the call itself couldn't be read
        issue = ValidationIssue("", _shorten(call.problem))
        return InvalidToolCall(call_id, call.name, call.arguments, (issue,))
    validator = validators.get(call.name)
    if validator is None:
        offered = ", ".join(sorted(validators)) or "none"
        issue = ValidationIssue("", f"unknown tool {call.name!r}; offered tools: {offered}")
        return InvalidToolCall(call_id, call.name, call.arguments, (issue,))

    arguments, repairs = repair(call.arguments, validator)
    if not isinstance(arguments, dict) or not validator.is_valid(arguments):
        # Report the errors in what the model wrote, not in our partly repaired copy.
        issues = _issues(validator.iter_errors(call.arguments))
        return InvalidToolCall(call_id, call.name, call.arguments, issues)
    return ToolCall(
        id=call_id, name=call.name, arguments=arguments, repairs=(*call.repairs, *repairs)
    )


def _issues(errors: Iterable[ValidationError]) -> tuple[ValidationIssue, ...]:
    ordered = sorted(errors, key=lambda error: (json_pointer(error.absolute_path), error.message))
    return tuple(
        ValidationIssue(json_pointer(error.absolute_path), _shorten(error.message))
        for error in ordered[:MAX_ISSUES_PER_CALL]
    )


def _shorten(message: str) -> str:
    if len(message) <= MAX_MESSAGE_CHARS:
        return message
    return message[: MAX_MESSAGE_CHARS - 1] + "…"
