import io
import logging
import time
from datetime import datetime

import pytest

from ai_gateway.log import configure_logging, elapsed_ms, get_logger
from tests.support import LogLines, parse_json_lines


def test_writes_one_json_object_per_line_with_utc_timestamp(json_logs: LogLines) -> None:
    get_logger("ai_gateway.test").info("model called", model="qwen3:8b", tokens=42)

    [line] = json_logs()
    assert line["event"] == "model called"
    assert line["level"] == "info"
    assert line["logger"] == "ai_gateway.test"
    assert line["model"] == "qwen3:8b"
    assert line["tokens"] == 42
    assert isinstance(line["timestamp"], str)
    assert datetime.fromisoformat(line["timestamp"]).utcoffset() is not None


def test_library_logs_get_the_same_format(json_logs: LogLines) -> None:
    # uvicorn and httpx use the standard logging module, not structlog.
    logging.getLogger("uvicorn.error").warning("port in use")

    [line] = json_logs()
    assert line["event"] == "port in use"
    assert line["level"] == "warning"
    assert line["logger"] == "uvicorn.error"


def test_exceptions_are_logged_as_a_field(json_logs: LogLines) -> None:
    try:
        raise ValueError("boom")
    except ValueError:
        get_logger("ai_gateway.test").exception("failed")

    [line] = json_logs()
    assert isinstance(line["exception"], str)
    assert "ValueError: boom" in line["exception"]


@pytest.mark.usefixtures("isolated_logging")
def test_auto_mode_writes_json_when_output_is_not_a_terminal() -> None:
    buffer = io.StringIO()  # like a pipe or a Docker log driver: not a terminal

    configure_logging(logging.INFO, stream=buffer)
    get_logger("ai_gateway.test").info("hello")

    [line] = parse_json_lines(buffer.getvalue())
    assert line["event"] == "hello"


def test_elapsed_ms_is_rounded_milliseconds() -> None:
    started = time.perf_counter() - 0.25  # a quarter of a second ago

    assert 250 <= elapsed_ms(started) < 1000
    assert elapsed_ms(started) == round(elapsed_ms(started), 1)
