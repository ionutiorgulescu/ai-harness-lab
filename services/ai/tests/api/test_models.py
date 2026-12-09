from fastapi.testclient import TestClient

from ai_gateway.providers.base import ModelInfo
from ai_gateway.providers.fake import FakeProvider


def test_lists_installed_models(client: TestClient, fake_provider: FakeProvider) -> None:
    fake_provider.models = [
        ModelInfo("qwen3:8b", 5_225_388_164, "Q4_K_M", ("completion", "tools")),
        ModelInfo("custom:latest", 1_000, None, ()),
    ]

    response = client.get("/v1/models")

    assert response.status_code == 200
    assert response.json() == {
        "models": [
            {
                "name": "qwen3:8b",
                "size_bytes": 5_225_388_164,
                "quantization": "Q4_K_M",
                "capabilities": ["completion", "tools"],
            },
            {"name": "custom:latest", "size_bytes": 1000, "capabilities": []},  # no null
        ]
    }
