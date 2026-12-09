"""Load the default model at start-up, in the background.

Loading takes from under a second (8B, file in the OS cache) to minutes (27B, from disk).
Done at start-up, the agent's first step doesn't pay for it. It runs in the background:
the gateway answers /health at once, and a model server that is down or slow at start-up
is logged, never fatal (calls load the model themselves anyway). /ready doesn't wait for
it either: a model that is still loading makes calls slower, not impossible.
"""

import asyncio
import time
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from ai_gateway.log import get_logger
from ai_gateway.providers.base import ModelProvider, ProviderError

log = get_logger(__name__)


async def warm_up(provider: ModelProvider, model: str) -> bool:
    """True if the model is ready; failures are logged, not raised."""
    started = time.perf_counter()
    try:
        await provider.warm_up(model)
    except ProviderError as error:
        log.warning("warm-up failed", model=model, error=str(error))
        return False
    log.info("model warmed up", model=model, duration_ms=_elapsed_ms(started))
    return True


@asynccontextmanager
async def warm_up_in_background(provider: ModelProvider, model: str) -> AsyncIterator[None]:
    """Starts the warm-up and returns at once; cancels it on exit if still running
    (the app is shutting down)."""
    task = asyncio.create_task(warm_up(provider, model), name=f"warm-up {model}")
    try:
        yield
    finally:
        task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            log.info("warm-up cancelled", model=model)


def _elapsed_ms(started: float) -> float:
    return round((time.perf_counter() - started) * 1000, 1)
