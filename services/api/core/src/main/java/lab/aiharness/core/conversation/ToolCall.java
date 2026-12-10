package lab.aiharness.core.conversation;

import static java.util.Objects.requireNonNull;

import lab.aiharness.core.json.JsonObject;

/**
 * A tool call the model proposed, already checked by the gateway against the tool's schema.
 * Proposed, not approved: the loop's policy decides whether it runs.
 *
 * @param id unique within the reply; the tool result refers to it
 * @param name the tool to call
 * @param arguments arguments matching the tool's parameter schema
 */
public record ToolCall(String id, String name, JsonObject arguments) {

    public ToolCall {
        if (id.isBlank()) {
            throw new IllegalArgumentException("A tool call needs an id");
        }
        requireNonNull(name, "name");
        requireNonNull(arguments, "arguments");
    }
}
