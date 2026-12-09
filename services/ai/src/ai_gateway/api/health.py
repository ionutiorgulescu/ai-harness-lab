"""Liveness (/health) and readiness (/ready), kept apart on purpose.

An orchestrator restarts a process that isn't live, but only stops sending traffic to one
that isn't ready. So /health never calls Ollama: Ollama being down is not a reason to
restart the gateway. /ready asks Ollama and fails with 503 while it can't be reached.
"""

from fastapi import APIRouter

import ai_gateway
from ai_gateway.api.dependencies import ProviderDep
from ai_gateway.api.schemas import HealthResponse

router = APIRouter(tags=["health"])


@router.get("/health")
async def health() -> HealthResponse:
    return HealthResponse(status="ok", version=ai_gateway.__version__)


@router.get("/ready")
async def ready(provider: ProviderDep) -> HealthResponse:
    await provider.check_ready()  # ModelUnavailableError becomes a 503 problem
    return HealthResponse(status="ok", version=ai_gateway.__version__)
