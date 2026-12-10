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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** POST /runs over real HTTP, with a scripted model in place of the gateway. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RunControllerTest.Scripted.class)
class RunControllerTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    /** Replaces the HTTP gateway: replies from a queue, and keeps every request. */
    @TestConfiguration
    static class Scripted {
        final Deque<ModelReply> replies = new ArrayDeque<>();
        final List<ModelRequest> requests = new ArrayList<>();

        @Bean
        @Primary
        ModelGateway scriptedGateway() {
            return request -> {
                requests.add(request);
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

        HttpResponse<String> response = post("{\"question\": \"  What was ACME's total return in 2023?  \"}");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode run = JSON.readTree(response.body());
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
                                .contains(
                                        "The market data covers 2022-12-30 to 2023-12-29 (a snapshot taken 2024-01-05).")
                                .doesNotContain("{{"));
        assertThat(model.requests.getFirst().tools()).hasSize(9);
        assertThat(model.requests.getLast().messages())
                .anySatisfy(m -> assertThat(m)
                        .isInstanceOfSatisfying(
                                ToolMessage.class, t -> assertThat(t.content()).contains("\"totalReturnPct\":27.50")));
    }

    @Test
    void a_run_that_hits_a_limit_is_still_a_200_that_says_why() throws Exception {
        model.replies.add(reply("", List.of(), FinishReason.LENGTH, new Usage(100, 4096)));

        HttpResponse<String> response = post("{\"question\": \"Write a novel about ACME.\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode run = JSON.readTree(response.body());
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
        JsonNode posted =
                JSON.readTree(post("{\"question\": \"What is ACME at?\"}").body());
        String id = posted.get("id").asString();

        HttpResponse<String> stored = get("/runs/" + id);
        HttpResponse<String> events = get("/runs/" + id + "/events");

        assertThat(stored.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(stored.body())).isEqualTo(posted); // the same run, read from Postgres
        assertThat(events.statusCode()).isEqualTo(200);
        List<String> types = new ArrayList<>();
        JSON.readTree(events.body())
                .forEach(event ->
                        types.add(event.get("seq") + " " + event.get("type").asString()));
        assertThat(types)
                .containsExactly(
                        "1 run.created", "2 model.replied", "3 tool.finished", "4 model.replied", "5 run.finished");
        JsonNode toolFinished = JSON.readTree(events.body()).get(2).get("data");
        assertThat(toolFinished.get("tool").asString()).isEqualTo("get_quote");
        assertThat(toolFinished.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(events.body()).doesNotContain("127.50"); // figures only, not what was said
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
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/runs"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
