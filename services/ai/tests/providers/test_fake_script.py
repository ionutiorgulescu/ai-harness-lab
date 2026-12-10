from pathlib import Path

import pytest
from pydantic import ValidationError

from ai_gateway.providers.base import ProposedToolCall
from ai_gateway.providers.fake_script import load_script


def test_loads_replies_in_order(tmp_path: Path) -> None:
    script = tmp_path / "script.json"
    script.write_text(
        '[{"tool_calls": [{"name": "get_prices", "arguments": {"symbol": "ACME"}}]},'
        ' {"content": "ACME returned 27.5%."}]'
    )

    first, second = load_script(script)

    assert first.tool_calls == (
        ProposedToolCall(id="call_0", name="get_prices", arguments={"symbol": "ACME"}),
    )
    assert first.content == ""
    assert second.content == "ACME returned 27.5%."
    assert second.tool_calls == ()


def test_an_unknown_field_is_an_error(tmp_path: Path) -> None:
    script = tmp_path / "script.json"
    script.write_text('[{"text": "typo for content"}]')

    with pytest.raises(ValidationError, match="text"):
        load_script(script)
