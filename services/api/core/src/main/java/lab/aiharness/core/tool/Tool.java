package lab.aiharness.core.tool;

import lab.aiharness.core.json.JsonObject;

/**
 * A capability the agent can use, like one NestJS service method exposed to the model.
 *
 * <p>Arguments arrive already checked against {@link #spec()}'s schema (the gateway validates
 * every call). A tool reports a problem the model can act on as a {@link ToolResult.Failure}, which
 * goes back to the model as the result; it throws only for bugs.
 *
 * <p>The loop calls {@link #execute(JsonObject, ToolContext)}. A read-only tool implements the
 * one-argument form; a tool with side effects overrides the two-argument one and uses the
 * context's idempotency key, since a call can run again after a crash.
 */
public interface Tool {

    ToolSpec spec();

    ToolResult execute(JsonObject arguments);

    /** For one call of a run; by default the context is not needed. */
    default ToolResult execute(JsonObject arguments, ToolContext context) {
        return execute(arguments);
    }

    default String name() {
        return spec().name();
    }
}
