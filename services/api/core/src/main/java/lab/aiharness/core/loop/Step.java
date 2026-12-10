package lab.aiharness.core.loop;

import static java.util.Objects.requireNonNull;

import java.util.List;
import lab.aiharness.core.gateway.ModelReply;

/** One model call and the tool calls it led to: the run's trace, for logs, storage and evals. */
public record Step(int number, ModelReply reply, List<ToolExecution> toolExecutions) {

    public Step {
        requireNonNull(reply, "reply");
        toolExecutions = List.copyOf(toolExecutions);
    }
}
