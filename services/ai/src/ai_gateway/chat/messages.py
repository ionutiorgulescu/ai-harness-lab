"""Conversation types, validated with pydantic (the equivalent of class-validator DTOs).

Every model is strict (unknown fields are rejected) and immutable, as the contract requires
for requests.
"""

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

MAX_CONTENT_CHARS = 200_000
MAX_TOOL_CALLS = 64

Content = Annotated[str, Field(max_length=MAX_CONTENT_CHARS)]
ToolName = Annotated[str, Field(pattern=r"^[A-Za-z0-9_-]{1,64}$")]
ToolCallId = Annotated[str, Field(min_length=1, max_length=64)]


class _Strict(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)


class ToolCall(_Strict):
    """A tool call with arguments that match the tool's schema."""

    id: ToolCallId
    name: ToolName
    arguments: dict[str, object]
    repairs: tuple[str, ...] = ()


class SystemMessage(_Strict):
    role: Literal["system"]
    content: Content


class UserMessage(_Strict):
    role: Literal["user"]
    content: Content


class AssistantMessage(_Strict):
    role: Literal["assistant"]
    content: Content
    tool_calls: tuple[ToolCall, ...] = Field(default=(), max_length=MAX_TOOL_CALLS)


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
    """JSON Schema for the arguments. Its full validity is checked with the tool calls."""

    @field_validator("parameters")
    @classmethod
    def _describes_an_object(cls, schema: dict[str, object]) -> dict[str, object]:
        if schema.get("type") != "object":
            raise ValueError('a tool\'s parameters schema must have "type": "object"')
        return schema


class ChatOptions(_Strict):
    temperature: Annotated[float, Field(ge=0, le=2)] | None = None
    max_tokens: Annotated[int, Field(ge=1, le=32_768)] | None = None
    seed: int | None = None
    think: bool = False
