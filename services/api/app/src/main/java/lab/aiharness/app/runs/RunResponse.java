package lab.aiharness.app.runs;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lab.aiharness.app.json.JsonValues;
import lab.aiharness.app.runs.RunStore.StoredRun;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.loop.PendingApproval;
import lab.aiharness.core.loop.RunResult;
import lab.aiharness.core.loop.RunState;
import lab.aiharness.core.loop.Step;
import lab.aiharness.core.loop.ToolExecution;
import org.jspecify.annotations.Nullable;

/**
 * The HTTP response for a run (contracts/api.openapi.yaml, {@code Run}): the question, its status ({@link RunStatus}), the outcome once it has one
 * ("answered" or "stopped"), and every step so far, so a caller can see how the answer
 * was reached (which tools, which arguments, what came back). A response DTO, separate from
 * core's types, like a NestJS response class.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RunResponse(
        String id,
        String question,
        String status,
        @Nullable String outcome,
        @Nullable String answer,
        @Nullable String stopReason,
        @Nullable String detail,
        List<StepView> steps,
        UsageView usage,
        Instant createdAt,
        @Nullable ApprovalView pendingApproval,
        @Nullable Instant hiddenAt) {

    /** The tool call a paused run waits on, as the person deciding sees it. */
    public record ApprovalView(
            String callId, String tool, @Nullable Object arguments, String rule, String reason, Instant requestedAt) {

        static @Nullable ApprovalView of(RunState state) {
            PendingApproval approval = state.approval();
            if (approval == null || !approval.waiting()) {
                return null;
            }
            return new ApprovalView(
                    approval.callId(),
                    approval.tool(),
                    JsonValues.toWire(approval.arguments()),
                    approval.rule(),
                    approval.reason(),
                    approval.requestedAt());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StepView(
            int number,
            String model,
            String content,
            @Nullable String thinking,
            String finishReason,
            List<ToolCallView> toolCalls,
            UsageView usage) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ToolCallView(
            String id,
            String tool,
            @Nullable Object arguments,
            String status,
            String observation,
            long elapsedMs,
            @Nullable String rule) {}

    public record UsageView(int promptTokens, int completionTokens) {

        static UsageView of(ModelReply.Usage usage) {
            return new UsageView(usage.promptTokens(), usage.completionTokens());
        }
    }

    static RunResponse of(StoredRun run) {
        RunState state = run.state();
        List<StepView> steps =
                RunEvents.stepsOf(state).stream().map(RunResponse::step).toList();
        UsageView usage = UsageView.of(state.usage());
        String id = run.id().toString();
        String question = run.question();
        String status = run.status().value();
        Instant created = run.createdAt();
        Instant hidden = run.hiddenAt();
        return switch (state.outcome()) {
            case null ->
                new RunResponse(
                        id,
                        question,
                        status,
                        null,
                        null,
                        null,
                        null,
                        steps,
                        usage,
                        created,
                        ApprovalView.of(state),
                        hidden);
            case RunResult.Answered answered ->
                new RunResponse(
                        id,
                        question,
                        status,
                        "answered",
                        answered.answer(),
                        null,
                        null,
                        steps,
                        usage,
                        created,
                        null,
                        hidden);
            case RunResult.Stopped stopped ->
                new RunResponse(
                        id,
                        question,
                        status,
                        "stopped",
                        null,
                        stopped.reason().name(),
                        stopped.detail(),
                        steps,
                        usage,
                        created,
                        null,
                        hidden);
        };
    }

    private static StepView step(Step step) {
        ModelReply reply = step.reply();
        // The arguments are in the reply; the execution says what happened to each call.
        Map<String, Json> arguments = new HashMap<>();
        reply.toolCalls().forEach(call -> arguments.put(call.id(), call.arguments()));
        reply.invalidToolCalls().forEach(call -> arguments.put(call.id(), call.rawArguments()));
        return new StepView(
                step.number(),
                reply.model(),
                reply.content(),
                reply.thinking(),
                reply.finishReason().name(),
                step.toolExecutions().stream()
                        .map(execution -> toolCall(execution, arguments.get(execution.callId())))
                        .toList(),
                UsageView.of(reply.usage()));
    }

    private static ToolCallView toolCall(ToolExecution execution, @Nullable Json arguments) {
        return new ToolCallView(
                execution.callId(),
                execution.toolName(),
                arguments == null ? null : JsonValues.toWire(arguments),
                execution.status().name(),
                execution.observation(),
                execution.elapsed().toMillis(),
                execution.rule());
    }
}
