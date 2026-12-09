from fastapi.testclient import TestClient

from ai_gateway.providers.base import ModelNotFoundError, TokenCountingUnsupportedError
from ai_gateway.providers.fake import FakeProvider

BODY = {"messages": [{"role": "user", "content": "What is KO worth"}]}


def test_counts_the_prompt_of_a_chat_request(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    response = client.post("/v1/tokens/count", json=BODY)

    assert response.status_code == 200
    assert response.json() == {"model": "qwen3:8b", "prompt_tokens": 4, "context_window": 16_384}
    assert fake_provider.calls == []  # counting never calls the model


def test_counts_even_when_it_does_not_fit(client: TestClient, fake_provider: FakeProvider) -> None:
    fake_provider.window = 2

    response = client.post("/v1/tokens/count", json=BODY)

    assert response.json()["prompt_tokens"] == 4  # the caller decides what to do about it


def test_takes_the_same_body_as_chat(client: TestClient) -> None:
    response = client.post("/v1/tokens/count", json=BODY | {"options": {"think": "yes"}})

    assert response.status_code == 422
    assert response.json()["errors"][0]["path"] == "/options/think"


def test_a_model_that_cannot_be_counted_is_a_422_problem(
    client: TestClient, fake_provider: FakeProvider
) -> None:
    fake_provider.count_error = TokenCountingUnsupportedError(
        "other:1b", "its chat template is not supported"
    )

    response = client.post("/v1/tokens/count", json=BODY | {"model": "other:1b"})

    assert response.status_code == 422
    assert response.json() == {
        "type": "urn:ai-gateway:problem:token-counting-unsupported",
        "title": "Token counting unsupported",
        "status": 422,
        "detail": "Can't count tokens for 'other:1b': its chat template is not supported.",
    }


def test_an_unknown_model_is_a_404_problem(client: TestClient, fake_provider: FakeProvider) -> None:
    fake_provider.count_error = ModelNotFoundError("nope:1b")

    response = client.post("/v1/tokens/count", json=BODY | {"model": "nope:1b"})

    assert response.status_code == 404
    assert response.json()["type"] == "urn:ai-gateway:problem:model-not-found"
