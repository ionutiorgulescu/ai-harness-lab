"""Liveness endpoint: answers as long as the process can serve HTTP.

It deliberately does not call Ollama. A readiness check that does is added with the
Ollama client (block 2.2), so that an orchestrator can tell "restart me" (not live) from
"don't send me traffic yet" (not ready).
"""

from typing import Literal

from fastapi import APIRouter
from pydantic import BaseModel

import ai_gateway

router = APIRouter()


class HealthResponse(BaseModel):
    status: Literal["ok"]
    version: str


@router.get("/health")
async def health() -> HealthResponse:
    return HealthResponse(status="ok", version=ai_gateway.__version__)
