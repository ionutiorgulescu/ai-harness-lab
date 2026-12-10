package lab.aiharness.core.conversation;

import static java.util.Objects.requireNonNull;

/** What the user asked. */
public record UserMessage(String content) implements Message {

    public UserMessage {
        requireNonNull(content, "content");
    }
}
