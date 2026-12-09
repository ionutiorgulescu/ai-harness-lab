"""Structured logging: one JSON object per line in production, readable lines in a terminal.

Everything goes through Python's standard `logging` module, so log lines from libraries
(uvicorn, httpx) get the same format and fields as ours. structlog adds the structure:
key-value fields, ISO timestamps in UTC, and request-scoped context (contextvars) that is
attached to every line logged while a request is handled.
"""

import logging
import sys
import time
from typing import TextIO

import structlog
from structlog.typing import Processor


def configure_logging(
    level: int, *, json: bool | None = None, stream: TextIO | None = None
) -> None:
    """Configure logging for the whole process. Call once, at start-up.

    `json=None` chooses automatically: human-readable when the output is a terminal,
    JSON otherwise (Docker, CI, log collectors). `stream` defaults to stderr; tests
    pass an in-memory buffer.
    """
    stream = stream or sys.stderr
    if json is None:
        json = not stream.isatty()

    _configure_structlog()
    _install_root_handler(stream, level, json=json)
    _route_uvicorn_logs()


def get_logger(name: str) -> structlog.stdlib.BoundLogger:
    logger: structlog.stdlib.BoundLogger = structlog.stdlib.get_logger(name)
    return logger


# Applied to every entry, whether it comes from structlog or from stdlib logging.
_SHARED_PROCESSORS: list[Processor] = [
    structlog.contextvars.merge_contextvars,  # request-scoped fields
    structlog.stdlib.add_logger_name,
    structlog.stdlib.add_log_level,
    structlog.processors.TimeStamper(fmt="iso", utc=True),
]


def elapsed_ms(started: float) -> float:
    """Milliseconds since `started` (a time.perf_counter() value), rounded for log lines."""
    return round((time.perf_counter() - started) * 1000, 1)


def _configure_structlog() -> None:
    """structlog loggers hand their entries to stdlib logging for formatting and output."""
    structlog.configure(
        processors=[
            *_SHARED_PROCESSORS,
            structlog.stdlib.ProcessorFormatter.wrap_for_formatter,
        ],
        logger_factory=structlog.stdlib.LoggerFactory(),
        wrapper_class=structlog.stdlib.BoundLogger,
        # No logger caching: start-up configures once, and tests reconfigure per test.
        cache_logger_on_first_use=False,
    )


def _install_root_handler(stream: TextIO, level: int, *, json: bool) -> None:
    """One handler on the root logger renders every entry, ours and the libraries'."""
    renderer: Processor = (
        structlog.processors.JSONRenderer() if json else structlog.dev.ConsoleRenderer()
    )
    handler = logging.StreamHandler(stream)
    handler.setFormatter(
        structlog.stdlib.ProcessorFormatter(
            foreign_pre_chain=_SHARED_PROCESSORS,
            processors=[
                structlog.processors.format_exc_info,  # tracebacks as a field
                structlog.stdlib.ProcessorFormatter.remove_processors_meta,
                renderer,
            ],
        )
    )
    root = logging.getLogger()
    root.handlers = [handler]
    root.setLevel(level)


def _route_uvicorn_logs() -> None:
    """uvicorn logs through the root handler; its access log is replaced by ours."""
    for name in ("uvicorn", "uvicorn.error"):
        logging.getLogger(name).handlers.clear()
        logging.getLogger(name).propagate = True
    logging.getLogger("uvicorn.access").disabled = True
