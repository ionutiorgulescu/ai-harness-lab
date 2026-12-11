package lab.aiharness.app.restart;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import lab.aiharness.app.TestDatabase;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The block's promise, tested for real: the service is killed with SIGKILL in the middle of a run
 * (no shutdown hooks, nothing saved on the way out), a new process starts, and the run finishes
 * with every saved piece kept and the side effect done once. The run is killed twice: while it
 * waits for a person to approve its trade, and while the approved trade runs. The service runs as its own process
 * ({@link RestartTestApp}) against Testcontainers' Postgres and the Python gateway's image playing
 * a script. Run with {@code ./gradlew :app:restartTest}.
 */
@Tag("restart")
class RestartTest {

    @SuppressWarnings("resource") // stopped by Testcontainers when the JVM exits
    static final GenericContainer<?> GATEWAY = new GenericContainer<>(
                    System.getProperty("harness.e2e.gateway-image", "ai-gateway:e2e"))
            .withEnv("AI_PROVIDER", "fake")
            .withEnv("AI_FAKE_SCRIPT", "/tmp/script.json")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("restart/fake-script.json", 0644), "/tmp/script.json")
            .withExposedPorts(8100)
            .waitingFor(Wait.forHttp("/health").forStatusCode(200));

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final List<Process> PROCESSES = new ArrayList<>();

    @AfterAll
    static void stop_every_process() {
        PROCESSES.forEach(Process::destroyForcibly);
    }

    @Test
    void killed_mid_run_and_restarted_the_run_finishes_and_the_trade_is_recorded_once() throws Exception {
        GATEWAY.start();
        int firstPort = freePort();
        Process first = start("first", firstPort, Duration.ZERO);
        String key = "restart-" + UUID.randomUUID();

        HttpResponse<String> posted = post(firstPort, key);
        assertThat(posted.statusCode()).isEqualTo(202);
        String id = JSON.readTree(posted.body()).get("id").asString();

        // A client follows the run. The model asks for a trade, which waits for a person...
        List<String> seenFirst = new CopyOnWriteArrayList<>();
        Thread client = Thread.ofVirtual().start(() -> follow(firstPort, id, null, seenFirst));
        waitFor(() -> status(firstPort, id).equals("awaiting_approval"), Duration.ofSeconds(60), "the pause");
        waitFor(() -> events(seenFirst).contains("approval.requested"), Duration.ofSeconds(5), "the client");
        // ...and while nobody has decided, the process is killed.
        kill(first, client);

        // The pause survives: a new process (with a slow broker) finds the run still waiting.
        int secondPort = freePort();
        Process second = start("second", secondPort, Duration.ofMinutes(5));
        assertThat(status(secondPort, id)).isEqualTo("awaiting_approval");
        assertThat(trades(id)).isZero();
        List<String> seenSecond = new CopyOnWriteArrayList<>();
        String lastFirst = ids(seenFirst).getLast();
        client = Thread.ofVirtual().start(() -> follow(secondPort, id, lastFirst, seenSecond));

        // A person approves it there. The trade is recorded and, while the broker is slow, the
        // process is killed again.
        assertThat(approve(secondPort, id).statusCode()).isEqualTo(200);
        waitFor(() -> trades(id) == 1, Duration.ofSeconds(60), "the trade to be recorded");
        kill(second, client);

        // A third process takes the run over once the dead one's lease runs out, and finishes it.
        int thirdPort = freePort();
        start("third", thirdPort, Duration.ZERO);
        List<String> seenThird = new ArrayList<>();
        List<String> idsSoFar = new ArrayList<>(ids(seenFirst));
        idsSoFar.addAll(ids(seenSecond));
        follow(thirdPort, id, idsSoFar.getLast(), seenThird); // the client reconnects

        // The client saw every event exactly once, in order, across the three processes.
        List<String> allIds = new ArrayList<>(idsSoFar);
        allIds.addAll(ids(seenThird));
        assertThat(allIds)
                .containsExactlyElementsOf(IntStream.rangeClosed(1, allIds.size())
                        .mapToObj(Integer::toString)
                        .toList());
        List<String> allEvents = new ArrayList<>(events(seenFirst));
        allEvents.addAll(events(seenSecond));
        allEvents.addAll(events(seenThird));
        assertThat(allEvents) // one model.replied before the kills: that reply wasn't asked for again
                .containsExactly(
                        "run.created",
                        "model.started",
                        "model.replied",
                        "approval.requested", // the first process pauses the run, and is killed
                        "approval.decided", // a person approves it on the second
                        "tool.started", // the second process starts the trade and is killed
                        "tool.started", // the third one takes it over
                        "tool.finished",
                        "model.started",
                        "model.replied",
                        "run.finished");
        // Each announcement says who did it: another process, on the second try.
        List<JsonNode> toolStarted = new ArrayList<>();
        get(thirdPort, "/runs/" + id + "/events").forEach(event -> {
            if (event.get("type").asString().equals("tool.started")) {
                toolStarted.add(event.get("data"));
            }
        });
        assertThat(toolStarted).extracting(data -> data.get("attempt").asInt()).containsExactly(1, 2);
        assertThat(toolStarted.get(0).get("worker").asString())
                .isNotEqualTo(toolStarted.get(1).get("worker").asString());

        JsonNode run = get(thirdPort, "/runs/" + id);
        assertThat(run.get("status").asString()).isEqualTo("answered");
        assertThat(run.get("answer").asString()).isEqualTo("Bought 10 KO on paper.");
        // The model was asked twice in all: its first reply, saved before the kills, was kept.
        assertThat(run.get("steps")).hasSize(2);
        JsonNode trade = run.get("steps").get(0).get("toolCalls").get(0);
        assertThat(trade.get("tool").asString()).isEqualTo("record_trade");
        assertThat(trade.get("status").asString()).isEqualTo("SUCCEEDED");
        // The tool ran again (its result was never saved) with the same key, and knew it.
        assertThat(trade.get("observation").asString()).contains("already recorded by an earlier try");
        assertThat(trades(id)).isEqualTo(1);

        // The client's retry of the original request, to the new process: the same run.
        HttpResponse<String> retried = post(thirdPort, key);
        assertThat(JSON.readTree(retried.body()).get("id").asString()).isEqualTo(id);
        assertThat(retried.headers().firstValue("idempotent-replayed")).hasValue("true");
    }

    /** SIGKILL: no shutdown hooks, nothing saved on the way out. The client's stream ends. */
    private static void kill(Process process, Thread client) throws InterruptedException {
        process.destroyForcibly();
        assertThat(process.waitFor()).isEqualTo(137); // 128 + 9: killed by SIGKILL
        client.join(Duration.ofSeconds(10));
    }

    private static String status(int port, String id) {
        try {
            return get(port, "/runs/" + id).get("status").asString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static HttpResponse<String> approve(int port, String id) throws IOException, InterruptedException {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/runs/" + id + "/approval"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"decision\": \"approve\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** Starts the service as a separate JVM and waits until it is healthy. */
    private static Process start(String name, int port, Duration brokerDelay) throws Exception {
        List<String> command = new ArrayList<>(List.of(
                ProcessHandle.current().info().command().orElseThrow(), // this JVM's java
                "-cp",
                System.getProperty("harness.restart.classpath"),
                RestartTestApp.class.getName(),
                "--server.port=" + port,
                "--harness.gateway.base-url=http://" + GATEWAY.getHost() + ":" + GATEWAY.getMappedPort(8100),
                "--harness.worker.lease=3s", // a dead process's runs are picked up 3 s later
                "--harness.worker.heartbeat=1s",
                "--harness.worker.poll-interval=100ms",
                "--restart.broker-delay=" + brokerDelay.toMillis() + "ms"));
        command.addAll(List.of(TestDatabase.arguments()));
        Path log = Path.of("build", "restart", name + ".log");
        Files.createDirectories(log.getParent());
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        PROCESSES.add(process);
        waitFor(
                () -> process.isAlive() && healthy(port),
                Duration.ofSeconds(90),
                "the " + name + " process to start (log: " + log.toAbsolutePath() + ")");
        return process;
    }

    /** Reads the run's event stream into {@code lines} until it closes or the server dies. */
    private static void follow(int port, String id, @Nullable String lastEventId, List<String> lines) {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/runs/" + id + "/events/stream"))
                .header("Accept", "text/event-stream");
        if (lastEventId != null) {
            request.header("Last-Event-ID", lastEventId);
        }
        try {
            HTTP.send(request.build(), HttpResponse.BodyHandlers.ofLines())
                    .body()
                    .forEach(lines::add);
        } catch (IOException | UncheckedIOException e) {
            // The server died mid-stream.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<String> ids(List<String> lines) {
        return lines.stream()
                .filter(line -> line.startsWith("id:"))
                .map(line -> line.substring(3))
                .toList();
    }

    private static List<String> events(List<String> lines) {
        return lines.stream()
                .filter(line -> line.startsWith("event:"))
                .map(line -> line.substring(6))
                .toList();
    }

    private static int trades(String runId) {
        try (Connection db = TestDatabase.connection();
                var statement = db.prepareStatement("""
                        select count(*) from information_schema.tables where table_name = 'test_trades'
                        """);
                ResultSet table = statement.executeQuery()) {
            table.next();
            if (table.getInt(1) == 0) {
                return 0;
            }
            try (var count = db.prepareStatement("select count(*) from test_trades where idempotency_key like ?")) {
                count.setString(1, runId + ":%");
                try (ResultSet rows = count.executeQuery()) {
                    rows.next();
                    return rows.getInt(1);
                }
            }
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpResponse<String> post(int port, String key) throws IOException, InterruptedException {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/runs"))
                        .header("Content-Type", "application/json")
                        .header("Idempotency-Key", key)
                        .POST(HttpRequest.BodyPublishers.ofString("{\"question\": \"Buy 10 KO on paper.\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode get(int port, String path) throws IOException, InterruptedException {
        return JSON.readTree(HTTP.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                                .build(),
                        HttpResponse.BodyHandlers.ofString())
                .body());
    }

    private static boolean healthy(int port) {
        try {
            return HTTP.send(
                                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/actuator/health"))
                                            .build(),
                                    HttpResponse.BodyHandlers.discarding())
                            .statusCode()
                    == 200;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void waitFor(BooleanSupplier condition, Duration limit, String what) throws InterruptedException {
        long deadline = System.nanoTime() + limit.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Gave up waiting for " + what);
            }
            Thread.sleep(100);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
