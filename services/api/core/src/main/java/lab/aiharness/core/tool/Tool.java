package lab.aiharness.core.tool;

import lab.aiharness.core.json.JsonObject;

/**
 * A capability the agent can use, like one NestJS service method exposed to the model.
 *
 * <p>Arguments arrive already checked against {@link #spec()}'s schema (the gateway validates
 * every call). A tool reports a problem the model can act on as a {@link ToolResult.Failure}, which
 * goes back to the model as the result; it throws only for bugs.
 */
public interface Tool {

    ToolSpec spec();

    ToolResult execute(JsonObject arguments);

    default String name() {
        return spec().name();
    }
}
