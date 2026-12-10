package lab.aiharness.core.loop;

import static lab.aiharness.core.loop.AgentLoopTest.request;
import static lab.aiharness.core.loop.AgentLoopTest.tool;
import static lab.aiharness.core.loop.ScriptedGateway.answer;
import static lab.aiharness.core.loop.ScriptedGateway.call;
import static lab.aiharness.core.loop.ScriptedGateway.calls;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.json.JsonString;
import lab.aiharness.core.loop.RunResult.Answered;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolContext;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.ToolSpec;
import org.junit.jupiter.api.Test;

/** Stopping a run between pieces and carrying on, as after a crash or a long wait. */
class ResumeTest {

    private static final JsonObject KO =
            JsonObject.builder().put("symbol", "KO").build();
    private static final JsonObject PEP =
            JsonObject.builder().put("symbol", "PEP").build();

    private final ScriptedGateway gateway = new ScriptedGateway();
    private final FakeClock clock = new FakeClock();
    private final List<String> quoted = new ArrayList<>();

    /** get_quote: takes 2 seconds and records the symbol it was asked for. */
    private final Tool quotes = tool("get_quote", arguments -> {
        clock.advance(Duration.ofSeconds(2));
        quoted.add(((JsonString) arguments.get("symbol").orElseThrow()).value());
        return ToolResult.success(Json.of(61));
    });

    private final RunRequest request = request(quotes);

    /** A loop in a "new process": nothing shared with the last one but the saved JSON. */
    private AgentLoop freshLoop(LoopLimits limits) {
        return new AgentLoop(gateway, limits, clock);
    }

    @Test
    void a_crash_between_two_tool_calls_runs_neither_the_model_nor_the_first_tool_again() {
        gateway.then(calls(call("call_1", "get_quote", KO), call("call_2", "get_quote", PEP)))
                .then(answer("KO and PEP are at $61."));
        AgentLoop before = freshLoop(LoopLimits.DEFAULTS);
        RunState state = before.start(request);
        state = before.advance(request, state); // the model asks for two quotes
        state = before.advance(request, state); // KO runs
        JsonObject saved = RunStateCodec.encode(state); // ...and the service dies here

        AgentLoop after = freshLoop(LoopLimits.DEFAULTS);
        RunState resumed = RunStateCodec.decode(saved);
        while (!resumed.finished()) {
            resumed = after.advance(request, resumed);
        }

        assertThat(resumed.result().outcome()).isEqualTo(new Answered("KO and PEP are at $61."));
        assertThat(quoted).containsExactly("KO", "PEP"); // each once
        assertThat(gateway.requests).hasSize(2); // the first reply was not asked for again
        assertThat(resumed.result().steps().getFirst().toolExecutions())
                .extracting(ToolExecution::callId)
                .containsExactly("call_1", "call_2");
    }

    @Test
    void each_piece_is_one_model_call_or_one_tool_call() {
        gateway.then(calls(call("call_1", "get_quote", KO), call("call_2", "get_quote", PEP)))
                .then(answer("Done."));
        AgentLoop loop = freshLoop(LoopLimits.DEFAULTS);
        RunState state = loop.start(request);

        state = loop.advance(request, state); // the model call
        assertThat(gateway.requests).hasSize(1);
        assertThat(quoted).isEmpty();
        assertThat(state.current()).isNotNull();
        state = loop.advance(request, state); // KO
        assertThat(quoted).containsExactly("KO");
        state = loop.advance(request, state); // PEP
        assertThat(quoted).containsExactly("KO", "PEP");
        assertThat(gateway.requests).hasSize(1);
        assertThat(state.current()).isNull(); // the step is finished
        assertThat(state.steps()).hasSize(1);
        state = loop.advance(request, state);
        assertThat(state.finished()).isTrue();
    }

    @Test
    void time_stopped_between_pieces_does_not_count_toward_the_time_limit() {
        gateway.then(calls(call("call_1", "get_quote", KO))).then(answer("KO is at $61."));
        LoopLimits thirtySeconds = new LoopLimits(10, 60_000, Duration.ofSeconds(30), 2);
        AgentLoop loop = freshLoop(thirtySeconds);
        RunState state = loop.advance(request, loop.start(request));

        clock.advance(Duration.ofHours(1)); // the service is down, or the run waits for approval
        while (!state.finished()) {
            state = freshLoop(thirtySeconds).advance(request, state);
        }

        assertThat(state.result().outcome()).isEqualTo(new Answered("KO is at $61."));
        assertThat(state.activeTime()).isEqualTo(Duration.ofSeconds(2)); // only the tool's work
    }

    @Test
    void a_finished_run_cannot_be_advanced() {
        gateway.then(answer("Hello."));
        AgentLoop loop = freshLoop(LoopLimits.DEFAULTS);
        RunState done = loop.advance(request, loop.start(request));

        assertThatThrownBy(() -> loop.advance(request, done)).hasMessage("The run has already finished");
        assertThatThrownBy(() -> loop.start(request).result()).hasMessage("The run has not finished");
    }

    @Test
    void a_saved_state_from_another_format_is_refused_not_misread() {
        JsonObject saved = RunStateCodec.encode(freshLoop(LoopLimits.DEFAULTS).start(request));
        var members = new LinkedHashMap<>(saved.members());
        members.put("format", Json.of(2));

        assertThatThrownBy(() -> RunStateCodec.decode(new JsonObject(members)))
                .hasMessage("Saved run state has format 2; this code reads 1");
    }

    @Test
    void a_broken_saved_state_says_which_field_is_wrong() {
        gateway.then(calls(call("call_1", "get_quote", KO)));
        AgentLoop loop = freshLoop(LoopLimits.DEFAULTS);
        JsonObject saved = RunStateCodec.encode(loop.advance(request, loop.start(request)));
        JsonObject current = (JsonObject) saved.get("current").orElseThrow();
        JsonObject reply = (JsonObject) current.get("reply").orElseThrow();
        var brokenReply = new LinkedHashMap<>(reply.members());
        brokenReply.remove("model");
        var brokenCurrent = new LinkedHashMap<>(current.members());
        brokenCurrent.put("reply", new JsonObject(brokenReply));
        var broken = new LinkedHashMap<>(saved.members());
        broken.put("current", new JsonObject(brokenCurrent));

        assertThatThrownBy(() -> RunStateCodec.decode(new JsonObject(broken)))
                .hasMessage("Saved run state: /current/reply/model is missing");
    }

    @Test
    void a_step_in_progress_must_have_a_call_left_to_run() {
        Step done = new Step(1, answer("x"), List.of());

        assertThatThrownBy(() -> new RunState(List.of(), List.of(), done, Map.of(), Usage.NONE, Duration.ZERO, null))
                .hasMessage("Step 1 has no tool call left to run");
    }

    @Test
    void a_tool_call_run_again_after_a_crash_gets_the_same_idempotency_key() {
        List<String> keys = new ArrayList<>();
        Tool trade = new Tool() {
            @Override
            public ToolSpec spec() {
                return quotes.spec();
            }

            @Override
            public ToolResult execute(JsonObject arguments) {
                throw new UnsupportedOperationException("needs a context");
            }

            @Override
            public ToolResult execute(JsonObject arguments, ToolContext context) {
                keys.add(context.idempotencyKey());
                return ToolResult.success(Json.of("done"));
            }
        };
        gateway.then(calls(call("call_1", "get_quote", KO), call("call_2", "get_quote", PEP)));
        RunRequest stored = request(trade).forRun("run-7");
        AgentLoop loop = freshLoop(LoopLimits.DEFAULTS);
        RunState saved = loop.advance(stored, loop.start(stored)); // the model's reply is saved

        RunState lost = loop.advance(stored, saved); // call_1 runs... and the process dies unsaved
        RunState resumed = freshLoop(LoopLimits.DEFAULTS).advance(stored, saved); // call_1 again
        RunState done = freshLoop(LoopLimits.DEFAULTS).advance(stored, resumed); // call_2

        assertThat(lost.current()).isNotNull();
        assertThat(done.current()).isNull();
        assertThat(keys).containsExactly("run-7:call_1", "run-7:call_1", "run-7:call_2");
    }
}
