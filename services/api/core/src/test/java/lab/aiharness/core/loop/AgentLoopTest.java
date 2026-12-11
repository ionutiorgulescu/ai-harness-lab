package lab.aiharness.core.loop;

import static lab.aiharness.core.loop.ScriptedGateway.answer;
import static lab.aiharness.core.loop.ScriptedGateway.call;
import static lab.aiharness.core.loop.ScriptedGateway.calls;
import static lab.aiharness.core.loop.ScriptedGateway.invalidCall;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import lab.aiharness.core.conversation.AssistantMessage;
import lab.aiharness.core.conversation.Message;
import lab.aiharness.core.conversation.SystemMessage;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.conversation.ToolMessage;
import lab.aiharness.core.conversation.UserMessage;
import lab.aiharness.core.gateway.InvalidToolCall;
import lab.aiharness.core.gateway.ModelGatewayException;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.loop.RunResult.Answered;
import lab.aiharness.core.loop.RunResult.Stopped;
import lab.aiharness.core.loop.ToolExecution.Status;
import lab.aiharness.core.policy.ArgumentRule;
import lab.aiharness.core.policy.Policy;
import lab.aiharness.core.policy.WriteBudget;
import lab.aiharness.core.prompt.SystemPrompt;
import lab.aiharness.core.tool.SideEffect;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.ToolSpec;
import lab.aiharness.core.tool.Toolbox;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Every scenario runs in one go here, and again saved and restored between pieces in {@link ResumedAgentLoopTest}. */
class AgentLoopTest {

    private static final SystemPrompt PROMPT = new SystemPrompt("test-agent", 1, "You answer questions about stocks.");

    private static final JsonObject KO =
            JsonObject.builder().put("symbol", "KO").build();

    final ScriptedGateway gateway = new ScriptedGateway();
    final FakeClock clock = new FakeClock();
    Policy policy = Policy.ALLOW_ALL;
    private final List<JsonObject> quoteCalls = new ArrayList<>();

    /** get_quote: answers 61.2 for any symbol, and records what it was called with. */
    private final Tool quotes = tool("get_quote", arguments -> {
        quoteCalls.add(arguments);
        return ToolResult.success(JsonObject.builder().put("price", Json.of(61)).build());
    });

    RunResult run(LoopLimits limits, Tool... tools) {
        return new AgentLoop(gateway, limits, clock, policy).run(request(tools));
    }

    static RunRequest request(Tool... tools) {
        return RunRequest.of(PROMPT, "What is KO trading at?", Toolbox.of(tools));
    }

    private RunResult run(Tool... tools) {
        return run(LoopLimits.DEFAULTS, tools);
    }

    @Test
    void a_prompt_with_placeholders_left_is_refused() {
        // A model would read "{{today}}" literally; the run never starts.
        assertThatThrownBy(() -> RunRequest.of(SystemPrompt.researchAgent(), "Price of KO?", Toolbox.of()))
                .hasMessage("Prompt research-agent@v5 still has placeholders [today, market_data]: fill them first");
    }

    @Nested
    class Answering {

        @Test
        void a_question_that_needs_no_data_is_answered_in_one_call() {
            gateway.then(answer("Hello!"));

            RunResult result = run(quotes);

            assertThat(result.outcome()).isEqualTo(new Answered("Hello!"));
            assertThat(result.steps()).hasSize(1);
            assertThat(result.usage()).isEqualTo(ScriptedGateway.USAGE);
            // The model saw the versioned prompt, the question, and the tools it may call.
            assertThat(gateway.requests.getFirst().messages())
                    .containsExactly(new SystemMessage(PROMPT.text()), new UserMessage("What is KO trading at?"));
            assertThat(gateway.requests.getFirst().tools()).containsExactly(quotes.spec());
        }

        @Test
        void a_tool_result_goes_back_to_the_model_before_it_answers() {
            ToolCall quoteKo = call("call_1", "get_quote", KO);
            gateway.then(calls(quoteKo)).then(answer("KO trades at 61."));

            RunResult result = run(quotes);

            assertThat(result.outcome()).isEqualTo(new Answered("KO trades at 61."));
            assertThat(quoteCalls).containsExactly(KO);
            // Second call: the history now holds the model's call and the tool's answer to it.
            assertThat(gateway.requests.get(1).messages())
                    .endsWith(new AssistantMessage("", List.of(quoteKo)), new ToolMessage("call_1", "{\"price\":61}"));
            assertThat(result.steps()).extracting(Step::number).containsExactly(1, 2);
            assertThat(result.steps().getFirst().toolExecutions())
                    .extracting(ToolExecution::status)
                    .containsExactly(Status.SUCCEEDED);
            assertThat(result.usage()).isEqualTo(new Usage(200, 40)); // both calls
        }

        @Test
        void several_calls_in_one_reply_run_in_order() {
            JsonObject pep = JsonObject.builder().put("symbol", "PEP").build();
            gateway.then(calls(call("call_1", "get_quote", KO), call("call_2", "get_quote", pep)))
                    .then(answer("Both fetched."));

            run(quotes);

            assertThat(quoteCalls).containsExactly(KO, pep);
            assertThat(gateway.requests.get(1).messages())
                    .extracting(Message::getClass)
                    .endsWith(AssistantMessage.class, ToolMessage.class, ToolMessage.class);
        }
    }

    @Nested
    class ErrorsBecomeObservations {

        @Test
        void a_tool_failure_is_sent_to_the_model_which_can_correct_itself() {
            Tool picky = tool("get_quote", arguments -> ToolResult.failure("No data for XYZ; use a US ticker"));
            gateway.then(calls(call("call_1", "get_quote", KO))).then(answer("Sorry, no data."));

            RunResult result = run(picky);

            assertThat(lastToolMessage(1).content()).isEqualTo("{\"error\":\"No data for XYZ; use a US ticker\"}");
            assertThat(result.steps().getFirst().toolExecutions().getFirst().status())
                    .isEqualTo(Status.FAILED);
            assertThat(result.outcome()).isInstanceOf(Answered.class);
        }

        @Test
        void a_crashing_tool_tells_the_model_nothing_about_its_internals() {
            Tool broken = tool("get_quote", arguments -> {
                throw new IllegalStateException("connection pool exhausted at db-7");
            });
            gateway.then(calls(call("call_1", "get_quote", KO))).then(answer("The tool is down."));

            RunResult result = run(broken);

            assertThat(lastToolMessage(1).content()).isEqualTo("{\"error\":\"The tool failed unexpectedly\"}");
            ToolExecution execution = result.steps().getFirst().toolExecutions().getFirst();
            assertThat(execution.status()).isEqualTo(Status.CRASHED);
            assertThat(execution.crash()).contains("connection pool exhausted"); // for our logs
            assertThat(result.outcome()).isInstanceOf(Answered.class);
        }

        @Test
        void invalid_arguments_go_back_with_the_gateways_errors_and_the_tool_never_runs() {
            InvalidToolCall bad = new InvalidToolCall(
                    "call_1",
                    "get_quote",
                    JsonObject.empty(),
                    List.of(new InvalidToolCall.Issue("", "'symbol' is a required property")));
            gateway.then(invalidCall(bad)).then(answer("Fixed it."));

            RunResult result = run(quotes);

            assertThat(quoteCalls).isEmpty();
            assertThat(lastToolMessage(1))
                    .isEqualTo(new ToolMessage(
                            "call_1",
                            "{\"error\":\"Invalid arguments for tool 'get_quote'\","
                                    + "\"issues\":[{\"path\":\"\",\"message\":\"'symbol' is a required property\"}]}"));
            assertThat(result.steps().getFirst().toolExecutions().getFirst().status())
                    .isEqualTo(Status.INVALID_ARGUMENTS);
        }

        @Test
        void a_call_to_a_tool_that_is_not_offered_is_answered_not_run() {
            gateway.then(calls(call("call_1", "delete_portfolio", JsonObject.empty())))
                    .then(answer("OK."));

            RunResult result = run(quotes);

            assertThat(lastToolMessage(1).content())
                    .isEqualTo("{\"error\":\"There is no tool named 'delete_portfolio'\"}");
            assertThat(result.steps().getFirst().toolExecutions().getFirst().status())
                    .isEqualTo(Status.UNKNOWN_TOOL);
        }

        private ToolMessage lastToolMessage(int request) {
            return (ToolMessage) gateway.requests.get(request).messages().getLast();
        }
    }

    @Nested
    class Guardrails {

        private final List<JsonObject> trades = new ArrayList<>();

        /** record_trade: a tool with side effects, recording what it was asked to do. */
        private final Tool recordTrade = tool("record_trade", SideEffect.MONEY, arguments -> {
            trades.add(arguments);
            return ToolResult.success(JsonObject.builder().put("ok", true).build());
        });

        private JsonObject trade(String symbol) {
            return JsonObject.builder().put("symbol", symbol).build();
        }

        @Test
        void a_refused_call_does_not_run_and_the_model_is_told_why() {
            policy = new Policy(List.of(new WriteBudget(1)));
            gateway.then(calls(call("call_1", "record_trade", trade("KO"))))
                    .then(calls(call("call_2", "record_trade", trade("PEP"))))
                    .then(answer("Bought KO; PEP was refused."));

            RunResult result = run(recordTrade);

            assertThat(trades).containsExactly(trade("KO")); // the second never reached the tool
            ToolExecution refused = result.steps().get(1).toolExecutions().getFirst();
            assertThat(refused.status()).isEqualTo(Status.DENIED);
            assertThat(refused.rule()).isEqualTo("write-budget");
            assertThat(refused.elapsed()).isEqualTo(Duration.ZERO);
            assertThat(gateway.requests.get(2).messages().getLast())
                    .isEqualTo(
                            new ToolMessage(
                                    "call_2",
                                    "{\"error\":\"Not allowed: This run has already made 1 change, the most one run may make\"}"));
            // The run carries on: the model knows and answers.
            assertThat(result.outcome()).isEqualTo(new Answered("Bought KO; PEP was refused."));
        }

        @Test
        void reads_are_never_stopped_and_do_not_count_as_changes() {
            policy = new Policy(List.of(new WriteBudget(1)));
            gateway.then(calls(call("call_1", "get_quote", KO), call("call_2", "get_quote", trade("PEP"))))
                    .then(calls(call("call_3", "record_trade", trade("KO"))))
                    .then(answer("Done."));

            RunResult result = run(quotes, recordTrade);

            assertThat(quoteCalls).hasSize(2);
            assertThat(trades).containsExactly(trade("KO"));
            assertThat(result.steps().get(1).toolExecutions().getFirst().status())
                    .isEqualTo(Status.SUCCEEDED);
        }

        @Test
        void a_refused_call_is_not_a_change_either() {
            // An argument rule refuses KO; PEP is still within the budget of one.
            policy = new Policy(List.of(
                    new ArgumentRule(
                            "no-ko",
                            "record_trade",
                            arguments -> arguments
                                    .get("symbol")
                                    .filter(symbol -> symbol.equals(Json.of("KO")))
                                    .map(symbol -> "KO is not traded here")),
                    new WriteBudget(1)));
            gateway.then(calls(
                            call("call_1", "record_trade", trade("KO")), call("call_2", "record_trade", trade("PEP"))))
                    .then(answer("Bought PEP."));

            RunResult result = run(recordTrade);

            assertThat(result.steps().getFirst().toolExecutions())
                    .extracting(ToolExecution::status, ToolExecution::rule)
                    .containsExactly(tuple(Status.DENIED, "no-ko"), tuple(Status.SUCCEEDED, null));
            assertThat(trades).containsExactly(trade("PEP"));
        }
    }

    @Nested
    class StopConditions {

        @Test
        void max_steps() {
            gateway.alwaysCalling(call("call_x", "get_quote", KO));

            RunResult result = run(new LoopLimits(3, 60_000, Duration.ofMinutes(5), 99), quotes);

            assertThat(result.outcome())
                    .isEqualTo(new Stopped(StopReason.MAX_STEPS, "No final answer after 3 model calls"));
            assertThat(gateway.requests).hasSize(3);
        }

        @Test
        void token_budget_stops_before_running_more_tools() {
            gateway.then(calls(call("call_1", "get_quote", KO)));

            RunResult result = run(new LoopLimits(10, 100, Duration.ofMinutes(5), 2), quotes);

            assertThat(result.outcome())
                    .isEqualTo(new Stopped(StopReason.TOKEN_BUDGET, "Used 120 tokens; the budget is 100"));
            assertThat(quoteCalls).isEmpty();
        }

        @Test
        void a_final_answer_is_kept_even_if_it_goes_over_the_budget() {
            gateway.then(answer("KO trades at 61."));

            RunResult result = run(new LoopLimits(10, 100, Duration.ofMinutes(5), 2), quotes);

            assertThat(result.outcome()).isEqualTo(new Answered("KO trades at 61."));
        }

        @Test
        void timeout_is_checked_before_the_next_model_call() {
            Tool slow = tool("get_quote", arguments -> {
                clock.advance(Duration.ofSeconds(31));
                return ToolResult.success(Json.of(61));
            });
            gateway.then(calls(call("call_1", "get_quote", KO))).then(answer("never asked"));

            RunResult result = run(new LoopLimits(10, 60_000, Duration.ofSeconds(30), 2), slow);

            assertThat(result.outcome()).isEqualTo(new Stopped(StopReason.TIMEOUT, "The run took longer than PT30S"));
            assertThat(gateway.requests).hasSize(1);
            assertThat(result.steps().getFirst().toolExecutions().getFirst().elapsed())
                    .isEqualTo(Duration.ofSeconds(31));
        }

        @Test
        void timeout_is_checked_before_each_tool_call() {
            Tool slow = tool("get_quote", arguments -> {
                clock.advance(Duration.ofSeconds(31));
                return ToolResult.success(Json.of(61));
            });
            JsonObject pep = JsonObject.builder().put("symbol", "PEP").build();
            gateway.then(calls(call("call_1", "get_quote", KO), call("call_2", "get_quote", pep)));

            RunResult result = run(new LoopLimits(10, 60_000, Duration.ofSeconds(30), 2), slow);

            assertThat(result.outcome()).isInstanceOf(Stopped.class);
            assertThat(result.steps().getFirst().toolExecutions()).hasSize(1); // PEP never ran
        }

        @Test
        void the_same_call_again_and_again_means_the_model_is_going_in_circles() {
            JsonObject sameReordered =
                    JsonObject.builder().put("b", 2).put("a", 1).build();
            JsonObject same = JsonObject.builder().put("a", 1).put("b", 2).build();
            gateway.then(calls(call("c1", "get_quote", same)))
                    .then(calls(call("c2", "get_quote", sameReordered)))
                    .then(calls(call("c3", "get_quote", same)));

            RunResult result = run(quotes);

            assertThat(result.outcome())
                    .isEqualTo(new Stopped(
                            StopReason.REPEATED_CALL, "get_quote was called 3 times with the same arguments"));
            assertThat(quoteCalls).hasSize(2); // the third never ran
        }

        @Test
        void a_model_failure_ends_the_run_and_says_why() {
            gateway.then(calls(call("call_1", "get_quote", KO)))
                    .thenThrow(
                            new ModelGatewayException(ModelGatewayException.Kind.MODEL_TIMEOUT, "no reply in 300 s"));

            RunResult result = run(quotes);

            assertThat(result.outcome())
                    .isEqualTo(new Stopped(
                            StopReason.MODEL_FAILED, "Model call failed (MODEL_TIMEOUT): no reply in 300 s"));
            assertThat(result.steps()).hasSize(1); // the trace keeps what happened before
            assertThat(result.usage()).isEqualTo(ScriptedGateway.USAGE);
        }

        @Test
        void a_reply_cut_off_at_the_token_limit_is_not_an_answer() {
            gateway.then(new ModelReply(
                    "qwen3:8b",
                    "KO trades at",
                    null,
                    List.of(),
                    List.of(),
                    FinishReason.LENGTH,
                    ScriptedGateway.USAGE));

            assertThat(run(quotes).outcome())
                    .isEqualTo(new Stopped(StopReason.TRUNCATED, "The reply was cut off at the token limit"));
        }

        @Test
        void an_empty_reply_is_not_an_answer() {
            gateway.then(answer("  "));

            assertThat(run(quotes).outcome())
                    .isEqualTo(new Stopped(StopReason.NO_ANSWER, "The model finished without an answer"));
        }
    }

    static Tool tool(String name, Function<JsonObject, ToolResult> body) {
        return tool(name, SideEffect.NONE, body);
    }

    static Tool tool(String name, SideEffect effect, Function<JsonObject, ToolResult> body) {
        return tool(name, effect, false, body);
    }

    static Tool tool(String name, SideEffect effect, boolean untrustedOutput, Function<JsonObject, ToolResult> body) {
        ToolSpec spec = new ToolSpec(
                name,
                "Gets the latest price of a stock.",
                JsonObject.builder().put("type", "object").build(),
                effect,
                untrustedOutput);
        return new Tool() {
            @Override
            public ToolSpec spec() {
                return spec;
            }

            @Override
            public ToolResult execute(JsonObject arguments) {
                return body.apply(arguments);
            }
        };
    }
}
