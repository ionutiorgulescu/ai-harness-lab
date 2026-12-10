"""The exact prompt text Ollama builds for a Qwen3 chat: to count its tokens, and to send it
ourselves (raw generation, see raw_output.py).

A reimplementation of the Qwen3 chat template that Ollama 0.40.2 ships (identified by its
SHA-256 below) and of the Go code that feeds it (template/template.go: `collate` and
`convertToolsForTemplate`). Ollama renders tools with Go's `fmt`, not JSON, so the model
sees e.g. `{get_quote Latest price {object <nil> <nil> [symbol] {...}}}`; we reproduce that
too, as counting is about what the model reads.
"""

import hashlib
from collections.abc import Callable, Mapping, Sequence
from dataclasses import dataclass, field

from ai_gateway.chat.messages import AssistantMessage, Message, ToolCall, ToolDefinition
from ai_gateway.providers.base import ModelCall
from ai_gateway.providers.ollama.golang import go_fmt, go_json

QWEN3_TEMPLATE_SHA256 = "ae370d884f108d16e7cc8fd5259ebc5773a0afa6e078b11f4ed7e39a27e0dfc4"

_TOOLS_INTRO = (
    "\n\n# Tools\n\nYou may call one or more functions to assist with the user query.\n\n"
    "You are provided with function signatures within <tools></tools> XML tags:\n<tools>"
)
_TOOLS_OUTRO = (
    "\n</tools>\n\nFor each function call, return a json object with function name and "
    "arguments within <tool_call></tool_call> XML tags:\n<tool_call>\n"
    '{"name": <function-name>, "arguments": <args-json-object>}\n</tool_call>'
)


def renderer_for(template: str) -> Callable[[ModelCall], str] | None:
    """The renderer for a model's chat template, if we have one for exactly that template."""
    renderers = {QWEN3_TEMPLATE_SHA256: render_qwen3}
    return renderers.get(hashlib.sha256(template.encode()).hexdigest())


@dataclass
class _Turn:
    role: str
    content: str
    tool_calls: Sequence[ToolCall] = field(default_factory=tuple)


def render_qwen3(call: ModelCall) -> str:
    system, turns = _collate(call.messages)
    think = call.options.think  # the gateway always sends `think`, so it is always "set"
    parts = []
    if system or call.tools:
        parts.append("<|im_start|>system\n")
        if system:
            parts.append("\n" + system)
        if call.tools:
            parts.append(_TOOLS_INTRO)
            parts.extend(
                f'\n{{"type": "function", "function": {_function(t)}}}' for t in call.tools
            )
            parts.append(_TOOLS_OUTRO)
        parts.append("<|im_end|>\n")

    last_user = max((i for i, turn in enumerate(turns) if turn.role == "user"), default=-1)
    for i, turn in enumerate(turns):
        last = i == len(turns) - 1
        if turn.role == "user":
            suffix = (" /think" if think else " /no_think") if i == last_user else ""
            parts.append(f"<|im_start|>user\n{turn.content}{suffix}<|im_end|>\n")
        elif turn.role == "assistant":
            parts.append("<|im_start|>assistant\n")  # history carries no thinking
            if turn.content:
                parts.append(turn.content)
            elif turn.tool_calls:
                calls = "".join(
                    f'{{"name": "{c.name}", "arguments": {go_json(c.arguments)}}}\n'
                    for c in turn.tool_calls
                )
                parts.append(f"<tool_call>\n{calls}</tool_call>")
            if not last:
                parts.append("<|im_end|>\n")
        elif turn.role == "tool":
            parts.append(
                f"<|im_start|>user\n<tool_response>\n{turn.content}\n</tool_response><|im_end|>\n"
            )
        if turn.role != "assistant" and last:
            parts.append("<|im_start|>assistant\n")
            if not think:
                parts.append("<think>\n\n</think>\n\n")
    return "".join(parts)


def _collate(messages: Sequence[Message]) -> tuple[str, list[_Turn]]:
    """Ollama's `collate`: system texts joined; consecutive turns of the same role merged,
    except tool results."""
    system: list[str] = []
    turns: list[_Turn] = []
    for message in messages:
        if message.role == "system":
            system.append(message.content)
        if turns and turns[-1].role == message.role and message.role != "tool":
            turns[-1].content += "\n\n" + message.content  # tool calls of the merged one: dropped
        else:
            calls = message.tool_calls if isinstance(message, AssistantMessage) else ()
            turns.append(_Turn(message.role, message.content, calls))
    return "\n\n".join(system), turns


# --- Tools, printed the way Ollama's Go code prints them ---------------------------------


def _function(tool: ToolDefinition) -> str:
    """`templateToolFunction` has no String method, so Go's fmt prints the struct:
    {Name Description {Type Defs Items Required Properties}}."""
    schema = tool.parameters
    parameters = " ".join(
        [
            go_fmt(schema.get("type", "")),
            go_fmt(schema.get("$defs")),
            go_fmt(schema.get("items")),
            go_fmt(_strings(schema.get("required"))),
            _properties_json(schema.get("properties"), ordered=False),  # has a String method
        ]
    )
    return f"{{{tool.name} {tool.description} {{{parameters}}}}}"


def _properties_json(properties: object, *, ordered: bool) -> str:
    """Top-level properties are a Go map (keys sorted); nested ones keep their order."""
    if not isinstance(properties, Mapping):
        return "{}" if not ordered else "null"
    items = list(properties.items()) if ordered else sorted(properties.items())
    return "{" + ",".join(f"{go_json(str(k))}:{_property_json(v)}" for k, v in items) + "}"


def _property_json(schema: object) -> str:
    """api.ToolProperty: only these keywords survive, in this order, empty ones left out."""
    if not isinstance(schema, Mapping):
        return "{}"
    fields: list[str] = []
    if any_of := schema.get("anyOf"):
        fields.append(f'"anyOf":[{",".join(_property_json(s) for s in any_of)}]')
    if types := _strings(schema.get("type")):
        fields.append(f'"type":{go_json(types[0] if len(types) == 1 else types)}')
    if (items := schema.get("items")) is not None:
        fields.append(f'"items":{go_json(items)}')
    if description := schema.get("description"):
        fields.append(f'"description":{go_json(description)}')
    if enum := schema.get("enum"):
        fields.append(f'"enum":{go_json(enum)}')
    if "properties" in schema and schema["properties"] is not None:
        fields.append(f'"properties":{_properties_json(schema["properties"], ordered=True)}')
    if required := _strings(schema.get("required")):
        fields.append(f'"required":{go_json(required)}')
    return "{" + ",".join(fields) + "}"


def _strings(value: object) -> list[str]:
    if isinstance(value, str):
        return [value]
    if isinstance(value, list):
        return [item for item in value if isinstance(item, str)]
    return []
