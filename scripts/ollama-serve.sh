#!/usr/bin/env sh
# Starts Ollama with memory-saving settings for a 24 GB Apple Silicon machine.
# See docs/notes/local-models.md for the reasoning behind each value.
#
#   pnpm ollama:serve
#
# Any variable already set in the environment wins over these defaults.
set -eu

# One model in memory at a time: a 27-30B model leaves no room for a second one.
export OLLAMA_MAX_LOADED_MODELS="${OLLAMA_MAX_LOADED_MODELS:-1}"
# One request at a time per model: parallel slots multiply the context memory.
export OLLAMA_NUM_PARALLEL="${OLLAMA_NUM_PARALLEL:-1}"
# Flash attention is required for a quantized KV cache.
export OLLAMA_FLASH_ATTENTION="${OLLAMA_FLASH_ATTENTION:-1}"
# 8-bit KV cache: roughly halves context memory with negligible quality loss.
export OLLAMA_KV_CACHE_TYPE="${OLLAMA_KV_CACHE_TYPE:-q8_0}"
# Default context window. Agent runs compact their context (block 3.2), so 16K is enough.
# The AI gateway sends the same value (its OLLAMA_CONTEXT_LENGTH) with every call; keep
# them equal, or Ollama reloads the model to switch sizes.
export OLLAMA_CONTEXT_LENGTH="${OLLAMA_CONTEXT_LENGTH:-16384}"

exec ollama serve
