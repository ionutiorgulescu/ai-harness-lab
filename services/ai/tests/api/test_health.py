from fastapi.testclient import TestClient

import ai_gateway


def test_reports_ok_and_version(client: TestClient) -> None:
    response = client.get("/health")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "version": ai_gateway.__version__}
