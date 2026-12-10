# syntax=docker/dockerfile:1

# The sandbox image: Python with pandas, numpy and matplotlib, nothing else. The Java service
# runs the agent's code in it, one container per call, locked down (ADR 0014):
#   docker build -t sandbox services/sandbox
#
# The image only provides the environment. The locks (no network, read-only filesystem,
# limits) are set by whoever starts the container, so they can't be removed from inside it.
# Base images are pinned by digest (a tag can be moved); Dependabot updates them.

FROM ghcr.io/astral-sh/uv:0.13.13@sha256:b22461f453ec935bce4a4c3f81f6a0b108868936a28d19ba268187a561bb27af AS uv

# --- build: install the locked dependencies into a virtual environment -----------------
FROM python:3.14-slim-trixie@sha256:f57c4c23b985d95deea5bc5249e2f9c8a512b4cc9d5d3fd31900cbd2f5f0a604 AS build
COPY --from=uv /uv /usr/local/bin/uv

ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    UV_PYTHON_DOWNLOADS=never \
    UV_PROJECT_ENVIRONMENT=/opt/venv
WORKDIR /build
RUN --mount=type=cache,target=/root/.cache/uv \
    --mount=type=bind,source=uv.lock,target=uv.lock \
    --mount=type=bind,source=pyproject.toml,target=pyproject.toml \
    uv sync --locked --no-dev

# --- runtime: Python and the environment, run as a user with no rights -----------------
FROM python:3.14-slim-trixie@sha256:f57c4c23b985d95deea5bc5249e2f9c8a512b4cc9d5d3fd31900cbd2f5f0a604 AS runtime

RUN groupadd --system --gid 10001 sandbox \
    && useradd --system --uid 10001 --gid sandbox --no-create-home --shell /usr/sbin/nologin sandbox

COPY --from=build /opt/venv /opt/venv

# matplotlib needs a writable config folder (it refuses a read-only one, with a warning on
# every import): /tmp, the runner's small tmpfs. Its font cache is rebuilt per call (~0.3 s).
ENV PATH="/opt/venv/bin:$PATH" \
    MPLCONFIGDIR=/tmp/matplotlib \
    MPLBACKEND=Agg \
    PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    HOME=/workspace

# Fails the build if an import is broken.
RUN python -c "import matplotlib.pyplot, pandas, numpy"

USER sandbox
# The only writable place at run time: a small tmpfs the runner mounts here.
WORKDIR /workspace

# No entrypoint of its own: the runner passes `python -I -c <code>`.
CMD ["python", "--version"]
