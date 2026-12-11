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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import lab.aiharness.app.ApiContract;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.marketdata.MarketDataImporter;
import lab.aiharness.core.conversation.SystemMessage;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.conversation.ToolMessage;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.gateway.ModelRequest;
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
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The runs API over real HTTP, with the background workers on and a scripted model in place of
 * the gateway. Every response is checked against contracts/api.openapi.yaml ({@link ApiContract}). The context is closed afterwards, so its workers stop.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"harness.worker.enabled=true", "harness.worker.poll-interval=20ms"})
@DirtiesContext
@Import(RunControllerTest.Scripted.class)
class RunControllerTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    /**
     * Replaces the HTTP gateway: replies from a queue, and keeps every request. Called from the
     * worker threads, so thread-safe; {@code hold} keeps a call waiting until it is opened.
     */
    @TestConfiguration
    static class Scripted {
        final Deque<ModelReply> replies = new ConcurrentLinkedDeque<>();
        final List<ModelRequest> requests = new CopyOnWriteArrayList<>();
        volatile CountDownLatch hold = new CountDownLatch(0);

        @Bean
        @Primary
        ModelGateway scriptedGateway() {
            return request -> {
                requests.add(request);
                try {
                    hold.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return replies.removeFirst();
            };
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @LocalServerPort
    int port;

    @Autowired
    Scripted model;

    @Autowired
    MarketDataImporter importer;

    @TempDir
    Path folder;

    @BeforeEach
    void load_acme() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            Files.write(folder.resolve("ACME.json"), in.readAllBytes());
        }
        importer.importFolder(folder);
        model.replies.clear();
        model.requests.clear();
        model.hold = new CountDownLatch(0);
    }

    @Test
    void the_agent_calls_a_tool_then_answers() throws Exception {
        ToolCall call = new ToolCall(
                "call_1",
                "get_prices",
                JsonObject.builder()
                        .put("symbol", "ACME")
                        .put("from", "2023-01-01")
                        .put("to", "2023-12-31")
                        .build());
        model.replies.add(reply("", List.of(call), FinishReason.TOOL_CALLS, new Usage(500, 30)));
        model.replies.add(reply("ACME returned 27.50% in 2023.", List.of(), FinishReason.STOP, new Usage(900, 12)));

        JsonNode run = askAndWait("{\"question\": \"  What was ACME's total return in 2023?  \"}");

        assertThat(run.get("status").asString()).isEqualTo("answered");
        assertThat(run.get("outcome").asString()).isEqualTo("answered");
        assertThat(run.get("answer").asString()).isEqualTo("ACME returned 27.50% in 2023.");
        assertThat(run.get("usage").toString()).isEqualTo("{\"promptTokens\":1400,\"completionTokens\":42}");
        assertThat(run.has("stopReason")).isFalse(); // nulls are left out

        JsonNode toolCall = run.get("steps").get(0).get("toolCalls").get(0);
        assertThat(toolCall.get("tool").asString()).isEqualTo("get_prices");
        assertThat(toolCall.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(toolCall.get("arguments").get("symbol").asString()).isEqualTo("ACME");
        assertThat(toolCall.get("observation").asString()).contains("\"totalReturnPct\":27.50");

        // The model got the system prompt with this run's context, the tools, and on its second
        // call the tool's result.
        assertThat(model.requests.getFirst().messages().getFirst())
                .isInstanceOfSatisfying(
                        SystemMessage.class,
                        system -> assertThat(system.content())
                                .contains("Today is " + LocalDate.now(ZoneOffset.UTC) + ".")
                                .contains("The market data covers 2022-12-30 to 2023-12-29 (last fetched 2024-01-05)."
                                        + " Only the tickers in it can be answered.") // offline in tests
                                .doesNotContain("{{"));
        assertThat(model.requests.getFirst().tools()).hasSize(12); // market data, run_python and the paper account
        assertThat(model.requests.getLast().messages())
                .anySatisfy(m -> assertThat(m)
                        .isInstanceOfSatisfying(
                                ToolMessage.class, t -> assertThat(t.content()).contains("\"totalReturnPct\":27.50")));
    }

    @Test
    void a_run_that_hits_a_limit_is_stopped_and_says_why() throws Exception {
        model.replies.add(reply("", List.of(), FinishReason.LENGTH, new Usage(100, 4096)));

        JsonNode run = askAndWait("{\"question\": \"Write a novel about ACME.\"}");

        assertThat(run.get("status").asString()).isEqualTo("stopped");
        assertThat(run.get("outcome").asString()).isEqualTo("stopped");
        assertThat(run.get("stopReason").asString()).isEqualTo("TRUNCATED");
        assertThat(run.has("answer")).isFalse();
    }

    @Test
    void a_run_is_stored_and_can_be_read_back_with_its_events() throws Exception {
        ToolCall call = new ToolCall(
                "call_1",
                "get_quote",
                JsonObject.builder().put("symbol", "ACME").build());
        model.replies.add(reply("", List.of(call), FinishReason.TOOL_CALLS, new Usage(500, 30)));
        model.replies.add(reply("ACME is at $127.50.", List.of(), FinishReason.STOP, new Usage(900, 12)));
        JsonNode finished = askAndWait("{\"question\": \"What is ACME at?\"}");
        String id = finished.get("id").asString();

        HttpResponse<String> stored = get("/runs/" + id);
        HttpResponse<String> events = get("/runs/" + id + "/events");

        assertThat(stored.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(stored.body())).isEqualTo(finished);
        assertThat(events.statusCode()).isEqualTo(200);
        List<String> types = new ArrayList<>();
        JSON.readTree(events.body())
                .forEach(event ->
                        types.add(event.get("seq") + " " + event.get("type").asString()));
        assertThat(types)
                .containsExactly(
                        "1 run.created",
                        "2 model.started",
                        "3 model.replied",
                        "4 tool.started",
                        "5 tool.finished",
                        "6 model.started",
                        "7 model.replied",
                        "8 run.finished");
        JsonNode toolFinished = JSON.readTree(events.body()).get(4).get("data");
        assertThat(toolFinished.get("tool").asString()).isEqualTo("get_quote");
        assertThat(toolFinished.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(events.body()).doesNotContain("127.50"); // figures only, not what was said
    }

    @Test
    void a_question_is_accepted_at_once_and_answered_in_the_background() throws Exception {
        model.hold = new CountDownLatch(1); // the model is slow
        model.replies.add(reply("Hello.", List.of(), FinishReason.STOP, new Usage(100, 2)));

        HttpResponse<String> response = post("{\"question\": \"Hi?\"}");

        assertThat(response.statusCode()).isEqualTo(202);
        JsonNode queued = JSON.readTree(response.body());
        String id = queued.get("id").asString();
        assertThat(queued.get("status").asString()).isEqualTo("queued");
        assertThat(response.headers().firstValue("location")).hasValue("/runs/" + id);
        model.hold.countDown();
        assertThat(waitForEnd(id).get("answer").asString()).isEqualTo("Hello.");
    }

    @Test
    void a_run_can_be_cancelled_once_and_then_it_is_finished() throws Exception {
        model.hold = new CountDownLatch(1); // the model is thinking
        model.replies.add(reply("Too late.", List.of(), FinishReason.STOP, new Usage(100, 2)));
        String id =
                JSON.readTree(post("{\"question\": \"Hi?\"}").body()).get("id").asString();
        while (model.requests.isEmpty()) {
            Thread.sleep(10); // until a worker is in the model call
        }

        HttpResponse<String> cancelled = postTo("/runs/" + id + "/cancel", "");
        model.hold.countDown();
        HttpResponse<String> again = postTo("/runs/" + id + "/cancel", "");
        HttpResponse<String> unknown = postTo("/runs/" + UUID.randomUUID() + "/cancel", "");

        assertThat(cancelled.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(cancelled.body()).get("status").asString()).isEqualTo("cancelled");
        assertThat(again.statusCode()).isEqualTo(409);
        assertThat(again.headers().firstValue("content-type")).hasValue("application/problem+json");
        assertThat(unknown.statusCode()).isEqualTo(404);
        Thread.sleep(200); // the worker's late save is refused...
        JsonNode run = JSON.readTree(get("/runs/" + id).body());
        assertThat(run.get("status").asString()).isEqualTo("cancelled"); // ...so it stays cancelled
        assertThat(run.has("answer")).isFalse();
    }

    @Test
    void a_finished_run_can_be_hidden_from_the_list_and_still_read() throws Exception {
        model.replies.add(reply("Hello.", List.of(), FinishReason.STOP, new Usage(100, 2)));
        String finished = askAndWait("{\"question\": \"Hide me?\"}").get("id").asString();
        model.hold = new CountDownLatch(1); // the next run stays running
        model.replies.add(reply("Later.", List.of(), FinishReason.STOP, new Usage(100, 2)));
        String going = JSON.readTree(post("{\"question\": \"Still going?\"}").body())
                .get("id")
                .asString();

        HttpResponse<String> hidden = delete("/runs/" + finished);
        HttpResponse<String> again = delete("/runs/" + finished);
        HttpResponse<String> notYet = delete("/runs/" + going);
        HttpResponse<String> unknown = delete("/runs/" + UUID.randomUUID());
        model.hold.countDown();
        waitForEnd(going);

        assertThat(hidden.statusCode()).isEqualTo(204);
        assertThat(again.statusCode()).isEqualTo(204);
        assertThat(notYet.statusCode()).isEqualTo(409);
        assertThat(notYet.headers().firstValue("content-type")).hasValue("application/problem+json");
        assertThat(unknown.statusCode()).isEqualTo(404);
        JsonNode listed = JSON.readTree(get("/runs?limit=50").body()).get("items");
        assertThat(listed.valueStream().map(run -> run.get("id").asString()))
                .contains(going)
                .doesNotContain(finished);
        JsonNode run = JSON.readTree(get("/runs/" + finished).body()); // the record is kept
        assertThat(run.get("answer").asString()).isEqualTo("Hello.");
        assertThat(run.has("hiddenAt")).isTrue();
        assertThat(JSON.readTree(get("/runs/" + going).body()).has("hiddenAt")).isFalse();
    }

    @Test
    void the_same_idempotency_key_gives_the_same_run_and_starts_nothing_new() throws Exception {
        model.replies.add(reply("Hello.", List.of(), FinishReason.STOP, new Usage(100, 2)));
        String key = "retry-" + UUID.randomUUID();

        HttpResponse<String> first = post("{\"question\": \"Hi?\"}", key);
        HttpResponse<String> again = post("{\"question\": \"  Hi?  \"}", key); // the same question
        HttpResponse<String> other = post("{\"question\": \"Bye?\"}", key);
        HttpResponse<String> blank = post("{\"question\": \"Hi?\"}", " ");

        String id = JSON.readTree(first.body()).get("id").asString();
        assertThat(first.statusCode()).isEqualTo(202);
        assertThat(first.headers().firstValue("idempotent-replayed")).isEmpty();
        assertThat(again.statusCode()).isEqualTo(202);
        assertThat(JSON.readTree(again.body()).get("id").asString()).isEqualTo(id);
        assertThat(again.headers().firstValue("idempotent-replayed")).hasValue("true");
        assertThat(other.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(other.body()).get("detail").asString())
                .isEqualTo("Idempotency key '" + key + "' was already used for a different question");
        assertThat(blank.statusCode()).isEqualTo(400);
        waitForEnd(id);
        assertThat(model.requests).hasSize(1); // one run, one model call
    }

    @Test
    void a_blank_or_over_long_key_is_a_problem_response_and_starts_nothing() throws Exception {
        model.replies.add(reply("Hello.", List.of(), FinishReason.STOP, new Usage(100, 2)));
        HttpResponse<String> blank = post("{\"question\": \"Hi?\"}", "   ");
        HttpResponse<String> tooLong = post("{\"question\": \"Hi?\"}", "k".repeat(256));
        HttpResponse<String> longest = post("{\"question\": \"Hi?\"}", "k".repeat(255));

        for (HttpResponse<String> rejected : List.of(blank, tooLong)) {
            assertThat(rejected.statusCode()).isEqualTo(400);
            assertThat(rejected.headers().firstValue("content-type")).hasValue("application/problem+json");
        }
        assertThat(longest.statusCode()).isEqualTo(202);
        waitForEnd(JSON.readTree(longest.body()).get("id").asString());
        assertThat(model.requests).hasSize(1); // only the valid request started a run
    }

    @Test
    void the_same_key_sent_ten_times_at_once_starts_one_run() throws Exception {
        model.replies.add(reply("Hello.", List.of(), FinishReason.STOP, new Usage(100, 2)));
        String key = "burst-" + UUID.randomUUID();
        List<Future<HttpResponse<String>>> responses = new ArrayList<>();

        try (var clients = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 10; i++) {
                responses.add(clients.submit(() -> post("{\"question\": \"Hi?\"}", key)));
            }
        }

        Set<String> ids = new HashSet<>();
        for (Future<HttpResponse<String>> response : responses) {
            assertThat(response.get().statusCode()).isEqualTo(202);
            ids.add(JSON.readTree(response.get().body()).get("id").asString());
        }
        assertThat(ids).hasSize(1);
        waitForEnd(ids.iterator().next());
        assertThat(model.requests).hasSize(1);
    }

    @Test
    void the_event_stream_sends_each_event_as_it_happens_and_then_closes() throws Exception {
        model.hold = new CountDownLatch(1);
        ToolCall call = new ToolCall(
                "call_1",
                "get_quote",
                JsonObject.builder().put("symbol", "ACME").build());
        model.replies.add(reply("", List.of(call), FinishReason.TOOL_CALLS, new Usage(500, 30)));
        model.replies.add(reply("ACME is at $127.50.", List.of(), FinishReason.STOP, new Usage(900, 12)));
        String id = JSON.readTree(post("{\"question\": \"What is ACME at?\"}").body())
                .get("id")
                .asString();

        HttpResponse<Stream<String>> stream = openStream(id, null); // opened before anything happened
        model.hold.countDown();
        List<String> lines = stream.body().toList(); // ends when the server closes the stream

        assertThat(stream.statusCode()).isEqualTo(200);
        assertThat(stream.headers().firstValue("content-type").orElseThrow()).startsWith("text/event-stream");
        assertThat(ids(lines)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8");
        assertThat(lines.stream().filter(line -> line.startsWith("event:")))
                .containsExactly(
                        "event:run.created",
                        "event:model.started",
                        "event:model.replied",
                        "event:tool.started",
                        "event:tool.finished",
                        "event:model.started",
                        "event:model.replied",
                        "event:run.finished");
        assertThat(lines) // jsonb keeps keys in its own order, so look for the field
                .anyMatch(line -> line.startsWith("data:") && line.contains("\"callId\":\"call_1\""));
        // Each message is the whole event, as GET /runs/{id}/events gives it (the contract's RunEvent).
        List<String> data = lines.stream()
                .filter(line -> line.startsWith("data:"))
                .map(line -> line.substring("data:".length()))
                .toList();
        assertThat(data).hasSize(8);
        assertThat(JSON.readTree(data.getFirst()).get("seq").asInt()).isEqualTo(1);
        assertThat(JSON.readTree(data.getFirst()).get("type").asString()).isEqualTo("run.created");
        assertThat(JSON.readTree(data.getLast()).has("createdAt")).isTrue();
        assertThat(JSON.readTree(data.getLast()).get("data").get("status").asString())
                .isEqualTo("answered");
    }

    @Test
    void a_client_that_reconnects_gets_only_what_it_missed() throws Exception {
        model.replies.add(reply("Hello.", List.of(), FinishReason.STOP, new Usage(100, 2)));
        String id =
                JSON.readTree(post("{\"question\": \"Hi?\"}").body()).get("id").asString();
        waitForEnd(id);

        List<String> rest = openStream(id, "1").body().toList();
        List<String> none = openStream(id, "4").body().toList();
        HttpResponse<Stream<String>> unknown = openStream(UUID.randomUUID().toString(), null);

        assertThat(ids(rest)).containsExactly("2", "3", "4"); // model.started, model.replied, run.finished
        assertThat(ids(none)).isEmpty();
        assertThat(unknown.statusCode()).isEqualTo(404);
    }

    private HttpResponse<Stream<String>> openStream(String id, @Nullable String lastEventId)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/runs/" + id + "/events/stream"))
                .header("Accept", "text/event-stream")
                .timeout(Duration.ofSeconds(10));
        if (lastEventId != null) {
            request.header("Last-Event-ID", lastEventId);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofLines());
    }

    private static List<String> ids(List<String> lines) {
        return lines.stream()
                .filter(line -> line.startsWith("id:"))
                .map(line -> line.substring(3))
                .toList();
    }

    @Test
    void an_unknown_run_is_a_404_problem_and_a_bad_id_a_400() throws Exception {
        HttpResponse<String> unknown = get("/runs/" + UUID.randomUUID());
        HttpResponse<String> unknownEvents = get("/runs/" + UUID.randomUUID() + "/events");
        HttpResponse<String> badId = get("/runs/not-a-uuid");

        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(unknown.headers().firstValue("content-type")).hasValue("application/problem+json");
        assertThat(JSON.readTree(unknown.body()).get("detail").asString()).startsWith("No run with id ");
        assertThat(unknownEvents.statusCode()).isEqualTo(404);
        assertThat(badId.statusCode()).isEqualTo(400);
    }

    @Test
    void runs_are_listed_newest_first_a_page_at_a_time() throws Exception {
        model.replies.add(reply("Hello.", List.of(), FinishReason.STOP, new Usage(100, 2)));
        model.replies.add(reply("Hi again.", List.of(), FinishReason.STOP, new Usage(120, 3)));
        String older = askAndWait("{\"question\": \"Hi?\"}").get("id").asString();
        String newer = askAndWait("{\"question\": \"Hi again?\"}").get("id").asString();

        HttpResponse<String> first = get("/runs?limit=1");
        JsonNode page = JSON.readTree(first.body());
        HttpResponse<String> second =
                get("/runs?limit=1&cursor=" + page.get("next").asString());

        assertThat(first.statusCode()).isEqualTo(200);
        JsonNode summary = page.get("items").get(0);
        assertThat(summary.get("id").asString()).isEqualTo(newer);
        assertThat(summary.get("question").asString()).isEqualTo("Hi again?");
        assertThat(summary.get("status").asString()).isEqualTo("answered");
        assertThat(summary.get("steps").asInt()).isEqualTo(1);
        assertThat(summary.get("tokens").asInt()).isEqualTo(123);
        assertThat(summary.has("finishedAt")).isTrue();
        assertThat(JSON.readTree(second.body()).get("items").get(0).get("id").asString())
                .isEqualTo(older);
    }

    @Test
    void a_bad_page_size_or_cursor_is_a_400_problem() throws Exception {
        for (String query : List.of("limit=0", "limit=51", "limit=ten", "cursor=not-a-cursor")) {
            HttpResponse<String> response = get("/runs?" + query);

            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(response.headers().firstValue("content-type")).as(query).hasValue("application/problem+json");
        }
    }

    @Test
    void a_blank_question_is_a_problem_response() throws Exception {
        HttpResponse<String> response = post("{\"question\": \"   \"}");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("content-type")).hasValue("application/problem+json");
        assertThat(model.requests).isEmpty();
    }

    private static ModelReply reply(String content, List<ToolCall> calls, FinishReason finish, Usage usage) {
        return new ModelReply("fake-model", content, null, calls, List.of(), finish, usage);
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .GET()
                .build();
        return ApiContract.check(
                request.method(), HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()));
    }

    /** POSTs a question, expects 202, and waits for the run to end. */
    private JsonNode askAndWait(String body) throws IOException, InterruptedException {
        HttpResponse<String> response = post(body);
        assertThat(response.statusCode()).isEqualTo(202);
        return waitForEnd(JSON.readTree(response.body()).get("id").asString());
    }

    /** Reads the run until a worker has finished it. */
    private JsonNode waitForEnd(String id) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            JsonNode run = JSON.readTree(get("/runs/" + id).body());
            if (!Set.of("queued", "running").contains(run.get("status").asString())) {
                return run;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Run " + id + " didn't finish in 10 seconds");
    }

    private HttpResponse<String> delete(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .DELETE()
                .build();
        return ApiContract.check(
                request.method(), HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()));
    }

    private HttpResponse<String> post(String body) throws IOException, InterruptedException {
        return postTo("/runs", body);
    }

    private HttpResponse<String> post(String body, String idempotencyKey) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/runs"))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", idempotencyKey)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return ApiContract.check(
                request.method(), HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()));
    }

    private HttpResponse<String> postTo(String path, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return ApiContract.check(
                request.method(), HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()));
    }
}
