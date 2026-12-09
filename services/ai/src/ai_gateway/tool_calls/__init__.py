"""Checking the tool calls a model proposes against the tools it was offered.

Valid calls (possibly after lossless repairs) go back to the caller ready for the policy
engine; invalid ones go back with their errors, so the agent loop can show the model its
mistake. Nothing here executes a tool.
"""

from ai_gateway.tool_calls.check import (
    CheckedToolCalls,
    InvalidToolCall,
    ValidationIssue,
    check_tool_calls,
)

__all__ = ["CheckedToolCalls", "InvalidToolCall", "ValidationIssue", "check_tool_calls"]
