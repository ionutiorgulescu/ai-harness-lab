"""GET /v1/models: the models installed in Ollama."""

from fastapi import APIRouter
from pydantic import BaseModel, Field

from ai_gateway.api.dependencies import ProviderDep

router = APIRouter(prefix="/v1", tags=["models"])


class InstalledModel(BaseModel):
    name: str
    size_bytes: int
    quantization: str | None = Field(default=None, exclude_if=lambda value: value is None)
    capabilities: tuple[str, ...]


class ModelList(BaseModel):
    models: list[InstalledModel]


@router.get("/models")
async def list_models(provider: ProviderDep) -> ModelList:
    return ModelList(
        models=[
            InstalledModel(
                name=model.name,
                size_bytes=model.size_bytes,
                quantization=model.quantization,
                capabilities=model.capabilities,
            )
            for model in await provider.list_models()
        ]
    )
