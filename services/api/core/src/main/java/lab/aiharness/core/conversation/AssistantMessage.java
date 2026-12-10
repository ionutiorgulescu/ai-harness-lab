package lab.aiharness.core.conversation;

import static java.util.Objects.requireNonNull;

import java.util.List;

/**
 * An earlier model reply, sent back as history: its text and the tool calls it made, so the
 * model can match each tool result to its call.
 */
public record AssistantMessage(String content, List<ToolCall> toolCalls) implements Message {

    public AssistantMessage {
        requireNonNull(content, "content");
        toolCalls = List.copyOf(toolCalls);
    }

    public static AssistantMessage text(String content) {
        return new AssistantMessage(content, List.of());
    }
}
