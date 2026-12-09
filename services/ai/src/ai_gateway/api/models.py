"""GET /v1/models: the models installed in Ollama."""

from fastapi import APIRouter

from ai_gateway.api.dependencies import ProviderDep
from ai_gateway.api.schemas import InstalledModel, ModelList

router = APIRouter(prefix="/v1", tags=["models"])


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
