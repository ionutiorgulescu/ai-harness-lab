"""A scripted ModelProvider: deterministic replies without a model.

Used by the gateway's own tests, and later by the Java service's integration tests, which
need a gateway that answers predictably.
"""

from collections import deque
from collections.abc import Iterable, Sequence

from ai_gateway.providers.base import (
    ModelCall,
    ModelInfo,
    ModelReply,
    ProposedToolCall,
    Timings,
    Usage,
)


class FakeProvider:
    """Answers each chat call with the next scripted item, in order.

    A scripted exception is raised instead of returned, to simulate failures. Every call is
    recorded in `calls`, so tests can check what was sent.
    """

    def __init__(
        self,
        script: Iterable[ModelReply | Exception] = (),
        models: Sequence[ModelInfo] = (),
        ready_error: Exception | None = None,
        context_window: int = 16_384,
    ) -> None:
        self._script = deque(script)
        self.models = list(models)  # what list_models returns; tests may change it
        self.ready_error = ready_error  # raised by check_ready, to simulate a model server down
        self.calls: list[ModelCall] = []
        self.window = context_window  # what context_window returns; tests may change it
        self.count_error: Exception | None = None  # raised by count_tokens when set
        self.warmed: list[str] = []  # models warm_up was called for
        self.warm_error: Exception | None = None  # raised by warm_up when set

    def will_reply(self, *items: ModelReply | Exception) -> None:
        """Add replies (or errors to raise) to the end of the script."""
        self._script.extend(items)

    async def chat(self, call: ModelCall) -> ModelReply:
        self.calls.append(call)
        if not self._script:
            raise LookupError(f"FakeProvider has no scripted reply left (call {len(self.calls)})")
        item = self._script.popleft()
        if isinstance(item, Exception):
            raise item
        return item

    async def list_models(self) -> list[ModelInfo]:
        return list(self.models)

    async def warm_up(self, model: str) -> None:
        self.warmed.append(model)
        if self.warm_error is not None:
            raise self.warm_error

    def context_window(self, model: str) -> int:
        return self.window

    async def count_tokens(self, call: ModelCall) -> int:
        """Deterministic stand-in: one token per whitespace-separated word."""
        if self.count_error is not None:
            raise self.count_error
        return sum(len(message.content.split()) for message in call.messages)

    async def check_ready(self) -> None:
        if self.ready_error is not None:
            raise self.ready_error


def scripted_reply(
    content: str = "",
    tool_calls: Iterable[tuple[str, object]] = (),
    *,
    model: str = "fake-model",
) -> ModelReply:
    """Build a reply with neutral defaults. Tool calls are (name, arguments) pairs."""
    return ModelReply(
        model=model,
        content=content,
        thinking=None,
        tool_calls=tuple(
            ProposedToolCall(id=f"call_{index}", name=name, arguments=arguments)
            for index, (name, arguments) in enumerate(tool_calls)
        ),
        stopped_by="end",
        usage=Usage(prompt_tokens=0, completion_tokens=0),
        timings=Timings(total_ms=0, load_ms=0, prompt_ms=0, generation_ms=0),
    )
