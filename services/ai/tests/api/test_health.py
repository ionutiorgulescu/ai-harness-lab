from fastapi.testclient import TestClient

import ai_gateway
from ai_gateway.providers.base import ModelUnavailableError
from ai_gateway.providers.fake import FakeProvider


def test_reports_ok_and_version(client: TestClient) -> None:
    response = client.get("/health")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "version": ai_gateway.__version__}


def test_ready_when_the_model_server_answers(client: TestClient) -> None:
    response = client.get("/ready")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "version": ai_gateway.__version__}


def test_not_ready_is_a_503_problem(client: TestClient, fake_provider: FakeProvider) -> None:
    fake_provider.ready_error = ModelUnavailableError("Can't reach Ollama")

    response = client.get("/ready")

    assert response.status_code == 503
    assert response.json()["type"] == "urn:ai-gateway:problem:model-unavailable"
    assert client.get("/health").status_code == 200  # still live: no restart needed
