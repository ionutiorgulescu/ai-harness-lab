from fastapi.testclient import TestClient

from ai_gateway.app import create_app
from ai_gateway.config import Settings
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
