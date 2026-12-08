"""Model gateway for the AI harness.

A stateless HTTP service between the Java control plane and Ollama. It sends chats to
the model and validates the tool calls the model proposes. It never executes a tool
or authorizes an action: that is the Java service's job (docs/adr/0008-service-split.md).
"""
