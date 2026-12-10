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
 * The policy in the running service: with a budget of one change per run, a second trade is
 * refused before it runs, the run carries on, and the refusal is saved and audited (which rule)
 * in the run and its events, as the contract describes.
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

    /** A scripted model, and a toolbox holding one tool with a side effect. */
    @TestConfiguration
    static class Fakes {
        final Deque<ModelReply> replies = new ConcurrentLinkedDeque<>();
        final List<JsonObject> trades = new CopyOnWriteArrayList<>();

        @Bean
        @Primary
        ModelGateway scriptedGateway() {
            return request -> replies.removeFirst();
        }

        @Bean
        @Primary
        Toolbox tradingTools() {
            ToolSpec spec = new ToolSpec(
                    "record_trade",
                    "Records a paper trade.",
                    JsonObject.builder().put("type", "object").build(),
                    SideEffect.MONEY);
            return Toolbox.of(new Tool() {
                @Override
                public ToolSpec spec() {
                    return spec;
                }

                @Override
                public ToolResult execute(JsonObject arguments) {
                    trades.add(arguments);
                    return ToolResult.success(
                            JsonObject.builder().put("recorded", true).build());
                }
            });
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    Fakes fakes;

    @Test
    void a_refused_call_is_saved_with_the_rule_that_refused_it() throws Exception {
        fakes.replies.add(trade("call_1", "KO"));
        fakes.replies.add(trade("call_2", "PEP"));
        fakes.replies.add(new ModelReply(
                "fake-model",
                "Bought KO; PEP was refused.",
                null,
                List.of(),
                List.of(),
                FinishReason.STOP,
                new Usage(100, 5)));

        String id = JSON.readTree(send("POST", "/runs", "{\"question\": \"Buy KO and PEP.\"}")
                        .body())
                .get("id")
                .asString();
        JsonNode run = waitForEnd(id);

        assertThat(fakes.trades).hasSize(1); // PEP never reached the tool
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
    }

    private static ModelReply trade(String callId, String symbol) {
        ToolCall call = new ToolCall(
                callId,
                "record_trade",
                JsonObject.builder().put("symbol", symbol).build());
        return new ModelReply(
                "fake-model", "", null, List.of(call), List.of(), FinishReason.TOOL_CALLS, new Usage(100, 5));
    }

    private JsonNode waitForEnd(String id) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            JsonNode run = JSON.readTree(send("GET", "/runs/" + id, null).body());
            if (!Set.of("queued", "running").contains(run.get("status").asString())) {
                return run;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Run " + id + " didn't finish in 10 seconds");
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
