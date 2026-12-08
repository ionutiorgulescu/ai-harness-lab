"""Entrypoint: `python -m ai_gateway`.

Validates configuration before anything else, so a misconfigured gateway exits with a
clear message and a non-zero code instead of starting half-working.
"""

import sys

import uvicorn

from ai_gateway.app import create_app
from ai_gateway.config import ConfigError, load_settings
from ai_gateway.log import configure_logging


def main() -> int:
    try:
        settings = load_settings()
    except ConfigError as error:
        print(error, file=sys.stderr)  # noqa: T201 - logging isn't configured yet
        return 1

    configure_logging(settings.python_log_level, json=settings.log_as_json)
    uvicorn.run(
        create_app(settings),
        host=settings.ai_gateway_host,
        port=settings.ai_gateway_port,
        log_config=None,  # keep the logging configured above
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
