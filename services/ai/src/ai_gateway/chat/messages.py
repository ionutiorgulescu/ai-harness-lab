"""Conversation types, validated with pydantic (the equivalent of class-validator DTOs).

Every model is strict (unknown fields are rejected) and immutable, as the contract requires
for requests.
"""

from typing import Annotated, Literal

from jsonschema import Draft202012Validator
from jsonschema.exceptions import SchemaError
from pydantic import BaseModel, BeforeValidator, ConfigDict, Field, field_validator

MAX_CONTENT_CHARS = 200_000
MAX_TOOL_CALLS = 64

Content = Annotated[str, Field(max_length=MAX_CONTENT_CHARS)]
ToolName = Annotated[str, Field(pattern=r"^[A-Za-z0-9_-]{1,64}$")]
ToolCallId = Annotated[str, Field(min_length=1, max_length=64)]


def _reject_null(value: object) -> object:
    if value is None:
        raise ValueError("leave the field out instead of sending null")
    return value


# For optional fields: `None` is the default when the field is left out, but an explicit
# JSON null is rejected, as the contract's types don't allow null.
NotNull = BeforeValidator(_reject_null)


def _whole_float_to_int(value: object) -> object:
    if isinstance(value, float) and value.is_integer():
        return int(value)
    return value


# JSON has one number type, so 100.0 is the integer 100 (JSON Schema agrees). Strict mode
# would reject it; this accepts it. Text like "100" is still rejected.
JsonInt = Annotated[int, BeforeValidator(_whole_float_to_int)]


class _Strict(BaseModel):
    # strict: no type coercion ("5" is not 5, 0 is not false), so a caller's bug fails
    # loudly instead of being guessed at. JSON arrays still fill tuple fields (strict=False
    # on those fields only; their items stay strict).
    model_config = ConfigDict(extra="forbid", frozen=True, strict=True)


class ToolCall(_Strict):
    """A tool call with arguments that match the tool's schema."""

    id: ToolCallId
    name: ToolName
    arguments: dict[str, object]
    repairs: tuple[str, ...] = Field(default=(), strict=False)


class SystemMessage(_Strict):
    role: Literal["system"]
    content: Content


class UserMessage(_Strict):
    role: Literal["user"]
    content: Content


class AssistantMessage(_Strict):
    role: Literal["assistant"]
    content: Content
    tool_calls: tuple[ToolCall, ...] = Field(default=(), max_length=MAX_TOOL_CALLS, strict=False)


class ToolMessage(_Strict):
    """The result of executing a tool call, as text (usually JSON)."""

    role: Literal["tool"]
    tool_call_id: ToolCallId
    content: Content


# A discriminated union, like a TypeScript `type Message = A | B | C` narrowed on `role`:
# pydantic reads `role` first and validates against that one class only.
Message = Annotated[
    SystemMessage | UserMessage | AssistantMessage | ToolMessage,
    Field(discriminator="role"),
]


class ToolDefinition(_Strict):
    name: ToolName
    description: Annotated[str, Field(min_length=1, max_length=2000)]
    parameters: dict[str, object]
    """JSON Schema (draft 2020-12) for the arguments, checked when the request arrives."""

    @field_validator("parameters")
    @classmethod
    def _is_a_usable_schema(cls, schema: dict[str, object]) -> dict[str, object]:
        if schema.get("type") != "object":
            raise ValueError('a tool\'s parameters schema must have "type": "object"')
        try:
            Draft202012Validator.check_schema(schema)
        except SchemaError as exc:
            raise ValueError(f"not a valid JSON Schema (draft 2020-12): {exc.message}") from None
        if remote := sorted(_non_local_refs(schema)):
            # The validator never downloads them, so they could only fail later.
            raise ValueError(f"only local $ref values (starting with '#') are allowed: {remote}")
        return schema


def _non_local_refs(node: object) -> set[str]:
    """Every `$ref`/`$dynamicRef` in a schema that points outside it."""
    if isinstance(node, list):
        return set().union(*map(_non_local_refs, node))
    if not isinstance(node, dict):
        return set()
    found = {
        value
        for key, value in node.items()
        if key in ("$ref", "$dynamicRef") and isinstance(value, str) and not value.startswith("#")
    }
    return found.union(*map(_non_local_refs, node.values()))


class ChatOptions(_Strict):
    temperature: Annotated[Annotated[float, Field(ge=0, le=2)] | None, NotNull] = None
    max_tokens: Annotated[Annotated[JsonInt, Field(ge=1, le=32_768)] | None, NotNull] = None
    seed: Annotated[JsonInt | None, NotNull] = None
    think: bool = False
