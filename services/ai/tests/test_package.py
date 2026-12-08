import tomllib
from pathlib import Path

import ai_gateway

PYPROJECT = Path(__file__).parents[1] / "pyproject.toml"


def test_version_matches_pyproject() -> None:
    with PYPROJECT.open("rb") as file:
        declared = tomllib.load(file)["project"]["version"]

    assert ai_gateway.__version__ == declared
