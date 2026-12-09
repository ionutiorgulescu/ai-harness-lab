"""Settings for how the Ollama provider runs models, fixed when the provider is created."""

from dataclasses import dataclass


@dataclass(frozen=True, slots=True)
class LoadOptions:
    """How Ollama loads a model. Sent identically on every request: a different num_ctx
    reloads the model (~2 s for 8B), and a request without keep_alive resets the model's
    unload timer to Ollama's default of 5 minutes."""

    context_length: int = 16_384
    keep_alive_seconds: int = 1_800
