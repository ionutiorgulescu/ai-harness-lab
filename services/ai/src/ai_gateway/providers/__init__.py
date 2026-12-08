"""Talking to models: the ModelProvider interface and its implementations.

The rest of the gateway depends on the interface only, so Ollama can be swapped for the
scripted FakeProvider in tests (or for Java's integration tests).
"""
