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
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.marketdata.MarketDataImporter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole path with nothing faked on the Java side: POST /runs → agent loop → HTTP adapter →
 * the real Python gateway (its Docker image, playing a script instead of calling a model) →
 * the tools → Postgres. Run with {@code ./gradlew :app:endToEndTest}, which builds the image.
 */
@Tag("e2e")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"harness.worker.enabled=true", "harness.worker.poll-interval=50ms"})
class EndToEndTest {

    @SuppressWarnings("resource") // stopped by Testcontainers when the JVM exits
    static final GenericContainer<?> GATEWAY = new GenericContainer<>(
                    System.getProperty("harness.e2e.gateway-image", "ai-gateway:e2e"))
            .withEnv("AI_PROVIDER", "fake")
            .withEnv("AI_FAKE_SCRIPT", "/tmp/script.json")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("e2e/fake-script.json", 0644), "/tmp/script.json")
            .withExposedPorts(8100)
            .waitingFor(Wait.forHttp("/health").forStatusCode(200));

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
        GATEWAY.start();
        registry.add(
                "harness.gateway.base-url", () -> "http://" + GATEWAY.getHost() + ":" + GATEWAY.getMappedPort(8100));
    }

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @LocalServerPort
    int port;

    @Autowired
    MarketDataImporter importer;

    @TempDir
    Path folder;

    @Test
    void a_question_goes_through_the_python_gateway_and_the_tools_to_an_answer() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            Files.write(folder.resolve("ACME.json"), in.readAllBytes());
        }
        importer.importFolder(folder);

        HttpResponse<String> response = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/runs"))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(
                                        "{\"question\": \"What was ACME's total return in 2023?\"}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(202);
        JsonNode run = waitForEnd(JSON.readTree(response.body()).get("id").asString());
        assertThat(run.get("outcome").asString()).isEqualTo("answered");
        assertThat(run.get("answer").asString())
                .isEqualTo("ACME's total return in 2023 was 27.50%, dividends included.");

        Map<String, JsonNode> calls = new HashMap<>(); // by tool: rejected calls are reported first
        run.get("steps")
                .get(0)
                .get("toolCalls")
                .forEach(call -> calls.put(call.get("tool").asString(), call));
        assertThat(calls).containsOnlyKeys("get_prices", "get_news", "get_quote");
        // A valid call: Java ran the tool against Postgres.
        assertThat(calls.get("get_prices").get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(calls.get("get_prices").get("observation").asString()).contains("\"totalReturnPct\":27.50");
        // limit "1" (a string): Python repaired it to the integer the schema asks for.
        assertThat(calls.get("get_news").get("arguments").get("limit").isInt()).isTrue();
        assertThat(calls.get("get_news").get("status").asString()).isEqualTo("SUCCEEDED");
        // No symbol: Python rejected it against the schema; Java fed the problem back to the model.
        assertThat(calls.get("get_quote").get("status").asString()).isEqualTo("INVALID_ARGUMENTS");
        assertThat(calls.get("get_quote").get("observation").asString()).contains("symbol");
    }

    /** A background worker does the run; read it until it has finished. */
    private JsonNode waitForEnd(String id) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (System.nanoTime() < deadline) {
            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(
                            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/runs/" + id))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            JsonNode run = JSON.readTree(response.body());
            if (!Set.of("queued", "running").contains(run.get("status").asString())) {
                return run;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Run " + id + " didn't finish in 60 seconds");
    }
}
