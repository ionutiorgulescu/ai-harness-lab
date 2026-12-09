"""Request and response bodies of the HTTP API, as the contract defines them
(contracts/ai-gateway.openapi.yaml). Like a NestJS `dto/` folder: routes import them from
here, never from each other. Error bodies (Problem) live with their handlers in problems.py.
"""

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

from ai_gateway.chat.messages import ChatOptions, Message, NotNull, ToolCall, ToolDefinition
from ai_gateway.providers.base import ModelCall, Timings, Usage
from ai_gateway.tool_calls import InvalidToolCall

# --- /v1/chat and /v1/tokens/count --------------------------------------------------------


class ChatRequest(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, strict=True)

    model: Annotated[Annotated[str, Field(min_length=1, max_length=128)] | None, NotNull] = None
    messages: Annotated[list[Message], Field(min_length=1, max_length=500)]
    tools: Annotated[list[ToolDefinition], Field(max_length=64)] = Field(default_factory=list)
    options: ChatOptions = Field(default_factory=ChatOptions)

    @field_validator("tools")
    @classmethod
    def _unique_names(cls, tools: list[ToolDefinition]) -> list[ToolDefinition]:
        names = [tool.name for tool in tools]
        if duplicates := sorted({name for name in names if names.count(name) > 1}):
            raise ValueError(f"tool names must be unique; repeated: {duplicates}")
        return tools

    def to_call(self, default_model: str) -> ModelCall:
        return ModelCall(
            model=self.model or default_model,
            messages=self.messages,
            tools=self.tools,
            options=self.options,
        )


class ReplyMessage(BaseModel):
    role: Literal["assistant"] = "assistant"
    content: str
    thinking: str | None = Field(default=None, exclude_if=lambda value: value is None)
    tool_calls: tuple[ToolCall, ...]


class ChatResponse(BaseModel):
    model: str
    message: ReplyMessage
    invalid_tool_calls: tuple[InvalidToolCall, ...]
    finish_reason: Literal["stop", "tool_calls", "length"]
    usage: Usage
    timings: Timings


# --- /v1/tokens/count ---------------------------------------------------------------------


class TokenCount(BaseModel):
    model: str
    prompt_tokens: int
    context_window: int  # prompt plus reply must fit in it


# --- /v1/models ---------------------------------------------------------------------------


class InstalledModel(BaseModel):
    name: str
    size_bytes: int
    quantization: str | None = Field(default=None, exclude_if=lambda value: value is None)
    capabilities: tuple[str, ...]


class ModelList(BaseModel):
    models: list[InstalledModel]


# --- /health and /ready -------------------------------------------------------------------


class HealthResponse(BaseModel):
    status: Literal["ok"]
    version: str
