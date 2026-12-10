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
import java.util.stream.Stream;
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
import lab.aiharness.core.policy.Decision;
import lab.aiharness.core.policy.Policy;
import lab.aiharness.core.policy.ProposedCall;
import lab.aiharness.core.policy.ProposedCall.EarlierCall;
import lab.aiharness.core.tool.SideEffect;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolContext;
import lab.aiharness.core.tool.ToolResult;
import org.jspecify.annotations.Nullable;

/**
 * The ReAct loop: the model reasons and calls tools, the loop runs them and feeds the results
 * back, until the model answers or a limit stops the run.
 *
 * <p>Problems the model can fix (invalid arguments, unknown tools, tool failures) go back to it as
 * observations, so it can correct itself. Problems it can't (model failures, limits) end the run
 * with a {@link Stopped} outcome. Nothing here throws for a run that goes wrong: the result says
 * what happened.
 *
 * <p>A run moves in small pieces, each one model call or one tool call: {@link #start} builds
 * its first {@link RunState}, and {@link #advance} does the next piece and returns the new state.
 * Saved between pieces, a run can stop anywhere and carry on later, even in another process,
 * without asking the model again or running a tool twice. {@link #run} does it all in one go.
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
    private final Policy policy;

    /**
     * @param policy checked before every tool call; a refused call doesn't run, and the model is
     *     told why
     */
    public AgentLoop(ModelGateway gateway, LoopLimits limits, InstantSource clock, Policy policy) {
        this.gateway = requireNonNull(gateway, "gateway");
        this.limits = requireNonNull(limits, "limits");
        this.clock = requireNonNull(clock, "clock");
        this.policy = requireNonNull(policy, "policy");
    }

    /** A loop whose policy allows every call. */
    public AgentLoop(ModelGateway gateway, LoopLimits limits, InstantSource clock) {
        this(gateway, limits, clock, Policy.ALLOW_ALL);
    }

    /** Runs to the end in one go: {@link #start}, then {@link #advance} until finished. */
    public RunResult run(RunRequest request) {
        RunState state = start(request);
        while (!state.finished()) {
            state = advance(request, state);
        }
        return state.result();
    }

    /** A new run: the prompt and the question, nothing done yet. */
    public RunState start(RunRequest request) {
        return new RunState(
                List.of(new SystemMessage(request.prompt().text()), new UserMessage(request.question())),
                List.of(),
                null,
                Map.of(),
                Usage.NONE,
                Duration.ZERO,
                null);
    }

    /**
     * Does the next piece of the run: the next tool call of the step in progress, or else the
     * next model call. Ends the run if a limit is reached or the model answers.
     *
     * @param request the same request the run was started with
     * @throws IllegalStateException if the run has already finished
     */
    public RunState advance(RunRequest request, RunState state) {
        if (state.finished()) {
            throw new IllegalStateException("The run has already finished");
        }
        return new Piece(request, state).run();
    }

    /** One piece of work on a run: a mutable copy of its state for the length of the piece. */
    private final class Piece {
        private final RunRequest request;
        private final Instant started;
        private final Duration activeBefore;
        private final List<Message> messages;
        private final List<Step> steps;
        private final Map<String, Integer> callCounts;
        private @Nullable Step current;
        private Usage usage;
        private @Nullable Outcome outcome;

        Piece(RunRequest request, RunState state) {
            this.request = request;
            this.started = clock.instant();
            this.activeBefore = state.activeTime();
            this.messages = new ArrayList<>(state.messages());
            this.steps = new ArrayList<>(state.steps());
            this.callCounts = new HashMap<>(state.callCounts());
            this.current = state.current();
            this.usage = state.usage();
        }

        RunState run() {
            Step inProgress = current;
            if (inProgress == null) {
                modelCall();
            } else {
                toolCall(inProgress);
            }
            return new RunState(
                    messages, steps, current, callCounts, usage, activeBefore.plus(since(started)), outcome);
        }

        /** The next model call; its invalid tool calls are answered at once (nothing runs). */
        private void modelCall() {
            if (steps.size() >= limits.maxSteps()) {
                outcome = new Stopped(
                        StopReason.MAX_STEPS, "No final answer after " + limits.maxSteps() + " model calls");
                return;
            }
            if (pastDeadline()) {
                outcome = timeout();
                return;
            }
            int number = steps.size() + 1;
            ModelReply reply;
            try {
                reply = gateway.chat(new ModelRequest(
                        request.model(), messages, request.toolbox().specs(), request.options()));
            } catch (ModelGatewayException e) {
                outcome =
                        new Stopped(StopReason.MODEL_FAILED, "Model call failed (" + e.kind() + "): " + e.getMessage());
                return;
            }
            usage = usage.plus(reply.usage());

            if (reply.toolCalls().isEmpty() && reply.invalidToolCalls().isEmpty()) {
                steps.add(new Step(number, reply, List.of()));
                outcome = finalOutcome(reply);
                return;
            }
            if (usage.totalTokens() > limits.tokenBudget()) {
                steps.add(new Step(number, reply, List.of()));
                outcome = new Stopped(
                        StopReason.TOKEN_BUDGET,
                        "Used " + usage.totalTokens() + " tokens; the budget is " + limits.tokenBudget());
                return;
            }

            messages.add(reply.asMessage());
            List<ToolExecution> executions = new ArrayList<>();
            for (InvalidToolCall call : reply.invalidToolCalls()) {
                record(executions, invalid(call));
            }
            Step step = new Step(number, reply, executions);
            if (reply.toolCalls().isEmpty()) {
                steps.add(step); // only invalid calls: nothing left to run
            } else {
                current = step;
            }
        }

        /** The next tool call of the step in progress. */
        private void toolCall(Step step) {
            List<ToolCall> calls = step.reply().toolCalls();
            int next = NextPiece.nextCallIndex(step);
            ToolCall call = calls.get(next);
            List<ToolExecution> executions = new ArrayList<>(step.toolExecutions());
            if (pastDeadline()) {
                finish(step, executions);
                outcome = timeout();
                return;
            }
            Optional<Stopped> repeated = countCall(call);
            if (repeated.isPresent()) {
                finish(step, executions);
                outcome = repeated.get();
                return;
            }
            record(executions, execute(call, executions));
            if (next + 1 == calls.size()) {
                finish(step, executions);
            } else {
                current = new Step(step.number(), step.reply(), executions);
            }
        }

        private void finish(Step step, List<ToolExecution> executions) {
            steps.add(new Step(step.number(), step.reply(), executions));
            current = null;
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

        /**
         * Runs the call, if the policy allows it.
         *
         * @param thisStep the calls of the current step handled so far
         */
        private ToolExecution execute(ToolCall call, List<ToolExecution> thisStep) {
            Instant started = clock.instant();
            Optional<Tool> tool = request.toolbox().find(call.name());
            if (tool.isEmpty()) {
                // The gateway checks names against the offered tools, so this is a safety net.
                String observation = ToolResult.failure("There is no tool named '" + call.name() + "'")
                        .observation();
                return new ToolExecution(call.id(), call.name(), Status.UNKNOWN_TOOL, observation, Duration.ZERO, null);
            }
            if (policy.decide(proposed(call, tool.get(), thisStep)) instanceof Decision.Deny deny) {
                String observation =
                        ToolResult.failure("Not allowed: " + deny.reason()).observation();
                return new ToolExecution(
                        call.id(), call.name(), Status.DENIED, observation, Duration.ZERO, null, deny.rule());
            }
            try {
                ToolContext context = new ToolContext(request.idempotencyKey(call.id()));
                ToolResult result = tool.get().execute(call.arguments(), context);
                Status status = result instanceof ToolResult.Success ? Status.SUCCEEDED : Status.FAILED;
                return new ToolExecution(call.id(), call.name(), status, result.observation(), since(started), null);
            } catch (RuntimeException e) {
                // A bug in the tool. The model gets no details (they may hold internals); our logs do.
                return new ToolExecution(
                        call.id(), call.name(), Status.CRASHED, CRASH_OBSERVATION, since(started), e.toString());
            }
        }

        /** The call as the policy sees it: the tool, its effect, and every call before it. */
        private ProposedCall proposed(ToolCall call, Tool tool, List<ToolExecution> thisStep) {
            Stream<ToolExecution> before =
                    Stream.concat(steps.stream().flatMap(step -> step.toolExecutions().stream()), thisStep.stream());
            List<EarlierCall> earlier = before.map(execution -> new EarlierCall(
                            execution.toolName(),
                            effectOf(execution.toolName()),
                            execution.status().ran()))
                    .toList();
            return new ProposedCall(call.name(), call.arguments(), tool.spec().effect(), earlier);
        }

        private SideEffect effectOf(String toolName) {
            return request.toolbox().find(toolName).map(t -> t.spec().effect()).orElse(SideEffect.NONE);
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

        /** Active time so far, this piece included, has reached the limit. */
        private boolean pastDeadline() {
            return activeBefore.plus(since(started)).compareTo(limits.timeout()) >= 0;
        }

        private Duration since(Instant started) {
            return Duration.between(started, clock.instant());
        }

        private Stopped timeout() {
            return new Stopped(StopReason.TIMEOUT, "The run took longer than " + limits.timeout());
        }
    }
}
