package lab.aiharness.app.runs;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lab.aiharness.app.runs.RunStore.NewEvent;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.loop.NextPiece;
import lab.aiharness.core.loop.PendingApproval;
import lab.aiharness.core.loop.RunResult.Answered;
import lab.aiharness.core.loop.RunResult.Stopped;
import lab.aiharness.core.loop.RunState;
import lab.aiharness.core.loop.Step;
import lab.aiharness.core.loop.ToolExecution;

/**
 * The events one piece of work produced, read from the run's state before and after it. Figures
 * only (step, tokens, times, statuses): what the model and the tools said stays in the state, so
 * the event stream can be shown or logged without carrying the run's content.
 */
final class RunEvents {

    private RunEvents() {}

    static NewEvent created(String promptId, int tools) {
        return new NewEvent(
                "run.created",
                JsonObject.builder()
                        .put("promptId", promptId)
                        .put("tools", tools)
                        .build());
    }

    /**
     * The piece a worker is about to do: a model call ({@code model.started}) or a tool call
     * ({@code tool.started}). {@code worker} says which process ({@code <pid>-<random>}), and an
     * {@code attempt} above 1 that an earlier try died or failed.
     */
    static NewEvent started(NextPiece piece, String worker, int attempt) {
        return switch (piece) {
            case NextPiece.ModelCall model ->
                new NewEvent(
                        "model.started",
                        JsonObject.builder()
                                .put("step", model.step())
                                .put("worker", worker)
                                .put("attempt", attempt)
                                .build());
            case NextPiece.ToolCall tool ->
                new NewEvent(
                        "tool.started",
                        JsonObject.builder()
                                .put("step", tool.step())
                                .put("callId", tool.callId())
                                .put("tool", tool.tool())
                                .put("worker", worker)
                                .put("attempt", attempt)
                                .build());
        };
    }

    /** What changed from {@code before} to {@code after}, in order. */
    static List<NewEvent> between(RunState before, RunState after, Duration took) {
        List<NewEvent> events = new ArrayList<>();
        List<Step> stepsAfter = stepsOf(after);
        if (stepsAfter.size() > stepsOf(before).size()) {
            Step step = stepsAfter.getLast(); // a piece makes at most one model call
            ModelReply reply = step.reply();
            events.add(new NewEvent(
                    "model.replied",
                    JsonObject.builder()
                            .put("step", step.number())
                            .put("model", reply.model())
                            .put("finishReason", reply.finishReason().name())
                            .put(
                                    "toolCalls",
                                    reply.toolCalls().size()
                                            + reply.invalidToolCalls().size())
                            .put("promptTokens", reply.usage().promptTokens())
                            .put("completionTokens", reply.usage().completionTokens())
                            .put("ms", took.toMillis())
                            .build()));
        }
        List<ToolExecution> executionsBefore = executionsOf(before);
        List<ToolExecution> executionsAfter = executionsOf(after);
        for (ToolExecution execution : executionsAfter.subList(executionsBefore.size(), executionsAfter.size())) {
            var toolFinished = JsonObject.builder()
                    .put("step", stepsAfter.size())
                    .put("callId", execution.callId())
                    .put("tool", execution.toolName())
                    .put("status", execution.status().name())
                    .put("ms", execution.elapsed().toMillis());
            String rule = execution.rule();
            if (rule != null) {
                toolFinished.put("rule", rule); // the audit: which guardrail refused the call
            }
            events.add(new NewEvent("tool.finished", toolFinished.build()));
        }
        PendingApproval approval = after.approval();
        if (after.awaitingApproval() && approval != null) {
            events.add(new NewEvent(
                    "approval.requested",
                    JsonObject.builder()
                            .put("step", after.steps().size() + 1)
                            .put("callId", approval.callId())
                            .put("tool", approval.tool())
                            .put("rule", approval.rule())
                            .build()));
        }
        if (after.finished()) {
            var finished = JsonObject.builder()
                    .put("status", status(after).value())
                    .put("steps", stepsAfter.size())
                    .put("tokens", after.usage().totalTokens())
                    .put("activeMs", after.activeTime().toMillis());
            if (after.outcome() instanceof Stopped stopped) {
                finished.put("reason", stopped.reason().name());
            }
            events.add(new NewEvent("run.finished", finished.build()));
        }
        return events;
    }

    /** A person decided on the call the run waited for. Their note stays in the state. */
    static NewEvent decided(PendingApproval decided) {
        PendingApproval.Verdict verdict = decided.verdict();
        if (verdict == null) {
            throw new IllegalArgumentException("Not decided yet");
        }
        return new NewEvent(
                "approval.decided",
                JsonObject.builder()
                        .put("callId", decided.callId())
                        .put("tool", decided.tool())
                        .put("decision", verdict == PendingApproval.Verdict.APPROVED ? "approve" : "deny")
                        .build());
    }

    static NewEvent cancelled() {
        return new NewEvent("run.cancelled", JsonObject.builder().build());
    }

    /** The run's next piece failed every try (the details of each are in the log). */
    static NewEvent gaveUp(int attempts) {
        return new NewEvent(
                "run.failed",
                JsonObject.builder()
                        .put("reason", "the next piece failed every try")
                        .put("attempts", attempts)
                        .build());
    }

    /** The status a state means: running until it has an outcome. */
    static RunStatus status(RunState state) {
        return switch (state.outcome()) {
            case null -> state.awaitingApproval() ? RunStatus.AWAITING_APPROVAL : RunStatus.RUNNING;
            case Answered ignored -> RunStatus.ANSWERED;
            case Stopped ignored -> RunStatus.STOPPED;
        };
    }

    /** Finished steps, then the one in progress. */
    static List<Step> stepsOf(RunState state) {
        List<Step> steps = new ArrayList<>(state.steps());
        if (state.current() != null) {
            steps.add(state.current());
        }
        return steps;
    }

    private static List<ToolExecution> executionsOf(RunState state) {
        return stepsOf(state).stream()
                .flatMap(step -> step.toolExecutions().stream())
                .toList();
    }
}
