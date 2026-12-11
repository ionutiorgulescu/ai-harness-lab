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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The data behind a report, over HTTP and checked against the contract: {@code GET /market/prices}
 * for the charts, and {@code GET /runs/{id}/sources} for the news links, which come from the
 * database by the ids the model saw, never from the model.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"harness.worker.enabled=true", "harness.worker.poll-interval=20ms"})
@DirtiesContext
@Import(ReportTest.ScriptedModel.class)
class ReportTest {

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

    @TempDir
    Path folder;

    @BeforeEach
    void acme() throws IOException {
        model.replies.clear();
        try (InputStream in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            Files.write(folder.resolve("ACME.json"), in.readAllBytes());
        }
        assertThat(importer.importFolder(folder).rejected()).isEmpty();
    }

    @Test
    void prices_come_back_for_the_period_oldest_first() throws Exception {
        HttpResponse<String> response = send("GET", "/market/prices?symbol=ACME&from=2023-01-01&to=2023-01-31", null);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode series = JSON.readTree(response.body());
        assertThat(series.get("symbol").asString()).isEqualTo("ACME");
        JsonNode prices = series.get("prices");
        assertThat(prices.size()).isPositive();
        assertThat(prices.get(0).get("date").asString()).isGreaterThanOrEqualTo("2023-01-01");
        assertThat(prices.get(prices.size() - 1).get("date").asString()).isLessThanOrEqualTo("2023-01-31");
        assertThat(prices.get(0).has("adjClose")).isTrue();
        assertThat(JSON.readTree(send("GET", "/market/prices?symbol=ACME&from=2030-01-01&to=2030-02-01", null)
                                .body())
                        .get("prices"))
                .isEmpty(); // no trading days: an empty series, not an error
    }

    @Test
    void a_bad_period_or_symbol_is_a_400_and_an_unknown_ticker_a_404() throws Exception {
        assertThat(send("GET", "/market/prices?symbol=ACME&from=2023-02-01&to=2023-01-01", null)
                        .statusCode())
                .isEqualTo(400); // backwards
        assertThat(send("GET", "/market/prices?symbol=ACME&from=2000-01-01&to=2023-01-01", null)
                        .statusCode())
                .isEqualTo(400); // over ten years
        assertThat(send("GET", "/market/prices?symbol=ACME&from=yesterday&to=2023-01-01", null)
                        .statusCode())
                .isEqualTo(400);
        assertThat(send("GET", "/market/prices?symbol=acme%3B&from=2023-01-01&to=2023-01-31", null)
                        .statusCode())
                .isEqualTo(400);
        assertThat(send("GET", "/market/prices?from=2023-01-01&to=2023-01-31", null)
                        .statusCode())
                .isEqualTo(400);
        assertThat(send("GET", "/market/prices?symbol=NOPE&from=2023-01-01&to=2023-01-31", null)
                        .statusCode())
                .isEqualTo(404);
    }

    @Test
    void the_news_a_run_read_is_listed_with_its_link_from_the_database() throws Exception {
        model.replies.add(call(
                "call_1", "get_news", JsonObject.builder().put("symbol", "ACME").build()));
        model.replies.add(answer("Acme shipped a new anvil."));
        String id = ask("What's new at ACME?");
        JsonNode run = waitUntilSettled(id);
        String seen = run.get("steps")
                .get(0)
                .get("toolCalls")
                .get(0)
                .get("observation")
                .asString();

        HttpResponse<String> response = send("GET", "/runs/" + id + "/sources", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(seen).contains("\"id\":\"n1\"").doesNotContain("example.com"); // the model saw the id, no link
        JsonNode article = JSON.readTree(response.body()).get("articles").get(0);
        assertThat(article.get("callId").asString()).isEqualTo("call_1");
        assertThat(article.get("symbol").asString()).isEqualTo("ACME");
        assertThat(article.get("title").asString()).isEqualTo("Acme ships a new anvil");
        assertThat(article.get("publisher").asString()).isEqualTo("Test Wire");
        assertThat(article.get("url").asString()).isEqualTo("https://example.com/acme");
        assertThat(article.get("domain").asString()).isEqualTo("example.com");
    }

    @Test
    void a_run_that_read_no_news_has_no_sources_and_an_unknown_run_is_a_404() throws Exception {
        model.replies.add(answer("Hello."));
        String id = ask("Hi?");
        waitUntilSettled(id);

        assertThat(JSON.readTree(send("GET", "/runs/" + id + "/sources", null).body())
                        .get("articles"))
                .isEmpty();
        assertThat(send("GET", "/runs/" + java.util.UUID.randomUUID() + "/sources", null)
                        .statusCode())
                .isEqualTo(404);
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
