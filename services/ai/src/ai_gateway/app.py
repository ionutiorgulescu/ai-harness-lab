"""Composition root: builds the FastAPI app from validated settings and wires its parts."""

from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI

import ai_gateway
from ai_gateway.api import health
from ai_gateway.api.middleware import log_requests
from ai_gateway.config import Settings
from ai_gateway.log import get_logger

log = get_logger(__name__)


def create_app(settings: Settings) -> FastAPI:
    """A factory instead of a module-level `app`, so tests build apps with their own settings."""

    @asynccontextmanager
    async def lifespan(_app: FastAPI) -> AsyncIterator[None]:
        # Code before `yield` runs at start-up, after it at shutdown (like NestJS
        # onApplicationBootstrap / onApplicationShutdown).
        log.info(
            "gateway started",
            version=ai_gateway.__version__,
            model=settings.ollama_model,
            ollama=str(settings.ollama_base_url),
        )
        yield
        log.info("gateway stopped")

    app = FastAPI(
        title="AI gateway",
        version=ai_gateway.__version__,
        lifespan=lifespan,
        # The API contract is the hand-written contracts/ai-gateway.openapi.yaml
        # (ADR 0010), so FastAPI's generated spec and docs UI are turned off.
        openapi_url=None,
    )
    app.state.settings = settings
    app.middleware("http")(log_requests)
    app.include_router(health.router)
    return app
