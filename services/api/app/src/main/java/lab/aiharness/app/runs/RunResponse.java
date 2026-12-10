package lab.aiharness.app.runs;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lab.aiharness.app.json.JsonValues;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.loop.RunResult;
import lab.aiharness.core.loop.Step;
import lab.aiharness.core.loop.ToolExecution;
import org.jspecify.annotations.Nullable;

/**
 * The HTTP response for a run: the outcome plus every step, so a caller can see how the answer
 * was reached (which tools, which arguments, what came back). A response DTO, separate from
 * core's types, like a NestJS response class.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RunResponse(
        String id,
        String outcome,
        @Nullable String answer,
        @Nullable String stopReason,
        @Nullable String detail,
        List<StepView> steps,
        UsageView usage) {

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
            String id, String tool, @Nullable Object arguments, String status, String observation, long elapsedMs) {}

    public record UsageView(int promptTokens, int completionTokens) {

        static UsageView of(ModelReply.Usage usage) {
            return new UsageView(usage.promptTokens(), usage.completionTokens());
        }
    }

    static RunResponse of(RunService.CompletedRun run) {
        RunResult result = run.result();
        List<StepView> steps = result.steps().stream().map(RunResponse::step).toList();
        return switch (result.outcome()) {
            case RunResult.Answered answered ->
                new RunResponse(
                        run.id(), "answered", answered.answer(), null, null, steps, UsageView.of(result.usage()));
            case RunResult.Stopped stopped ->
                new RunResponse(
                        run.id(),
                        "stopped",
                        null,
                        stopped.reason().name(),
                        stopped.detail(),
                        steps,
                        UsageView.of(result.usage()));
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
                execution.elapsed().toMillis());
    }
}
