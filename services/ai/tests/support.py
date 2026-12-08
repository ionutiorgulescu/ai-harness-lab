"""Helpers that test modules import. (conftest.py is for pytest to load, not to import.)"""

import json
from collections.abc import Callable

type LogLines = Callable[[], list[dict[str, object]]]
"""Returns every log entry written so far, parsed from JSON."""


def parse_json_lines(text: str) -> list[dict[str, object]]:
    return [json.loads(line) for line in text.splitlines()]
