package lab.aiharness.core.loop;

import java.util.List;

/**
 * What {@link AgentLoop#advance} will do next with a run: call the model for a new step, or run
 * the next tool call of the step in progress. Worked out from the state alone, so a worker can
 * announce a piece (and a UI show it) before doing it. Like a TypeScript discriminated union:
 * {@code {kind: 'model', step} | {kind: 'tool', step, callId, tool}}.
 */
public sealed interface NextPiece {

    /** The step this piece belongs to, from 1. */
    int step();

    /** A model call that starts step {@code step}. (It may end the run on a limit instead.) */
    record ModelCall(int step) implements NextPiece {}

    /** The tool call {@code callId} that step {@code step}'s reply asked for. */
    record ToolCall(int step, String callId, String tool) implements NextPiece {}

    /**
     * The piece {@code state} is waiting for.
     *
     * @throws IllegalStateException if the run has already finished
     */
    static NextPiece of(RunState state) {
        if (state.finished()) {
            throw new IllegalStateException("The run has already finished");
        }
        Step current = state.current();
        if (current == null) {
            return new ModelCall(state.steps().size() + 1);
        }
        var call = current.reply().toolCalls().get(nextCallIndex(current));
        return new ToolCall(current.number(), call.id(), call.name());
    }

    /**
     * Which of the step's valid tool calls runs next. Invalid calls are answered as soon as the
     * reply arrives, so their executions come first and don't count.
     */
    static int nextCallIndex(Step step) {
        List<ToolExecution> done = step.toolExecutions();
        return done.size() - step.reply().invalidToolCalls().size();
    }
}
