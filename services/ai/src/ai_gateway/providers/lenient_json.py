"""Reading JSON a model wrote by hand, with lossless repairs only.

Small models write tool calls as JSON text, and code inside a JSON string is where they slip:
Python's `\\'` is not a JSON escape, and a line break should be written `\\n`. A strict parser
rejects the whole call over one character. Two repairs keep every character the model wrote:

- a raw line break or tab inside a string is read as that character;
- an escape JSON doesn't have (`\\'`, `\\d`, ...) is read as a backslash followed by that
  character, which is what it means in the code the model was writing.

Anything else is still an error, for the model to fix.
"""

import json
import re

# One escape: a valid JSON one (\uXXXX, \", \\, \/, \b, \f, \n, \r, \t) or any other character.
_ESCAPE = re.compile(r"\\(u[0-9a-fA-F]{4}|[\"\\/bfnrt]|.|$)", re.DOTALL)
_WHITESPACE = re.compile(r"\s*")

_STRICT = json.JSONDecoder()
_CONTROL_CHARACTERS_ALLOWED = json.JSONDecoder(strict=False)


def loads_all(text: str) -> tuple[list[object], list[str]]:
    """Every JSON value in `text`, in order (separated by whitespace), and a description of
    each repair that was needed. Raises json.JSONDecodeError if the text can't be read."""
    try:
        return _decode_all(text, _STRICT), []
    except json.JSONDecodeError:
        pass
    try:
        values = _decode_all(text, _CONTROL_CHARACTERS_ALLOWED)
        return values, ["raw line breaks or tabs inside a string read as written"]
    except json.JSONDecodeError:
        pass
    fixed, count = _keep_unknown_escapes(text)
    values = _decode_all(fixed, _CONTROL_CHARACTERS_ALLOWED)  # raises if still unreadable
    return values, [f"{count} escape(s) JSON doesn't have (like \\') kept as written"]


def _decode_all(text: str, decoder: json.JSONDecoder) -> list[object]:
    values: list[object] = []
    position = _WHITESPACE.match(text, 0).end()  # type: ignore[union-attr]  # \s* always matches
    while position < len(text):
        value, position = decoder.raw_decode(text, position)
        values.append(value)
        position = _WHITESPACE.match(text, position).end()  # type: ignore[union-attr]
    return values


def _keep_unknown_escapes(text: str) -> tuple[str, int]:
    """`\\'` becomes `\\\\'`: a backslash, then the quote. Valid escapes are left alone."""
    count = 0

    def fix(match: re.Match[str]) -> str:
        nonlocal count
        escaped = match.group(1)
        if escaped and (len(escaped) == 5 or escaped in '"\\/bfnrt'):
            return match.group(0)
        count += 1
        return "\\\\" + escaped

    return _ESCAPE.sub(fix, text), count
