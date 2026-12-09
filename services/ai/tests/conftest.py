"""Fixtures shared by every test module (pytest loads this file automatically)."""

import io
import logging
from collections.abc import Iterator

import pytest
import structlog
from fastapi.testclient import TestClient

from ai_gateway.api.dependencies import get_provider
from ai_gateway.app import create_app
from ai_gateway.config import Settings
from ai_gateway.log import configure_logging
from ai_gateway.providers.fake import FakeProvider
from tests.support import LogLines, parse_json_lines


@pytest.fixture(autouse=True)
def clean_env(monkeypatch: pytest.MonkeyPatch) -> pytest.MonkeyPatch:
    """Start every test from an environment without our variables.

    Otherwise a value exported in the developer's shell would change the results.
    `monkeypatch` undoes every change after the test.
    """
    for name in Settings.model_fields:
        monkeypatch.delenv(name.upper(), raising=False)
    return monkeypatch


@pytest.fixture
def anyio_backend() -> str:
    """Run `@pytest.mark.anyio` tests on asyncio (anyio's pytest plugin ships with FastAPI)."""
    return "asyncio"


@pytest.fixture
def settings() -> Settings:
    """Default settings, except that tests never warm up (load) a real model."""
    return Settings(ollama_warm_up=False)


@pytest.fixture
def fake_provider() -> FakeProvider:
    """The provider the `client` app uses. Script its replies in the test."""
    return FakeProvider()


@pytest.fixture
def client(settings: Settings, fake_provider: FakeProvider) -> Iterator[TestClient]:
    """A test client for an app built with default settings, talking to `fake_provider`.

    `with` runs the app's lifespan (start-up and shutdown), like the real server. The
    override replaces the injected provider, like NestJS's `overrideProvider`.
    """
    app = create_app(settings)
    app.dependency_overrides[get_provider] = lambda: fake_provider
    with TestClient(app) as client:
        yield client


@pytest.fixture
def isolated_logging() -> Iterator[None]:
    """Let a test reconfigure logging, and restore the previous setup afterwards.

    Logging is process-global, so a test that changes it would otherwise leak into others.
    """
    root = logging.getLogger()
    saved_handlers, saved_level = root.handlers[:], root.level
    yield
    structlog.reset_defaults()
    root.handlers, root.level = saved_handlers, saved_level
    logging.getLogger("uvicorn.access").disabled = False


@pytest.fixture
def json_logs(isolated_logging: None) -> LogLines:
    """Real JSON logging into a buffer; call the returned function to read the entries."""
    buffer = io.StringIO()
    configure_logging(logging.DEBUG, json=True, stream=buffer)
    return lambda: parse_json_lines(buffer.getvalue())
