from collections.abc import Iterator

import pytest
from fastapi.testclient import TestClient

from ai_gateway.api.dependencies import get_provider
from ai_gateway.app import create_app
from ai_gateway.config import Settings
from ai_gateway.providers.fake import FakeProvider


def test_an_unknown_route_is_a_404_problem(client: TestClient) -> None:
    response = client.get("/v2/nothing")

    assert response.status_code == 404
    assert response.headers["content-type"] == "application/problem+json"
    assert response.json() == {"type": "about:blank", "title": "Not Found", "status": 404}


def test_a_wrong_method_is_a_405_problem(client: TestClient) -> None:
    response = client.get("/v1/chat")

    assert response.status_code == 405
    assert response.json()["title"] == "Method Not Allowed"
    assert response.headers["allow"] == "POST"  # required by RFC 9110


@pytest.fixture
def crashing_client(settings: Settings) -> Iterator[TestClient]:
    """A client whose provider fails with a bug (not a ProviderError)."""
    app = create_app(settings)
    app.dependency_overrides[get_provider] = lambda: FakeProvider([RuntimeError("db password=x")])
    # The default re-raises server errors in the test; we want to see the response.
    with TestClient(app, raise_server_exceptions=False) as client:
        yield client


def test_an_unexpected_error_is_a_500_problem_that_reveals_nothing(
    crashing_client: TestClient,
) -> None:
    response = crashing_client.post(
        "/v1/chat", json={"messages": [{"role": "user", "content": "x"}]}
    )

    assert response.status_code == 500
    assert response.headers["content-type"] == "application/problem+json"
    assert response.json() == {
        "type": "about:blank",
        "title": "Internal Server Error",
        "status": 500,
    }
