package lab.aiharness.core.loop;

import static lab.aiharness.core.loop.AgentLoopTest.request;
import static lab.aiharness.core.loop.AgentLoopTest.tool;
import static lab.aiharness.core.loop.ScriptedGateway.USAGE;
import static lab.aiharness.core.loop.ScriptedGateway.answer;
import static lab.aiharness.core.loop.ScriptedGateway.call;
import static lab.aiharness.core.loop.ScriptedGateway.calls;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import lab.aiharness.core.gateway.InvalidToolCall;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.loop.NextPiece.ModelCall;
import lab.aiharness.core.loop.NextPiece.ToolCall;
import lab.aiharness.core.tool.ToolResult;
import org.junit.jupiter.api.Test;

/** What a run does next, announced before it is done, matches what {@code advance} then does. */
class NextPieceTest {

    private static final JsonObject KO =
            JsonObject.builder().put("symbol", "KO").build();
    private static final JsonObject PEP =
            JsonObject.builder().put("symbol", "PEP").build();

    private final ScriptedGateway gateway = new ScriptedGateway();
    private final List<String> ran = new ArrayList<>();
    private final RunRequest request = request(tool("get_quote", arguments -> {
        ran.add(arguments.writeCanonical());
        return ToolResult.success(Json.of(61));
    }));
    private final AgentLoop loop = new AgentLoop(gateway, LoopLimits.DEFAULTS, new FakeClock());

    @Test
    void each_piece_is_announced_before_it_runs() {
        gateway.then(calls(call("call_1", "get_quote", KO), call("call_2", "get_quote", PEP)))
                .then(answer("Done."));
        RunState state = loop.start(request);

        List<NextPiece> announced = new ArrayList<>();
        while (!state.finished()) {
            announced.add(NextPiece.of(state));
            state = loop.advance(request, state);
        }

        assertThat(announced)
                .containsExactly(
                        new ModelCall(1),
                        new ToolCall(1, "call_1", "get_quote"),
                        new ToolCall(1, "call_2", "get_quote"),
                        new ModelCall(2));
        assertThat(gateway.requests).hasSize(2);
        assertThat(ran).hasSize(2);
    }

    @Test
    void invalid_calls_answered_at_once_are_skipped() {
        var invalid = new InvalidToolCall(
                "call_0", "get_quote", Json.of("{bad"), List.of(new InvalidToolCall.Issue("", "not JSON")));
        gateway.then(new ModelReply(
                        "qwen3:8b",
                        "",
                        null,
                        List.of(call("call_1", "get_quote", KO)),
                        List.of(invalid),
                        FinishReason.TOOL_CALLS,
                        USAGE))
                .then(answer("Done."));
        RunState state = loop.advance(request, loop.start(request));

        assertThat(NextPiece.of(state)).isEqualTo(new ToolCall(1, "call_1", "get_quote"));
    }

    @Test
    void a_finished_run_has_no_next_piece() {
        gateway.then(answer("Done."));
        RunState state = loop.advance(request, loop.start(request));

        assertThatThrownBy(() -> NextPiece.of(state)).isInstanceOf(IllegalStateException.class);
    }
}
