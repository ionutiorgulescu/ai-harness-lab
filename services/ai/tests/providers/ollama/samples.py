"""Responses recorded from Ollama 0.40.2 with qwen3:8b (trimmed where noted)."""

TOOL_CALL_REPLY = (
    b'{"model":"qwen3:8b","created_at":"2026-12-08T09:32:18.658327Z","message":{"role":'
    b'"assistant","content":"","tool_calls":[{"id":"call_fbny3093","function":{"index":0,'
    b'"name":"get_quote","arguments":{"symbol":"KO"}}}]},"done":true,"done_reason":"stop",'
    b'"total_duration":3393991459,"load_duration":2562753667,"prompt_eval_count":139,'
    b'"prompt_eval_cached_count":0,"prompt_eval_duration":371020000,"eval_count":20,'
    b'"eval_duration":451559000}'
)

CUT_OFF_REPLY = (
    b'{"model":"qwen3:8b","created_at":"2026-12-08T09:32:18.872004Z","message":{"role":'
    b'"assistant","content":"1, 2,"},"done":true,"done_reason":"length",'
    b'"total_duration":201415458,"load_duration":4184708,"prompt_eval_count":21,'
    b'"prompt_eval_cached_count":1,"prompt_eval_duration":95656000,"eval_count":5,'
    b'"eval_duration":98139000}'
)

MODEL_LIST = (  # one model of three
    b'{"models":[{"name":"qwen3:8b","model":"qwen3:8b","size":5225388164,'
    b'"details":{"format":"gguf","family":"qwen3","quantization_level":"Q4_K_M"},'
    b'"capabilities":["completion","tools","thinking"]}]}'
)

MODEL_NOT_FOUND = b'{"error":"model \'nope:1b\' not found"}'
