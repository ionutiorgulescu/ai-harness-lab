import pytest
from fastapi.testclient import TestClient

from tests.support import LogLines


def test_logs_one_line_per_request(client: TestClient, json_logs: LogLines) -> None:
    client.get("/health")

    [request] = [line for line in json_logs() if line["event"] == "request"]
    assert request["method"] == "GET"
    assert request["path"] == "/health"
    assert request["status"] == 200
    assert isinstance(request["duration_ms"], float)


TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"


def test_trace_and_run_ids_are_added_to_every_line(client: TestClient, json_logs: LogLines) -> None:
    client.get("/health", headers={"traceparent": TRACEPARENT, "x-run-id": "run_42"})

    [request] = [line for line in json_logs() if line["event"] == "request"]
    assert request["trace_id"] == "4bf92f3577b34da6a3ce929d0e0e4736"
    assert request["run_id"] == "run_42"


@pytest.mark.parametrize(
    "headers",
    [
        {"traceparent": "not-a-trace", "x-run-id": "has spaces"},
        {"traceparent": "00-" + "0" * 32 + "-00f067aa0ba902b7-01"},  # all-zero id is invalid
        {"x-run-id": "x" * 65},
    ],
)
def test_malformed_ids_are_ignored_not_rejected(
    client: TestClient, json_logs: LogLines, headers: dict[str, str]
) -> None:
    response = client.get("/health", headers=headers)

    assert response.status_code == 200
    [request] = [line for line in json_logs() if line["event"] == "request"]
    assert "trace_id" not in request
    assert "run_id" not in request


def test_ids_do_not_leak_into_the_next_request(client: TestClient, json_logs: LogLines) -> None:
    client.get("/health", headers={"x-run-id": "run_1"})
    client.get("/health")

    first, second = [line for line in json_logs() if line["event"] == "request"]
    assert first["run_id"] == "run_1"
    assert "run_id" not in second
