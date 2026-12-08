"""Request middleware."""

import time
from collections.abc import Awaitable, Callable

import structlog
from fastapi import Request, Response

from ai_gateway.log import get_logger

log = get_logger(__name__)


async def log_requests(
    request: Request, call_next: Callable[[Request], Awaitable[Response]]
) -> Response:
    """One log line per request, with fields bound for every line logged meanwhile."""
    structlog.contextvars.clear_contextvars()
    structlog.contextvars.bind_contextvars(method=request.method, path=request.url.path)
    started = time.perf_counter()
    try:
        response = await call_next(request)
    except Exception:
        log.exception("request failed", duration_ms=_elapsed_ms(started))
        raise
    log.info("request", status=response.status_code, duration_ms=_elapsed_ms(started))
    return response


def _elapsed_ms(started: float) -> float:
    return round((time.perf_counter() - started) * 1000, 1)
