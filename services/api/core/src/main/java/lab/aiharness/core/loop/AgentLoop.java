package lab.aiharness.core.loop;

import static java.util.Objects.requireNonNull;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lab.aiharness.core.conversation.Message;
import lab.aiharness.core.conversation.SystemMessage;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.conversation.ToolMessage;
import lab.aiharness.core.conversation.UserMessage;
import lab.aiharness.core.gateway.InvalidToolCall;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.core.gateway.ModelGatewayException;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.gateway.ModelRequest;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.loop.RunResult.Answered;
import lab.aiharness.core.loop.RunResult.Outcome;
import lab.aiharness.core.loop.RunResult.Stopped;
import lab.aiharness.core.loop.ToolExecution.Status;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolResult;

/**
 * The ReAct loop: the model reasons and calls tools, the loop runs them and feeds the results
 * back, until the model answers or a limit stops the run.
 *
 * <p>Problems the model can fix (invalid arguments, unknown tools, tool failures) go back to it as
 * observations, so it can correct itself. Problems it can't (model failures, limits) end the run
 * with a {@link Stopped} outcome. Nothing here throws for a run that goes wrong: the result says
 * what happened.
 *
 * <p>Plain Java with its dependencies passed in, like a NestJS service with constructor
 * injection: tests pass a scripted gateway and a fake clock.
 */
public final class AgentLoop {

    private static final String CRASH_OBSERVATION =
            ToolResult.failure("The tool failed unexpectedly").observation();

    private final ModelGateway gateway;
    private final LoopLimits limits;
    private final InstantSource clock;

    public AgentLoop(ModelGateway gateway, LoopLimits limits, InstantSource clock) {
        this.gateway = requireNonNull(gateway, "gateway");
        this.limits = requireNonNull(limits, "limits");
        this.clock = requireNonNull(clock, "clock");
    }

    public RunResult run(RunRequest request) {
        return new Run(request).execute();
    }

    /** The state of one run. A new object per run, so the loop itself holds no state. */
    private final class Run {
        private final RunRequest request;
        private final Instant deadline;
        private final List<Message> messages = new ArrayList<>();
        private final List<Step> steps = new ArrayList<>();
        private final Map<String, Integer> callCounts = new HashMap<>();
        private Usage usage = Usage.NONE;

        Run(RunRequest request) {
            this.request = request;
            this.deadline = clock.instant().plus(limits.timeout());
            messages.add(new SystemMessage(request.prompt().text()));
            messages.add(new UserMessage(request.question()));
        }

        RunResult execute() {
            for (int number = 1; number <= limits.maxSteps(); number++) {
                if (pastDeadline()) {
                    return timeout();
                }
                ModelReply reply;
                try {
                    reply = gateway.chat(new ModelRequest(
                            request.model(), messages, request.toolbox().specs(), request.options()));
                } catch (ModelGatewayException e) {
                    return end(new Stopped(
                            StopReason.MODEL_FAILED, "Model call failed (" + e.kind() + "): " + e.getMessage()));
                }
                usage = usage.plus(reply.usage());

                if (reply.toolCalls().isEmpty() && reply.invalidToolCalls().isEmpty()) {
                    steps.add(new Step(number, reply, List.of()));
                    return end(finalOutcome(reply));
                }
                if (usage.totalTokens() > limits.tokenBudget()) {
                    steps.add(new Step(number, reply, List.of()));
                    return end(new Stopped(
                            StopReason.TOKEN_BUDGET,
                            "Used " + usage.totalTokens() + " tokens; the budget is " + limits.tokenBudget()));
                }

                messages.add(reply.asMessage());
                List<ToolExecution> executions = new ArrayList<>();
                for (InvalidToolCall call : reply.invalidToolCalls()) {
                    record(executions, invalid(call));
                }
                for (ToolCall call : reply.toolCalls()) {
                    if (pastDeadline()) {
                        steps.add(new Step(number, reply, executions));
                        return timeout();
                    }
                    Optional<Stopped> repeated = countCall(call);
                    if (repeated.isPresent()) {
                        steps.add(new Step(number, reply, executions));
                        return end(repeated.get());
                    }
                    record(executions, execute(call));
                }
                steps.add(new Step(number, reply, executions));
            }
            return end(
                    new Stopped(StopReason.MAX_STEPS, "No final answer after " + limits.maxSteps() + " model calls"));
        }

        private Outcome finalOutcome(ModelReply reply) {
            if (reply.finishReason() == FinishReason.LENGTH) {
                return new Stopped(StopReason.TRUNCATED, "The reply was cut off at the token limit");
            }
            if (reply.content().isBlank()) {
                return new Stopped(StopReason.NO_ANSWER, "The model finished without an answer");
            }
            return new Answered(reply.content());
        }

        private Optional<Stopped> countCall(ToolCall call) {
            // Canonical arguments: the same values in another key order are the same call.
            int seen = callCounts.merge(call.name() + call.arguments().writeCanonical(), 1, Integer::sum);
            if (seen > limits.maxIdenticalCalls()) {
                return Optional.of(new Stopped(
                        StopReason.REPEATED_CALL,
                        call.name() + " was called " + seen + " times with the same arguments"));
            }
            return Optional.empty();
        }

        private ToolExecution execute(ToolCall call) {
            Instant started = clock.instant();
            Optional<Tool> tool = request.toolbox().find(call.name());
            if (tool.isEmpty()) {
                // The gateway checks names against the offered tools, so this is a safety net.
                String observation = ToolResult.failure("There is no tool named '" + call.name() + "'")
                        .observation();
                return new ToolExecution(call.id(), call.name(), Status.UNKNOWN_TOOL, observation, Duration.ZERO, null);
            }
            try {
                ToolResult result = tool.get().execute(call.arguments());
                Status status = result instanceof ToolResult.Success ? Status.SUCCEEDED : Status.FAILED;
                return new ToolExecution(call.id(), call.name(), status, result.observation(), since(started), null);
            } catch (RuntimeException e) {
                // A bug in the tool. The model gets no details (they may hold internals); our logs do.
                return new ToolExecution(
                        call.id(), call.name(), Status.CRASHED, CRASH_OBSERVATION, since(started), e.toString());
            }
        }

        private ToolExecution invalid(InvalidToolCall call) {
            List<Json> issues = call.errors().stream()
                    .<Json>map(issue -> JsonObject.builder()
                            .put("path", issue.path())
                            .put("message", issue.message())
                            .build())
                    .toList();
            String observation = JsonObject.builder()
                    .put("error", "Invalid arguments for tool '" + call.name() + "'")
                    .put("issues", new JsonArray(issues))
                    .build()
                    .write();
            return new ToolExecution(
                    call.id(), call.name(), Status.INVALID_ARGUMENTS, observation, Duration.ZERO, null);
        }

        private void record(List<ToolExecution> executions, ToolExecution execution) {
            executions.add(execution);
            messages.add(new ToolMessage(execution.callId(), execution.observation()));
        }

        private boolean pastDeadline() {
            return !clock.instant().isBefore(deadline);
        }

        private Duration since(Instant started) {
            return Duration.between(started, clock.instant());
        }

        private RunResult timeout() {
            return end(new Stopped(StopReason.TIMEOUT, "The run took longer than " + limits.timeout()));
        }

        private RunResult end(Outcome outcome) {
            return new RunResult(outcome, steps, usage);
        }
    }
}
