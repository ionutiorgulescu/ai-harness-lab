"""Liveness (/health) and readiness (/ready), kept apart on purpose.

An orchestrator restarts a process that isn't live, but only stops sending traffic to one
that isn't ready. So /health never calls Ollama: Ollama being down is not a reason to
restart the gateway. /ready asks Ollama and fails with 503 while it can't be reached.
"""

from typing import Literal

from fastapi import APIRouter
from pydantic import BaseModel

import ai_gateway
from ai_gateway.api.dependencies import ProviderDep

router = APIRouter(tags=["health"])


class HealthResponse(BaseModel):
    status: Literal["ok"]
    version: str


@router.get("/health")
async def health() -> HealthResponse:
    return HealthResponse(status="ok", version=ai_gateway.__version__)


@router.get("/ready")
async def ready(provider: ProviderDep) -> HealthResponse:
    await provider.check_ready()  # ModelUnavailableError becomes a 503 problem
    return HealthResponse(status="ok", version=ai_gateway.__version__)
