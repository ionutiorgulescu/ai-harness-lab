"""Every error response is an RFC 9457 problem (`application/problem+json`).

FastAPI's exception handlers play the role of a NestJS global exception filter: routes
just raise (or let a ProviderError through), and the handlers here turn it into the
response the contract defines. `type` is stable, so clients branch on it.
"""

from collections.abc import Mapping, Sequence
from dataclasses import dataclass

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field
from starlette.exceptions import HTTPException

from ai_gateway.context_guard import ContextOverflowError
from ai_gateway.log import get_logger
from ai_gateway.providers.base import (
    ModelNotFoundError,
    ModelResponseError,
    ModelTimeoutError,
    ModelUnavailableError,
    ProviderError,
    TokenCountingUnsupportedError,
)
from ai_gateway.tool_calls import ValidationIssue
from ai_gateway.tool_calls.repair import json_pointer

log = get_logger(__name__)

MEDIA_TYPE = "application/problem+json"


class Problem(BaseModel):
    type: str
    title: str
    status: int
    detail: str | None = Field(default=None, exclude_if=lambda value: value is None)
    errors: list[ValidationIssue] | None = Field(default=None, exclude_if=lambda v: v is None)
    # context-overflow only (RFC 9457 "extension members"): the numbers behind the refusal.
    prompt_tokens: int | None = Field(default=None, exclude_if=lambda v: v is None)
    max_tokens: int | None = Field(default=None, exclude_if=lambda v: v is None)
    context_window: int | None = Field(default=None, exclude_if=lambda v: v is None)


@dataclass(frozen=True, slots=True)
class _Kind:
    slug: str
    title: str
    status: int
    show_detail: bool = True  # False when the message may quote model output


_PROVIDER_PROBLEMS: dict[type[ProviderError], _Kind] = {
    ModelNotFoundError: _Kind("model-not-found", "Model not found", 404),
    ModelUnavailableError: _Kind("model-unavailable", "Model unavailable", 503),
    ModelTimeoutError: _Kind("model-timeout", "Model timeout", 504),
    ModelResponseError: _Kind("model-error", "Model error", 502, show_detail=False),
    TokenCountingUnsupportedError: _Kind(
        "token-counting-unsupported", "Token counting unsupported", 422
    ),
}
_UNKNOWN_PROVIDER_ERROR = _Kind("model-error", "Model error", 502, show_detail=False)


def install_problem_handlers(app: FastAPI) -> None:
    # `app.exception_handler(X)` lets each handler take its own exception type.
    app.exception_handler(ProviderError)(_provider_error)
    app.exception_handler(ContextOverflowError)(_context_overflow)
    app.exception_handler(RequestValidationError)(_invalid_request)
    app.exception_handler(HTTPException)(_http_error)  # unknown route, wrong method
    app.exception_handler(Exception)(_unexpected_error)


def problem_response(problem: Problem, headers: Mapping[str, str] | None = None) -> JSONResponse:
    return JSONResponse(
        problem.model_dump(mode="json"),
        status_code=problem.status,
        media_type=MEDIA_TYPE,
        headers=headers,
    )


async def _provider_error(_request: Request, exc: ProviderError) -> JSONResponse:
    kind = _PROVIDER_PROBLEMS.get(type(exc), _UNKNOWN_PROVIDER_ERROR)
    # The full message goes to our logs only; the response gets it when it is safe to show.
    log.warning("provider error", problem=kind.slug, error=str(exc))
    return problem_response(
        Problem(
            type=f"urn:ai-gateway:problem:{kind.slug}",
            title=kind.title,
            status=kind.status,
            detail=str(exc) if kind.show_detail else None,
        )
    )


async def _context_overflow(_request: Request, exc: ContextOverflowError) -> JSONResponse:
    budget = exc.budget
    log.info("context overflow", prompt_tokens=budget.prompt_tokens, room=budget.room)
    return problem_response(
        Problem(
            type="urn:ai-gateway:problem:context-overflow",
            title="Context overflow",
            status=422,
            detail=str(exc),
            prompt_tokens=budget.prompt_tokens,
            max_tokens=budget.max_tokens,
            context_window=budget.context_window,
        )
    )


async def _invalid_request(_request: Request, exc: RequestValidationError) -> JSONResponse:
    # Messages only: pydantic's errors also carry the input, which may be prompt text.
    return _invalid(
        [ValidationIssue(_path(error["loc"]), str(error["msg"])) for error in exc.errors()]
    )


async def _http_error(_request: Request, exc: HTTPException) -> JSONResponse:
    if exc.status_code == 400:  # FastAPI's answer to a body it can't decode (not UTF-8)
        return _invalid([ValidationIssue("", str(exc.detail))])
    # "about:blank" is RFC 9457's type for plain HTTP errors with no extra meaning.
    return problem_response(
        Problem(type="about:blank", title=str(exc.detail), status=exc.status_code),
        headers=exc.headers,  # e.g. `Allow` on a 405, which RFC 9110 requires
    )


def _invalid(errors: list[ValidationIssue]) -> JSONResponse:
    return problem_response(
        Problem(
            type="urn:ai-gateway:problem:invalid-request",
            title="Invalid request",
            status=422,
            errors=errors,
        )
    )


async def _unexpected_error(_request: Request, _exc: Exception) -> JSONResponse:
    # Already logged with its traceback by the request middleware; never shown to callers.
    return problem_response(Problem(type="about:blank", title="Internal Server Error", status=500))


def _path(location: Sequence[object]) -> str:
    """("body", "messages", 0, "content") -> "/messages/0/content"; headers keep their
    place: ("header", "x-run-id") -> "/header/x-run-id"."""
    parts = [part for part in location if isinstance(part, str | int)]
    if parts[:1] == ["body"]:
        parts = parts[1:]
    return json_pointer(parts)
