package lab.aiharness.core.loop;

import static java.util.Objects.requireNonNull;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import lab.aiharness.core.conversation.Message;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.loop.RunResult.Outcome;
import org.jspecify.annotations.Nullable;

/**
 * Everything a run has done so far, as a value: what {@link AgentLoop#advance} reads and returns.
 * Saved after every piece of work, it lets a run stop at any point (a crash, a restart, a wait for
 * approval) and carry on from there. Like a BullMQ job's data: all that's needed to resume.
 *
 * <p>The run's request (prompt, question, tools) is not part of it: the caller keeps that and
 * passes it to every call. The prompt and question are already in {@link #messages}.
 *
 * @param messages the conversation so far, as the model will see it next
 * @param steps the finished steps
 * @param current the step whose tool calls are still running: the model's reply, and the results
 *     of the calls run so far. Its remaining calls are the reply's next ones, in order.
 * @param callCounts how often each tool was called with each set of arguments, to catch a model
 *     going in circles
 * @param usage tokens used so far
 * @param activeTime time spent working on the run. Time stopped between pieces (the service down,
 *     a wait for approval) doesn't count toward the time limit.
 * @param outcome how the run ended; null while it goes on
 * @param approval the call of the current step that the policy sent to a person, and their
 *     decision once made; null when no call waits for one
 */
public record RunState(
        List<Message> messages,
        List<Step> steps,
        @Nullable Step current,
        Map<String, Integer> callCounts,
        Usage usage,
        Duration activeTime,
        @Nullable Outcome outcome,
        @Nullable PendingApproval approval) {

    public RunState {
        messages = List.copyOf(messages);
        steps = List.copyOf(steps);
        callCounts = Map.copyOf(callCounts);
        requireNonNull(usage, "usage");
        requireNonNull(activeTime, "activeTime");
        if (current != null) {
            int calls = current.reply().invalidToolCalls().size()
                    + current.reply().toolCalls().size();
            if (current.toolExecutions().size() >= calls) {
                throw new IllegalArgumentException("Step " + current.number() + " has no tool call left to run");
            }
        }
        if (outcome != null && current != null) {
            throw new IllegalArgumentException("A finished run has no step in progress");
        }
        if (approval != null && current == null) {
            throw new IllegalArgumentException("An approval is for a call of the step in progress");
        }
    }

    /** A state with no call waiting for a person. */
    public RunState(
            List<Message> messages,
            List<Step> steps,
            @Nullable Step current,
            Map<String, Integer> callCounts,
            Usage usage,
            Duration activeTime,
            @Nullable Outcome outcome) {
        this(messages, steps, current, callCounts, usage, activeTime, outcome, null);
    }

    /** The run is paused: a call waits for a person to approve or deny it. */
    public boolean awaitingApproval() {
        return approval != null && approval.waiting();
    }

    public boolean finished() {
        return outcome != null;
    }

    /**
     * The run's result, once it has finished.
     *
     * @throws IllegalStateException if it hasn't
     */
    public RunResult result() {
        if (outcome == null) {
            throw new IllegalStateException("The run has not finished");
        }
        return new RunResult(outcome, steps, usage);
    }
}
