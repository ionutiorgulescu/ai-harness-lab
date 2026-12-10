from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from ai_gateway.app import create_app
from ai_gateway.config import ConfigError, Settings, load_settings
from ai_gateway.providers.fake import FakeProvider
from ai_gateway.providers.ollama import OllamaProvider
from tests.support import LogLines


def test_generated_openapi_and_docs_are_disabled(client: TestClient) -> None:
    # The contract is the hand-written spec in contracts/ (ADR 0010).
    assert client.get("/openapi.json").status_code == 404
    assert client.get("/docs").status_code == 404


def test_logs_start_up_and_shutdown(settings: Settings, json_logs: LogLines) -> None:
    with TestClient(create_app(settings)):
        pass

    events = [line["event"] for line in json_logs() if line["logger"] == "ai_gateway.app"]
    assert events == ["gateway started", "gateway stopped"]


def test_start_up_never_waits_for_or_fails_on_the_warm_up(json_logs: LogLines) -> None:
    # Nothing listens on port 9: the warm-up fails, in the background.
    settings = Settings(ollama_warm_up=True, ollama_base_url="http://127.0.0.1:9")

    with TestClient(create_app(settings)) as client:
        assert client.get("/health").status_code == 200

    warm_up = [line for line in json_logs() if line["logger"] == "ai_gateway.warm_up"]
    # Either it failed already, or it was still trying and stopped at shutdown.
    assert [line["event"] for line in warm_up] in (["warm-up failed"], ["warm-up cancelled"])


def test_start_up_creates_the_ollama_provider(settings: Settings) -> None:
    app = create_app(settings)

    with TestClient(app):
        assert isinstance(app.state.provider, OllamaProvider)


def test_the_fake_provider_plays_its_script_over_http(tmp_path: Path) -> None:
    script = tmp_path / "script.json"
    script.write_text('[{"content": "Scripted answer."}]')
    settings = Settings(ai_provider="fake", ai_fake_script=script)
    app = create_app(settings)

    with TestClient(app) as client:
        assert isinstance(app.state.provider, FakeProvider)
        response = client.post("/v1/chat", json={"messages": [{"role": "user", "content": "Hi"}]})

    assert response.status_code == 200
    assert response.json()["message"]["content"] == "Scripted answer."


def test_the_fake_provider_needs_a_script(clean_env: pytest.MonkeyPatch) -> None:
    clean_env.setenv("AI_PROVIDER", "fake")

    with pytest.raises(ConfigError, match="AI_FAKE_SCRIPT is required"):
        load_settings()
