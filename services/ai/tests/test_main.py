import pytest

from ai_gateway.__main__ import main


def test_exits_with_a_clear_message_on_invalid_config(
    clean_env: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    clean_env.setenv("AI_GATEWAY_PORT", "0")

    assert main() == 1
    assert "AI_GATEWAY_PORT" in capsys.readouterr().err
