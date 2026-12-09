"""What routes can ask FastAPI to inject (FastAPI's equivalent of NestJS providers).

A route declares a parameter typed `ProviderDep`; FastAPI calls `get_provider` for each
request and passes the result. Tests swap the real provider for a fake with
`app.dependency_overrides[get_provider] = lambda: fake`, like NestJS's `overrideProvider`.
"""

from typing import Annotated

from fastapi import Depends, Request

from ai_gateway.config import Settings
from ai_gateway.providers.base import ModelProvider


def get_settings(request: Request) -> Settings:
    settings: Settings = request.app.state.settings
    return settings


def get_provider(request: Request) -> ModelProvider:
    """The provider created at start-up (see app.py), shared by every request."""
    provider: ModelProvider = request.app.state.provider
    return provider


SettingsDep = Annotated[Settings, Depends(get_settings)]
ProviderDep = Annotated[ModelProvider, Depends(get_provider)]
