"""Helpers that test modules import. (conftest.py is for pytest to load, not to import.)"""

import json
from collections.abc import Callable
from typing import Any

type LogLines = Callable[[], list[dict[str, Any]]]
"""Returns every log entry written so far, parsed from JSON."""


def parse_json_lines(text: str) -> list[dict[str, Any]]:
    return [json.loads(line) for line in text.splitlines()]
