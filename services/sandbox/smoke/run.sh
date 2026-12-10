#!/usr/bin/env bash
# Builds the sandbox image and runs smoke/check.py in it with the locks the Java runner uses
# (ADR 0014). From the repository root: services/sandbox/smoke/run.sh
set -euo pipefail
cd "$(dirname "$0")/.."

docker build --quiet --tag sandbox:smoke . > /dev/null
docker run --rm \
  --network none \
  --read-only \
  --tmpfs /workspace:rw,size=64m,uid=10001,gid=10001,mode=0700 \
  --tmpfs /tmp:rw,size=16m,uid=10001,gid=10001,mode=0700 \
  --user 10001:10001 \
  --cap-drop ALL \
  --security-opt no-new-privileges \
  --pids-limit 64 \
  --memory 512m --memory-swap 512m \
  --cpus 1 \
  sandbox:smoke python -I -c "$(cat smoke/check.py)"
