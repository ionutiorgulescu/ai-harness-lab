package lab.aiharness.core.conversation;

import static java.util.Objects.requireNonNull;

/** Instructions for the model: the agent's system prompt. */
public record SystemMessage(String content) implements Message {

    public SystemMessage {
        requireNonNull(content, "content");
    }
}
