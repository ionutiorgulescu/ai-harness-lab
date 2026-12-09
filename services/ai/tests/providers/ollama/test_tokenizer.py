import pytest

from ai_gateway.chat.messages import UserMessage
from ai_gateway.providers.base import ModelCall, TokenCountingUnsupportedError
from ai_gateway.providers.ollama.tokenizer import PromptTokenCounter

from .samples import tiny_tokenizer


def user_says(text: str) -> ModelCall:
    return ModelCall(model="tiny", messages=[UserMessage(role="user", content=text)])


def test_counts_the_rendered_prompt() -> None:
    counter = PromptTokenCounter(tiny_tokenizer())
    empty = counter.count(user_says(""))

    # "hello": "hel" is one merged token, then "l" and "o".
    assert counter.count(user_says("hello")) - empty == 3


def test_special_tokens_count_as_one_token() -> None:
    counter = PromptTokenCounter(tiny_tokenizer())

    # 2 <|im_start|>, 1 <|im_end|> (the reply turn is left open), <think> and </think>.
    prompt_specials = 5
    plain_chars = len("user\n /no_think\nassistant\n\n\n\n\n")
    assert counter.count(user_says("")) == prompt_specials + plain_chars


def test_an_unknown_chat_template_is_unsupported() -> None:
    with pytest.raises(TokenCountingUnsupportedError, match="chat template"):
        PromptTokenCounter(tiny_tokenizer(template="{{ .Prompt }}"))


@pytest.mark.parametrize(("kind", "pre"), [("llama", "qwen2"), ("gpt2", "llama3")])
def test_an_unknown_tokenizer_is_unsupported(kind: str, pre: str) -> None:
    with pytest.raises(TokenCountingUnsupportedError, match="tokenizer"):
        PromptTokenCounter(tiny_tokenizer(kind=kind, pre_tokenizer=pre))
