"""Counting prompt tokens with the model's own tokenizer, rebuilt from Ollama's data.

`/api/show` (verbose) returns the vocabulary, merge rules and pre-tokenizer name stored in
the model file, so no tokenizer has to be downloaded. Combined with the exact prompt
text (prompt.py), the count matches what Ollama reports as `prompt_eval_count`.
"""

import hashlib
from collections.abc import Callable, Sequence
from dataclasses import dataclass

from tokenizers import AddedToken, Regex, Tokenizer, decoders, models, normalizers, pre_tokenizers

from ai_gateway.providers.base import ModelCall, TokenCountingUnsupportedError
from ai_gateway.providers.ollama.prompt import QWEN3_TEMPLATE_SHA256, render_qwen3

# How text is split before byte-pair merging, by the pre-tokenizer name in the model file
# (the same patterns as llama.cpp and the models' Hugging Face tokenizers).
_PRE_TOKENIZER_PATTERNS = {
    "qwen2": (
        r"(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\r\n\p{L}\p{N}]?\p{L}+|\p{N}"
        r"| ?[^\s\p{L}\p{N}]+[\r\n]*|\s*[\r\n]+|\s+(?!\S)|\s+"
    ),
}
_RENDERERS: dict[str, Callable[[ModelCall], str]] = {QWEN3_TEMPLATE_SHA256: render_qwen3}

# GGUF token types that are matched as whole tokens wherever they appear in the prompt.
_CONTROL, _USER_DEFINED = 3, 4


@dataclass(frozen=True, slots=True)
class TokenizerData:
    """What the model file says about its tokenizer and chat template."""

    model: str  # the Ollama model name, for error messages
    kind: str  # e.g. "gpt2" (byte-level BPE)
    pre_tokenizer: str  # e.g. "qwen2"
    tokens: Sequence[str]
    token_types: Sequence[int]
    merges: Sequence[str]
    template: str


class PromptTokenCounter:
    """Counts the tokens of a ModelCall exactly as the model will see it."""

    def __init__(self, data: TokenizerData) -> None:
        self._render = _renderer(data)
        self._tokenizer = _build_tokenizer(data)

    def count(self, call: ModelCall) -> int:
        prompt = self._render(call)
        return len(self._tokenizer.encode(prompt, add_special_tokens=False).ids)


def _renderer(data: TokenizerData) -> Callable[[ModelCall], str]:
    fingerprint = hashlib.sha256(data.template.encode()).hexdigest()
    if (render := _RENDERERS.get(fingerprint)) is None:
        raise TokenCountingUnsupportedError(data.model, "its chat template is not supported")
    return render


def _build_tokenizer(data: TokenizerData) -> Tokenizer:
    pattern = _PRE_TOKENIZER_PATTERNS.get(data.pre_tokenizer)
    if data.kind != "gpt2" or pattern is None:
        raise TokenCountingUnsupportedError(
            data.model, f"its tokenizer ({data.kind}/{data.pre_tokenizer}) is not supported"
        )
    bpe = models.BPE(
        vocab={token: index for index, token in enumerate(data.tokens)},
        merges=[_merge_pair(merge) for merge in data.merges],
    )
    tokenizer = Tokenizer(bpe)
    tokenizer.normalizer = normalizers.NFC()
    tokenizer.pre_tokenizer = pre_tokenizers.Sequence(
        [
            pre_tokenizers.Split(Regex(pattern), behavior="isolated"),
            pre_tokenizers.ByteLevel(add_prefix_space=False, use_regex=False),
        ]
    )
    tokenizer.decoder = decoders.ByteLevel()
    tokenizer.add_special_tokens(
        [
            AddedToken(token, special=True, normalized=False)
            for token, kind in zip(data.tokens, data.token_types, strict=True)
            if kind in (_CONTROL, _USER_DEFINED)
        ]
    )
    return tokenizer


def _merge_pair(merge: str) -> tuple[str, str]:
    left, _, right = merge.partition(" ")
    return left, right
