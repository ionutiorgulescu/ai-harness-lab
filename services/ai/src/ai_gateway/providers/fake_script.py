"""Loads a script for the fake provider from a JSON file (AI_PROVIDER=fake).

This is how other services get a predictable gateway: the Java service's end-to-end test runs
the real gateway image with a script instead of a model. The file is a list of replies,
played in order, one per chat call:

    [{"tool_calls": [{"name": "get_prices", "arguments": {"symbol": "ACME"}}]},
     {"content": "ACME returned 27.5% in 2023."}]
"""

from pathlib import Path

from pydantic import BaseModel, ConfigDict, Field, TypeAdapter

from ai_gateway.providers.base import ModelReply
from ai_gateway.providers.fake import scripted_reply


class _ScriptedCall(BaseModel):
    model_config = ConfigDict(extra="forbid")

    name: str = Field(min_length=1)
    arguments: object  # anything: a script may test how the gateway handles bad arguments


class _ScriptedReply(BaseModel):
    model_config = ConfigDict(extra="forbid")

    content: str = ""
    tool_calls: list[_ScriptedCall] = []


_SCRIPT = TypeAdapter(list[_ScriptedReply])


def load_script(path: Path) -> list[ModelReply]:
    """Read and check the script. Raises pydantic's ValidationError naming the bad entry."""
    replies = _SCRIPT.validate_json(path.read_bytes())
    return [
        scripted_reply(reply.content, [(call.name, call.arguments) for call in reply.tool_calls])
        for reply in replies
    ]
