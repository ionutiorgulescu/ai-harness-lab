"""Runtime configuration, validated once at start-up.

Same rules as every service in this repository:

- The environment is the only source of configuration (12-factor). Loading the `.env`
  file is the launcher's job (`uv run --env-file ../../.env ...`), so this module reads
  `os.environ` and nothing else.
- Validation fails fast and reports every problem at once, by variable name.
- Error messages never contain the offending values, so a secret can't leak into logs.
- The result is immutable.
"""

import logging
from typing import Annotated, Literal, Self

from pydantic import Field, FilePath, HttpUrl, ValidationError, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

Port = Annotated[int, Field(ge=1, le=65_535)]

# The log levels used across the whole repository (pino names), mapped to Python's.
LogLevel = Literal["fatal", "error", "warn", "info", "debug", "trace"]
_PYTHON_LOG_LEVELS: dict[LogLevel, int] = {
    "fatal": logging.CRITICAL,
    "error": logging.ERROR,
    "warn": logging.WARNING,
    "info": logging.INFO,
    "debug": logging.DEBUG,
    "trace": logging.DEBUG,  # Python has no finer level than DEBUG
}


# auto: readable in a terminal, JSON otherwise. Containers set it explicitly, because
# `docker run -t` makes a terminal and would silently switch logs to plain text.
LogFormat = Literal["auto", "json", "console"]


class Settings(BaseSettings):
    """Each field is read from the environment variable of the same name, in capitals."""

    model_config = SettingsConfigDict(
        frozen=True,  # immutable after start-up
        extra="ignore",  # the shared .env also holds other services' variables
    )

    log_level: LogLevel = "info"
    log_format: LogFormat = "auto"

    ai_gateway_host: str = Field(default="127.0.0.1", min_length=1)
    ai_gateway_port: Port = 8100

    # ollama: the real models. fake: replies played from AI_FAKE_SCRIPT, for other services'
    # end-to-end tests (see providers/fake_script.py).
    ai_provider: Literal["ollama", "fake"] = "ollama"
    ai_fake_script: FilePath | None = None

    ollama_base_url: HttpUrl = HttpUrl("http://127.0.0.1:11434")
    ollama_model: str = Field(default="qwen3:8b", min_length=1)
    # Generous: the 27B eval model can take minutes on its first call (ADR 0007).
    ollama_timeout_seconds: float = Field(default=300, gt=0)
    # Tokens the model sees at once: prompt plus reply. Sent with every call, so the gateway,
    # not the Ollama server's default, decides it; the same variable name as Ollama's own.
    ollama_context_length: int = Field(default=16_384, ge=2_048, le=131_072)
    # How long Ollama keeps a model in memory after a call: -1 forever, 0 unload at once.
    # Sent with every call; Ollama's own default (5 minutes) applies to calls without it.
    ollama_keep_alive_seconds: int = Field(default=1_800, ge=-1)
    # Load the default model in the background at start-up, so the first call isn't slow.
    ollama_warm_up: bool = True

    @model_validator(mode="after")
    def _fake_needs_a_script(self) -> Self:
        if self.ai_provider == "fake" and self.ai_fake_script is None:
            raise ValueError("AI_FAKE_SCRIPT is required when AI_PROVIDER is fake")
        return self

    @property
    def python_log_level(self) -> int:
        return _PYTHON_LOG_LEVELS[self.log_level]

    @property
    def log_as_json(self) -> bool | None:
        """True or False when set explicitly; None lets the logger decide ("auto")."""
        return {"auto": None, "json": True, "console": False}[self.log_format]


class ConfigError(Exception):
    """Invalid configuration. The message names variables, never their values."""

    def __init__(self, problems: list[str]) -> None:
        self.problems = problems
        lines = "\n".join(f"  - {problem}" for problem in problems)
        super().__init__(f"Invalid configuration:\n{lines}")


def load_settings() -> Settings:
    """Read and validate the environment. Raises ConfigError listing every problem."""
    try:
        return Settings()
    except ValidationError as error:
        # include_input=False drops the offending values from the details.
        problems = [
            f"{'.'.join(str(part) for part in detail['loc']).upper()}: {detail['msg']}"
            for detail in error.errors(include_input=False, include_url=False)
        ]
        raise ConfigError(problems) from None  # `from None`: don't chain the raw error
