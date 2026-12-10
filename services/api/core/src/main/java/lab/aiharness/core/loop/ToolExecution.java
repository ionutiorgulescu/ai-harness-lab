package lab.aiharness.core.loop;

import static java.util.Objects.requireNonNull;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * One tool call the loop handled, and what the model was told about it.
 *
 * @param observation the text sent back to the model as the tool's result
 * @param crash for {@link Status#CRASHED}: the exception, for our logs only (never sent to the
 *     model)
 */
public record ToolExecution(
        String callId,
        String toolName,
        Status status,
        String observation,
        Duration elapsed,
        @Nullable String crash) {

    public ToolExecution {
        requireNonNull(callId, "callId");
        requireNonNull(toolName, "toolName");
        requireNonNull(status, "status");
        requireNonNull(observation, "observation");
        requireNonNull(elapsed, "elapsed");
    }

    public enum Status {
        /** The tool ran and returned a value. */
        SUCCEEDED,
        /** The tool ran and reported a problem the model can act on. */
        FAILED,
        /** The gateway could not make the arguments valid; the tool did not run. */
        INVALID_ARGUMENTS,
        /** The model called a tool that is not in the toolbox; nothing ran. */
        UNKNOWN_TOOL,
        /** The tool threw: a bug. The model is told only that it failed. */
        CRASHED
    }
}
