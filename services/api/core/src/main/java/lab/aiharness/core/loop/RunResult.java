package lab.aiharness.core.loop;

import static java.util.Objects.requireNonNull;

import java.util.List;
import lab.aiharness.core.gateway.ModelReply.Usage;

/**
 * How a run ended, and everything that happened on the way.
 *
 * @param usage tokens used by every model call in the run
 */
public record RunResult(Outcome outcome, List<Step> steps, Usage usage) {

    public RunResult {
        requireNonNull(outcome, "outcome");
        steps = List.copyOf(steps);
        requireNonNull(usage, "usage");
    }

    /** Either an answer or a stop: the caller must handle both. */
    public sealed interface Outcome {}

    /** The model gave its final answer. */
    public record Answered(String answer) implements Outcome {
        public Answered {
            requireNonNull(answer, "answer");
        }
    }

    /** The run ended without an answer. */
    public record Stopped(StopReason reason, String detail) implements Outcome {
        public Stopped {
            requireNonNull(reason, "reason");
            requireNonNull(detail, "detail");
        }
    }
}
