package lab.aiharness.app.runs;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;
import lab.aiharness.app.ApiContract;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.marketdata.MarketDataImporter;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.json.JsonObject;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Paper trading in the running service, with the real tools and a scripted model: a watchlist
 * change goes straight through, an order waits for a person, and {@code GET /portfolio} shows
 * the result. An order over the size limit is refused before anyone is asked.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "harness.worker.enabled=true",
            "harness.worker.poll-interval=20ms",
            "harness.policy.max-shares-per-order=1000"
        })
@DirtiesContext
@Import(PaperTradingTest.ScriptedModel.class)
class PaperTradingTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    @TestConfiguration
    static class ScriptedModel {
        final Deque<ModelReply> replies = new ConcurrentLinkedDeque<>();

        @Bean
        @Primary
        ModelGateway scriptedGateway() {
            return request -> replies.removeFirst();
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    ScriptedModel model;

    @Autowired
    MarketDataImporter importer;

    @Autowired
    JdbcClient jdbc;

    @TempDir
    Path folder;

    @BeforeEach
    void an_empty_account_and_acme() throws IOException {
        model.replies.clear();
        try (InputStream in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            Files.write(folder.resolve("ACME.json"), in.readAllBytes());
        }
        assertThat(importer.importFolder(folder).rejected()).isEmpty();
        jdbc.sql("delete from paper_orders").update();
        jdbc.sql("delete from watchlist").update();
    }

    @Test
    void a_watch_goes_through_an_order_waits_for_a_person_and_the_portfolio_shows_both() throws Exception {
        model.replies.add(call(
                "call_1",
                "add_to_watchlist",
                JsonObject.builder()
                        .put("symbol", "ACME")
                        .put("reason", "Asked to track it")
                        .build()));
        model.replies.add(call("call_2", "place_paper_order", order("buy", 10)));
        model.replies.add(answer("Added ACME to the watchlist and bought 10 shares."));

        String id = ask("Watch ACME and buy 10 shares.");
        JsonNode paused = waitUntilSettled(id);

        assertThat(paused.get("status").asString()).isEqualTo("awaiting_approval");
        assertThat(paused.get("pendingApproval").get("tool").asString()).isEqualTo("place_paper_order");
        JsonNode before = portfolio();
        assertThat(before.get("watchlist").get(0).get("symbol").asString()).isEqualTo("ACME"); // no wait
        assertThat(before.get("positions")).isEmpty(); // the order waits

        send("POST", "/runs/" + id + "/approval", "{\"decision\": \"approve\"}");
        assertThat(waitUntilSettled(id).get("status").asString()).isEqualTo("answered");

        JsonNode after = portfolio();
        JsonNode position = after.get("positions").get(0);
        assertThat(position.get("symbol").asString()).isEqualTo("ACME");
        assertThat(position.get("shares").asInt()).isEqualTo(10);
        assertThat(position.get("averageCost").decimalValue()).isEqualByComparingTo("110.25");
        assertThat(after.get("cash").decimalValue()).isEqualByComparingTo("98897.50");
        assertThat(after.get("totalValue").decimalValue()).isEqualByComparingTo("100000.00");
        assertThat(after.get("watchlist").get(0).get("runId").asString()).isEqualTo(id);

        JsonNode orders =
                JSON.readTree(send("GET", "/portfolio/orders", null).body()).get("orders");
        assertThat(orders.size()).isEqualTo(1);
        JsonNode order = orders.get(0);
        assertThat(order.get("symbol").asString()).isEqualTo("ACME");
        assertThat(order.get("side").asString()).isEqualTo("buy");
        assertThat(order.get("quantity").asInt()).isEqualTo(10);
        assertThat(order.get("total").decimalValue()).isEqualByComparingTo("1102.50");
        assertThat(order.get("runId").asString()).isEqualTo(id); // the run a person approved it in
    }

    @Test
    void a_denied_order_leaves_the_account_as_it_was() throws Exception {
        model.replies.add(call("call_1", "place_paper_order", order("buy", 10)));
        model.replies.add(answer("The order was declined."));
        String id = ask("Buy 10 ACME.");
        waitUntilSettled(id);

        send("POST", "/runs/" + id + "/approval", "{\"decision\": \"deny\"}");
        assertThat(waitUntilSettled(id).get("status").asString()).isEqualTo("answered");

        JsonNode after = portfolio();
        assertThat(after.get("positions")).isEmpty();
        assertThat(after.get("cash").decimalValue()).isEqualByComparingTo("100000.00");
        assertThat(JSON.readTree(send("GET", "/portfolio/orders", null).body()).get("orders"))
                .isEmpty();
    }

    @Test
    void an_order_over_the_size_limit_is_refused_without_asking_anyone() throws Exception {
        model.replies.add(call("call_1", "place_paper_order", order("buy", 5000)));
        model.replies.add(answer("That order is too big."));
        String id = ask("Buy 5000 ACME.");

        JsonNode run = waitUntilSettled(id);

        assertThat(run.get("status").asString()).isEqualTo("answered"); // never awaiting_approval
        JsonNode refused = run.get("steps").get(0).get("toolCalls").get(0);
        assertThat(refused.get("status").asString()).isEqualTo("DENIED");
        assertThat(refused.get("rule").asString()).isEqualTo("order-size");
        assertThat(refused.get("observation").asString())
                .contains("An order may be at most 1000 shares; this one is 5000.");
        assertThat(portfolio().get("positions")).isEmpty();
    }

    private static JsonObject order(String side, long quantity) {
        return JsonObject.builder()
                .put("symbol", "ACME")
                .put("side", side)
                .put("quantity", quantity)
                .build();
    }

    private JsonNode portfolio() throws Exception {
        HttpResponse<String> response = send("GET", "/portfolio", null);
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private String ask(String question) throws Exception {
        return JSON.readTree(send("POST", "/runs", "{\"question\": \"" + question + "\"}")
                        .body())
                .get("id")
                .asString();
    }

    private static ModelReply call(String callId, String tool, JsonObject arguments) {
        return new ModelReply(
                "fake-model",
                "",
                null,
                List.of(new ToolCall(callId, tool, arguments)),
                List.of(),
                FinishReason.TOOL_CALLS,
                new Usage(100, 5));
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
    private HttpResponse<String> send(String method, String path, @Nullable String body) throws Exception {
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
