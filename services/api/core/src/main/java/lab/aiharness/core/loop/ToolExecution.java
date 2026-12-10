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
 * @param rule for {@link Status#DENIED}: the policy rule that refused the call, for the audit
 */
public record ToolExecution(
        String callId,
        String toolName,
        Status status,
        String observation,
        Duration elapsed,
        @Nullable String crash,
        @Nullable String rule) {

    public ToolExecution {
        requireNonNull(callId, "callId");
        requireNonNull(toolName, "toolName");
        requireNonNull(status, "status");
        requireNonNull(observation, "observation");
        requireNonNull(elapsed, "elapsed");
        if ((rule != null) != (status == Status.DENIED)) {
            throw new IllegalArgumentException("A denied call names its rule, and only a denied call does");
        }
    }

    /** A call the policy didn't stop. */
    public ToolExecution(
            String callId,
            String toolName,
            Status status,
            String observation,
            Duration elapsed,
            @Nullable String crash) {
        this(callId, toolName, status, observation, elapsed, crash, null);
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
        CRASHED,
        /** The policy refused the call; it did not run. The model is told why. */
        DENIED;

        /** The tool ran (whatever came of it); false when something stopped it first. */
        public boolean ran() {
            return this == SUCCEEDED || this == FAILED || this == CRASHED;
        }
    }
}
