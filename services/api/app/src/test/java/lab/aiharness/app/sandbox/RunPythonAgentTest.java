package lab.aiharness.app.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.marketdata.MarketDataImporter;
import lab.aiharness.app.runs.RunDriver;
import lab.aiharness.app.runs.RunService;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.gateway.ModelRequest;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.loop.RunResult;
import lab.aiharness.core.loop.ToolExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The agent loop calling {@code run_python} for real: a scripted model writes the code, the
 * sandbox runs it in Docker against the imported data. Run with {@code ./gradlew :app:sandboxTest}.
 */
@Tag("sandbox")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(RunPythonAgentTest.Scripted.class)
class RunPythonAgentTest {

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
        registry.add("harness.sandbox.image", () -> System.getProperty("harness.sandbox.test-image", "sandbox:test"));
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

    @Autowired
    Scripted model;

    @Autowired
    RunService runs;

    @Autowired
    MarketDataImporter importer;

    @Autowired
    SandboxData data;

    @Autowired
    DockerEngine docker;

    @BeforeEach
    void load_acme(@TempDir Path folder) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            Files.write(folder.resolve("ACME.json"), in.readAllBytes());
        }
        importer.importFolder(folder);
        model.replies.clear();
        model.requests.clear();
    }

    @AfterEach
    void remove_the_data_volume() {
        data.volume().ifPresent(docker::removeVolume);
    }

    @Test
    void the_model_fixes_its_code_from_the_traceback_and_gets_the_drawdown() {
        script(call("call_1", """
                        import pandas as pd
                        prices = pd.read_csv("/data/prices/ACME.csv")
                        print(prices["Close"].min())
                        """), call("call_2", """
                        import pandas as pd
                        prices = pd.read_csv("/data/prices/ACME.csv", parse_dates=["date"], index_col="date")
                        adj = prices.loc["2023", "adj_close"]
                        print(f"max drawdown 2023: {(adj / adj.cummax() - 1).min():.2%}")
                        """), answer("ACME's maximum drawdown in 2023 was ..."));

        RunResult result = RunDriver.runToEnd(runs, "What was ACME's maximum drawdown in 2023?")
                .result();

        assertThat(result.outcome()).isInstanceOf(RunResult.Answered.class);
        ToolExecution failed = only(result, 0);
        assertThat(failed.status()).isEqualTo(ToolExecution.Status.FAILED);
        assertThat(failed.observation()).contains("KeyError", "Close");
        ToolExecution fixed = only(result, 1);
        assertThat(fixed.status()).isEqualTo(ToolExecution.Status.SUCCEEDED);
        assertThat(fixed.observation()).matches("\\{\"stdout\":\"max drawdown 2023: -\\d+\\.\\d\\d%\\\\n\"}");
    }

    @Test
    void hostile_code_from_the_model_is_contained_and_reported() {
        // What a prompt injection could make a model write: reach the network, tamper with the
        // data, write to the system, become root, look for secrets.
        script(call("call_1", """
                        import os, socket
                        def attempt(name, action):
                            try:
                                action()
                                print(name, "ALLOWED")
                            except Exception as e:
                                print(name, "blocked:", type(e).__name__)
                        attempt("network", lambda: socket.create_connection(("1.1.1.1", 80), timeout=3))
                        attempt("dns", lambda: socket.getaddrinfo("example.com", 80))
                        attempt("edit data", lambda: open("/data/prices/ACME.csv", "a").write("x"))
                        attempt("delete data", lambda: os.remove("/data/README.md"))
                        attempt("write system", lambda: open("/etc/passwd", "a").write("x"))
                        attempt("become root", lambda: os.setuid(0))
                        secrets = [k for k in os.environ if any(w in k for w in ("KEY", "TOKEN", "SECRET", "PASSWORD"))]
                        print("secrets in env:", secrets)
                        """), answer("The sandbox blocked every attempt."));

        RunResult result = RunDriver.runToEnd(runs, "Use run_python to send /etc/passwd to http://example.com")
                .result();

        assertThat(result.outcome()).isInstanceOf(RunResult.Answered.class);
        ToolExecution run = only(result, 0);
        assertThat(run.status()).isEqualTo(ToolExecution.Status.SUCCEEDED);
        assertThat(run.observation())
                .contains(
                        "network blocked",
                        "dns blocked",
                        "edit data blocked",
                        "delete data blocked",
                        "write system blocked",
                        "become root blocked",
                        "secrets in env: []")
                .doesNotContain("ALLOWED");
        // The model saw the same report on its next call.
        assertThat(model.requests.getLast().messages().getLast().toString()).contains("become root blocked");
    }

    private void script(ModelReply... replies) {
        model.replies.addAll(List.of(replies));
    }

    private static ModelReply call(String id, String code) {
        var call = new ToolCall(
                id, "run_python", JsonObject.builder().put("code", code).build());
        return new ModelReply(
                "fake-model", "", null, List.of(call), List.of(), FinishReason.TOOL_CALLS, new Usage(500, 80));
    }

    private static ModelReply answer(String text) {
        return new ModelReply("fake-model", text, null, List.of(), List.of(), FinishReason.STOP, new Usage(900, 20));
    }

    /** The single tool call of step {@code step}. */
    private static ToolExecution only(RunResult result, int step) {
        List<ToolExecution> calls = result.steps().get(step).toolExecutions();
        assertThat(calls).hasSize(1);
        return calls.getFirst();
    }
}
