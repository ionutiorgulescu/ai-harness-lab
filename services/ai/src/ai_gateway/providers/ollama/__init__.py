"""ModelProvider for a local Ollama server (https://docs.ollama.com/api)."""

from ai_gateway.providers.ollama.options import LoadOptions
from ai_gateway.providers.ollama.provider import OllamaProvider, create_ollama_client

__all__ = ["LoadOptions", "OllamaProvider", "create_ollama_client"]
