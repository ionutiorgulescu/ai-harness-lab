package lab.aiharness.core.conversation;

import static java.util.Objects.requireNonNull;

/** The result of one tool call, as text (usually JSON), answering the call with that id. */
public record ToolMessage(String toolCallId, String content) implements Message {

    public ToolMessage {
        if (toolCallId.isBlank()) {
            throw new IllegalArgumentException("A tool message needs the id of the call it answers");
        }
        requireNonNull(content, "content");
    }
}
