package lab.aiharness.core.tool;

import static java.util.Objects.requireNonNull;

import lab.aiharness.core.json.Json;

/** What a tool returns: a value, or a problem the model should know about. */
public sealed interface ToolResult {

    /** The model sees this text as the tool's answer. */
    String observation();

    static ToolResult success(Json value) {
        return new Success(value);
    }

    static ToolResult failure(String message) {
        return new Failure(message);
    }

    /** The tool did its job; the value goes back to the model as JSON. */
    record Success(Json value) implements ToolResult {
        public Success {
            requireNonNull(value, "value");
        }

        @Override
        public String observation() {
            return value.write();
        }
    }

    /**
     * The tool could not do its job for a reason the model can act on ("no data for ticker XYZ").
     * Fed back as the observation so the model can correct itself, like an RFC 9457 problem.
     */
    record Failure(String message) implements ToolResult {
        public Failure {
            if (message.isBlank()) {
                throw new IllegalArgumentException("A tool failure needs a message");
            }
        }

        @Override
        public String observation() {
            return "{\"error\":" + Json.of(message).write() + "}";
        }
    }
}
