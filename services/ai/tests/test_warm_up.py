import asyncio

import pytest

from ai_gateway.providers.base import ModelNotFoundError
from ai_gateway.providers.fake import FakeProvider
from ai_gateway.warm_up import warm_up, warm_up_in_background
from tests.support import LogLines

pytestmark = pytest.mark.anyio


async def test_warms_up_the_model_and_logs_how_long_it_took(json_logs: LogLines) -> None:
    provider = FakeProvider()

    assert await warm_up(provider, "qwen3:8b") is True

    assert provider.warmed == ["qwen3:8b"]
    [entry] = [line for line in json_logs() if line["event"] == "model warmed up"]
    assert entry["model"] == "qwen3:8b"
    assert isinstance(entry["duration_ms"], float)


async def test_a_failed_warm_up_is_logged_not_raised(json_logs: LogLines) -> None:
    provider = FakeProvider()
    provider.warm_error = ModelNotFoundError("qwen3:8b")

    assert await warm_up(provider, "qwen3:8b") is False

    [entry] = [line for line in json_logs() if line["event"] == "warm-up failed"]
    assert entry["level"] == "warning"
    assert entry["error"] == "Model 'qwen3:8b' is not installed."


class _NeverLoads(FakeProvider):
    """A model that takes forever to load."""

    async def warm_up(self, model: str) -> None:
        self.warmed.append(model)
        await asyncio.Event().wait()


async def test_runs_in_the_background_and_stops_when_the_app_stops(json_logs: LogLines) -> None:
    provider = _NeverLoads()

    async with warm_up_in_background(provider, "qwen3.8:27b"):
        await asyncio.sleep(0)  # let the task start; the app is serving meanwhile
        assert provider.warmed == ["qwen3.8:27b"]

    assert "warm-up cancelled" in [line["event"] for line in json_logs()]


async def test_a_finished_warm_up_is_left_alone_at_shutdown(json_logs: LogLines) -> None:
    async with warm_up_in_background(FakeProvider(), "qwen3:8b"):
        await asyncio.sleep(0.01)

    events = [line["event"] for line in json_logs()]
    assert "model warmed up" in events
    assert "warm-up cancelled" not in events
