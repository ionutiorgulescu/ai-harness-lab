from fastapi.testclient import TestClient

from tests.support import LogLines


def test_logs_one_line_per_request(client: TestClient, json_logs: LogLines) -> None:
    client.get("/health")

    [request] = [line for line in json_logs() if line["event"] == "request"]
    assert request["method"] == "GET"
    assert request["path"] == "/health"
    assert request["status"] == 200
    assert isinstance(request["duration_ms"], float)
