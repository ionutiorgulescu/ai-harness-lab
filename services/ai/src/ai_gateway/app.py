"""Composition root: builds the FastAPI app from validated settings and wires its parts."""

from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI

import ai_gateway
from ai_gateway.api import chat, health, models, tokens
from ai_gateway.api.middleware import log_requests
from ai_gateway.api.problems import install_problem_handlers
from ai_gateway.config import Settings
from ai_gateway.log import get_logger
from ai_gateway.providers.ollama import OllamaProvider, create_ollama_client

log = get_logger(__name__)


def create_app(settings: Settings) -> FastAPI:
    """A factory instead of a module-level `app`, so tests build apps with their own settings."""

    @asynccontextmanager
    async def lifespan(_app: FastAPI) -> AsyncIterator[None]:
        # Code before `yield` runs at start-up, after it at shutdown (like NestJS
        # onApplicationBootstrap / onApplicationShutdown). `async with` closes the HTTP
        # client, and its open connections to Ollama, when the app stops.
        async with create_ollama_client(
            str(settings.ollama_base_url), settings.ollama_timeout_seconds
        ) as client:
            # Injected via api/dependencies.py.
            app.state.provider = OllamaProvider(client, settings.ollama_context_length)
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
    install_problem_handlers(app)
    for module in (chat, tokens, models, health):
        app.include_router(module.router)
    return app
