"""The gateway against its contract (contracts/ai-gateway.openapi.yaml).

Schemathesis generates requests from the contract, valid and invalid ones, sends them to
the app in-process, and checks every response: status codes the contract lists, the
declared content types, bodies that match the response schemas, valid requests accepted
and invalid ones rejected.
"""

from pathlib import Path

import schemathesis
from schemathesis.checks import CheckFunction
from schemathesis.generation.case import Case
from schemathesis.specs.openapi.checks import positive_data_acceptance

from ai_gateway.api.dependencies import get_provider
from ai_gateway.app import create_app
from ai_gateway.config import Settings
from ai_gateway.providers.base import ModelCall, ModelInfo, ModelReply
from ai_gateway.providers.fake import scripted_reply

CONTRACT = Path(__file__).parents[4] / "contracts" / "ai-gateway.openapi.yaml"


class AnsweringProvider:
    """Answers every call: with a call to the first offered tool, or with text."""

    async def chat(self, call: ModelCall) -> ModelReply:
        if call.tools:
            return scripted_reply(tool_calls=[(call.tools[0].name, {})], model=call.model)
        return scripted_reply("ok", model=call.model)

    async def list_models(self) -> list[ModelInfo]:
        return [ModelInfo("qwen3:8b", 5_225_388_164, "Q4_K_M", ("completion", "tools"))]

    def context_window(self, model: str) -> int:
        return 1_000_000  # big enough for any generated conversation

    async def count_tokens(self, call: ModelCall) -> int:
        return len(call.messages)

    async def check_ready(self) -> None:
        return None


app = create_app(Settings(ollama_warm_up=False))
app.dependency_overrides[get_provider] = AnsweringProvider

schema = schemathesis.openapi.from_path(CONTRACT)
schema.app = app


@schema.parametrize()
# Case is generic over a 4-parameter operation type; spelling it out adds nothing here.
def test_the_gateway_matches_its_contract(case: Case) -> None:  # type: ignore[type-arg]
    # Unique tool names is the one request rule JSON Schema can't express (the contract
    # states it in words). A body that repeats a name matches the schema, yet rejecting it
    # is correct, so the "valid data is accepted" check doesn't apply to it.
    excluded: list[CheckFunction] = (
        [positive_data_acceptance] if _repeats_a_tool_name(case.body) else []
    )
    case.call_and_validate(excluded_checks=excluded)


def _repeats_a_tool_name(body: object) -> bool:
    tools = body.get("tools") if isinstance(body, dict) else None
    if not isinstance(tools, list):
        return False
    names = [tool.get("name") for tool in tools if isinstance(tool, dict)]
    return len(names) != len(set(map(str, names)))
