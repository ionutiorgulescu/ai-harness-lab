package lab.aiharness.core.gateway;

import static java.util.Objects.requireNonNull;

import java.util.List;
import lab.aiharness.core.json.Json;

/**
 * A tool call whose arguments could not be made valid. Never run; the loop sends the errors back
 * to the model so it can try again.
 *
 * @param name as the model wrote it; may not be one of the offered tools
 * @param rawArguments the arguments exactly as the model produced them
 */
public record InvalidToolCall(String id, String name, Json rawArguments, List<Issue> errors) {

    public InvalidToolCall {
        requireNonNull(id, "id");
        requireNonNull(name, "name");
        requireNonNull(rawArguments, "rawArguments");
        errors = List.copyOf(errors);
        if (errors.isEmpty()) {
            throw new IllegalArgumentException("An invalid tool call has at least one error");
        }
    }

    /**
     * One problem in the arguments.
     *
     * @param path JSON Pointer inside the arguments, e.g. {@code /symbol}; empty for the call
     */
    public record Issue(String path, String message) {
        public Issue {
            requireNonNull(path, "path");
            requireNonNull(message, "message");
        }
    }
}
