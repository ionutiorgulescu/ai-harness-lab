"""Request middleware."""

import re
import time
from collections.abc import Awaitable, Callable, Mapping

import structlog
from fastapi import Request, Response

from ai_gateway.log import get_logger

log = get_logger(__name__)

# W3C Trace Context: version-traceid-parentid-flags. All-zero trace ids are invalid.
_TRACEPARENT = re.compile(r"[0-9a-f]{2}-(?P<trace_id>[0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}")
_RUN_ID = re.compile(r"[A-Za-z0-9_-]{1,64}")


async def log_requests(
    request: Request, call_next: Callable[[Request], Awaitable[Response]]
) -> Response:
    """One log line per request, with fields bound for every line logged meanwhile."""
    structlog.contextvars.clear_contextvars()
    structlog.contextvars.bind_contextvars(
        method=request.method, path=request.url.path, **_correlation_ids(request.headers)
    )
    started = time.perf_counter()
    try:
        response = await call_next(request)
    except Exception:
        log.exception("request failed", duration_ms=_elapsed_ms(started))
        raise
    log.info("request", status=response.status_code, duration_ms=_elapsed_ms(started))
    return response


def _correlation_ids(headers: Mapping[str, str]) -> dict[str, str]:
    """The trace and agent-run ids sent by the caller, if well-formed.

    A malformed value is ignored, not rejected: tracing must never fail a request
    (the W3C Trace Context rule for an invalid traceparent).
    """
    ids: dict[str, str] = {}
    traceparent = _TRACEPARENT.fullmatch(headers.get("traceparent", ""))
    if traceparent and traceparent["trace_id"] != "0" * 32:
        ids["trace_id"] = traceparent["trace_id"]
    if _RUN_ID.fullmatch(run_id := headers.get("x-run-id", "")):
        ids["run_id"] = run_id
    return ids


def _elapsed_ms(started: float) -> float:
    return round((time.perf_counter() - started) * 1000, 1)
