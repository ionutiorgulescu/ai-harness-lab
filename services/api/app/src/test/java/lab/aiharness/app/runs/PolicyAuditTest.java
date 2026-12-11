package lab.aiharness.app.runs;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import lab.aiharness.app.ApiContract;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.SideEffect;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.ToolSpec;
import lab.aiharness.core.tool.Toolbox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The policy in the running service. With a budget of one change per run, a second change is
 * refused before it runs and the run carries on. A trade pauses the run until a person approves
 * or denies it over HTTP. Refusals and decisions are saved and audited (which rule, who) in the
 * run and its events, as the contract describes.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "harness.worker.enabled=true",
            "harness.worker.poll-interval=20ms",
            "harness.policy.max-writes-per-run=1"
        })
@DirtiesContext
@Import(PolicyAuditTest.Fakes.class)
class PolicyAuditTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    /** A scripted model, and a toolbox: a tool that writes, and one that moves (paper) money. */
    @TestConfiguration
    static class Fakes {
        final Deque<ModelReply> replies = new ConcurrentLinkedDeque<>();
        final List<JsonObject> notes = new CopyOnWriteArrayList<>();
        final List<JsonObject> trades = new CopyOnWriteArrayList<>();

        @Bean
        @Primary
        ModelGateway scriptedGateway() {
            return request -> replies.removeFirst();
        }

        @Bean
        @Primary
        Toolbox tools() {
            return Toolbox.of(
                    recorder("save_note", SideEffect.WRITE, notes), recorder("record_trade", SideEffect.MONEY, trades));
        }

        private static Tool recorder(String name, SideEffect effect, List<JsonObject> calls) {
            ToolSpec spec = new ToolSpec(
                    name,
                    "Records a call.",
                    JsonObject.builder().put("type", "object").build(),
                    effect);
            return new Tool() {
                @Override
                public ToolSpec spec() {
                    return spec;
                }

                @Override
                public ToolResult execute(JsonObject arguments) {
                    calls.add(arguments);
                    return ToolResult.success(
                            JsonObject.builder().put("recorded", true).build());
                }
            };
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    Fakes fakes;

    @BeforeEach
    void reset() {
        fakes.replies.clear();
        fakes.notes.clear();
        fakes.trades.clear();
    }

    @Test
    void a_refused_call_is_saved_with_the_rule_that_refused_it() throws Exception {
        fakes.replies.add(call("call_1", "save_note", "KO"));
        fakes.replies.add(call("call_2", "save_note", "PEP"));
        fakes.replies.add(answer("Noted KO; PEP was refused."));

        String id = ask("Note KO and PEP.");
        JsonNode run = waitUntilSettled(id);

        assertThat(fakes.notes).hasSize(1); // PEP never reached the tool
        assertThat(run.get("status").asString()).isEqualTo("answered");
        JsonNode refused = run.get("steps").get(1).get("toolCalls").get(0);
        assertThat(refused.get("status").asString()).isEqualTo("DENIED");
        assertThat(refused.get("rule").asString()).isEqualTo("write-budget");
        assertThat(refused.get("observation").asString()).startsWith("{\"error\":\"Not allowed: ");
        assertThat(run.get("steps").get(0).get("toolCalls").get(0).has("rule")).isFalse();

        List<JsonNode> toolFinished = new ArrayList<>();
        JSON.readTree(send("GET", "/runs/" + id + "/events", null).body()).forEach(event -> {
            if (event.get("type").asString().equals("tool.finished")) {
                toolFinished.add(event.get("data"));
            }
        });
        assertThat(toolFinished)
                .extracting(data -> data.get("status").asString())
                .containsExactly("SUCCEEDED", "DENIED");
        assertThat(toolFinished.get(1).get("rule").asString()).isEqualTo("write-budget");
        assertThat(types(id)).filteredOn("tool.started"::equals).hasSize(1); // the refused call never started
    }

    @Test
    void a_trade_waits_for_a_person_and_runs_once_approved() throws Exception {
        fakes.replies.add(call("call_1", "record_trade", "KO"));
        fakes.replies.add(answer("Bought KO."));

        String id = ask("Buy KO.");
        JsonNode paused = waitUntilSettled(id);

        assertThat(paused.get("status").asString()).isEqualTo("awaiting_approval");
        assertThat(fakes.trades).isEmpty();
        JsonNode pending = paused.get("pendingApproval");
        assertThat(pending.get("tool").asString()).isEqualTo("record_trade");
        assertThat(pending.get("arguments").get("symbol").asString()).isEqualTo("KO");
        assertThat(pending.get("rule").asString()).isEqualTo("money-needs-approval");
        Thread.sleep(100); // a few polls of the worker: a paused run has no job, so nothing runs
        assertThat(fakes.trades).isEmpty();

        HttpResponse<String> decided = send("POST", "/runs/" + id + "/approval", "{\"decision\": \"approve\"}");
        assertThat(decided.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(decided.body()).has("pendingApproval")).isFalse();
        JsonNode run = waitUntilSettled(id);

        assertThat(run.get("status").asString()).isEqualTo("answered");
        assertThat(fakes.trades).hasSize(1);
        assertThat(types(id))
                .containsExactly(
                        "run.created",
                        "model.started",
                        "model.replied",
                        "approval.requested", // no tool.started before it: the trade never started
                        "approval.decided",
                        "tool.started",
                        "tool.finished",
                        "model.started",
                        "model.replied",
                        "run.finished");
        assertThat(send("POST", "/runs/" + id + "/approval", "{\"decision\": \"deny\"}")
                        .statusCode())
                .isEqualTo(409); // decided already, and finished
    }

    @Test
    void a_denied_trade_never_runs_and_the_model_reads_why() throws Exception {
        fakes.replies.add(call("call_1", "record_trade", "KO"));
        fakes.replies.add(answer("I did not buy KO."));
        String id = ask("Buy KO.");
        waitUntilSettled(id);

        send("POST", "/runs/" + id + "/approval", "{\"decision\": \"deny\", \"note\": \"  Too risky  \"}");
        JsonNode run = waitUntilSettled(id);

        assertThat(fakes.trades).isEmpty();
        assertThat(run.get("status").asString()).isEqualTo("answered");
        JsonNode declined = run.get("steps").get(0).get("toolCalls").get(0);
        assertThat(declined.get("status").asString()).isEqualTo("DENIED");
        assertThat(declined.get("rule").asString()).isEqualTo("person");
        assertThat(declined.get("observation").asString())
                .contains("a person declined this call. Their note: Too risky");
        assertThat(types(id)).doesNotContain("tool.started"); // it never started
    }

    @Test
    void a_decision_needs_a_run_that_waits_for_one() throws Exception {
        String unknown = "/runs/" + UUID.randomUUID() + "/approval";
        assertThat(send("POST", unknown, "{\"decision\": \"approve\"}").statusCode())
                .isEqualTo(404);

        fakes.replies.add(answer("Hello."));
        String id = ask("Say hello.");
        waitUntilSettled(id);
        String approval = "/runs/" + id + "/approval";
        assertThat(send("POST", approval, "{\"decision\": \"approve\"}").statusCode())
                .isEqualTo(409);
        assertThat(send("POST", approval, "{\"decision\": \"maybe\"}").statusCode())
                .isEqualTo(400);
        assertThat(send("POST", approval, "{}").statusCode()).isEqualTo(400);
        assertThat(send("POST", approval, "{\"decision\": \"deny\", \"note\": \"" + "x".repeat(501) + "\"}")
                        .statusCode())
                .isEqualTo(400);
    }

    private String ask(String question) throws Exception {
        return JSON.readTree(send("POST", "/runs", "{\"question\": \"" + question + "\"}")
                        .body())
                .get("id")
                .asString();
    }

    private List<String> types(String id) throws Exception {
        List<String> types = new ArrayList<>();
        JSON.readTree(send("GET", "/runs/" + id + "/events", null).body())
                .forEach(event -> types.add(event.get("type").asString()));
        return types;
    }

    private static ModelReply call(String callId, String tool, String symbol) {
        ToolCall call = new ToolCall(
                callId, tool, JsonObject.builder().put("symbol", symbol).build());
        return new ModelReply(
                "fake-model", "", null, List.of(call), List.of(), FinishReason.TOOL_CALLS, new Usage(100, 5));
    }

    private static ModelReply answer(String text) {
        return new ModelReply("fake-model", text, null, List.of(), List.of(), FinishReason.STOP, new Usage(100, 5));
    }

    /** Waits until no worker has anything to do: the run has finished, or waits for a person. */
    private JsonNode waitUntilSettled(String id) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            JsonNode run = JSON.readTree(send("GET", "/runs/" + id, null).body());
            if (!Set.of("queued", "running").contains(run.get("status").asString())) {
                return run;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Run " + id + " didn't settle in 10 seconds");
    }

    /** Sends a request and checks the response against the contract. */
    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json")
                .method(
                        method,
                        body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        return ApiContract.check(
                request.method(), HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()));
    }
}
