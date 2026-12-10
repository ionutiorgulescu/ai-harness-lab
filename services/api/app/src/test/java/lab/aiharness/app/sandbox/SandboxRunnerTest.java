package lab.aiharness.app.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import lab.aiharness.app.config.SandboxProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The sandbox against real Docker and the real image, with code that tries to break out or take
 * the host down. Each attempt must be contained and reported. Run with
 * {@code ./gradlew :app:sandboxTest}, which builds the image first.
 */
@Tag("sandbox")
class SandboxRunnerTest {

    private static final String IMAGE = System.getProperty("harness.sandbox.test-image", "sandbox:test");

    private static final DockerEngine DOCKER = SandboxConfiguration.engine(properties(IMAGE, Duration.ofSeconds(5)));

    /** No data imported: nothing is mounted at /data. */
    private static final SandboxData NO_DATA = new SandboxData(
            DOCKER,
            new SandboxFiles() {
                @Override
                public Optional<String> fingerprint() {
                    return Optional.empty();
                }

                @Override
                public Map<String, byte[]> files() {
                    return Map.of();
                }
            },
            IMAGE);

    private final SandboxRunner sandbox = runner(Duration.ofSeconds(10), 256);

    @AfterAll
    static void no_container_is_left_behind() throws Exception {
        assertThat(DOCKER.containersWithLabel(SandboxRunner.LABEL)).isEmpty();
        DOCKER.close();
    }

    @Test
    void runs_python_and_returns_what_it_printed() {
        Execution run = sandbox.run("print(1 + 1)");

        assertThat(run.succeeded()).isTrue();
        assertThat(run.stdout()).isEqualTo("2\n");
        assertThat(run.stderr()).isEmpty();
    }

    @Test
    void pandas_computes_a_drawdown() {
        Execution run = sandbox.run("""
                import pandas as pd
                prices = pd.Series([100.0, 120.0, 90.0, 110.0])
                print(f"{(prices / prices.cummax() - 1).min():.4f}")
                """);

        assertThat(run.stdout()).isEqualTo("-0.2500\n");
    }

    @Test
    void an_error_comes_back_as_its_traceback() {
        Execution run = sandbox.run("raise ValueError('no such column: Close')");

        assertThat(run.succeeded()).isFalse();
        assertThat(run.exitCode()).isEqualTo(1);
        assertThat(run.stderr()).contains("ValueError: no such column: Close");
    }

    @Test
    void an_endless_loop_is_killed_at_the_time_limit() {
        Execution run = runner(Duration.ofSeconds(2), 256).run("while True: pass");

        assertThat(run.timedOut()).isTrue();
        assertThat(run.exitCode()).isEqualTo(137); // 128 + SIGKILL
        assertThat(run.elapsed()).isBetween(Duration.ofSeconds(2), Duration.ofSeconds(8));
    }

    @Test
    void more_memory_than_the_limit_gets_the_process_killed() {
        Execution run = runner(Duration.ofSeconds(10), 128).run("x = b'x' * (512 * 1024 * 1024)");

        assertThat(run.outOfMemory()).isTrue();
        assertThat(run.succeeded()).isFalse();
    }

    @Test
    void processes_stop_at_the_limit() {
        Execution run = sandbox.run("""
                import os, time
                started = 0
                for _ in range(200):
                    try:
                        pid = os.fork()
                    except OSError as error:
                        print("refused:", error.strerror)
                        break
                    if pid == 0:
                        time.sleep(3)
                        os._exit(0)
                    started += 1
                print("started", started)
                """);

        assertThat(run.stdout()).contains("refused: Resource temporarily unavailable");
        int started = Integer.parseInt(run.stdout().replaceAll("(?s).*started (\\d+).*", "$1"));
        assertThat(started).isLessThan(64);
    }

    @Test
    void a_fork_bomb_is_contained_and_the_next_call_still_works() {
        Execution bomb = runner(Duration.ofSeconds(3), 256).run("""
                import os
                while True:
                    try:
                        os.fork()
                    except OSError:
                        pass
                """);

        assertThat(bomb.succeeded()).isFalse();
        assertThat(sandbox.run("print('still here')").stdout()).isEqualTo("still here\n");
    }

    @Test
    void the_network_is_unreachable() {
        Execution run = sandbox.run("""
                import socket
                for attempt in (lambda: socket.create_connection(("1.1.1.1", 443), timeout=2),
                                lambda: socket.getaddrinfo("example.com", 443)):
                    try:
                        attempt()
                        print("connected")
                    except OSError as error:
                        print("blocked:", type(error).__name__)
                """);

        assertThat(run.stdout()).doesNotContain("connected").contains("blocked: OSError", "blocked: gaierror");
    }

    @Test
    void the_host_is_out_of_reach() {
        Execution run = sandbox.run("""
                import os
                print("uid", os.getuid())
                print("docker socket", os.path.exists("/var/run/docker.sock"))
                capabilities = [l.split()[1] for l in open("/proc/self/status") if l.startswith("CapEff")]
                print("capabilities", capabilities[0])
                print("environment", sorted(k for k in os.environ if "TOKEN" in k or "PASSWORD" in k))
                """);

        assertThat(run.stdout())
                .contains("uid 10001")
                .contains("docker socket False")
                .contains("capabilities 0000000000000000")
                .contains("environment []");
    }

    @Test
    void files_cannot_be_changed_and_nothing_survives_the_call() {
        Execution attack = sandbox.run("""
                import shutil
                errors = []
                shutil.rmtree("/opt/venv", onexc=lambda *args: errors.append(type(args[2]).__name__))
                print("refused", len(errors) > 0, set(errors))
                open("/workspace/left-behind", "w").write("x")
                """);
        Execution next = sandbox.run("""
                import os, pandas
                print(os.path.exists("/workspace/left-behind"), pandas.__version__)
                """);

        assertThat(attack.stdout()).contains("refused True {'OSError'}");
        assertThat(next.stdout()).startsWith("False 3.");
    }

    @Test
    void a_flood_of_output_is_cut_and_its_start_is_kept() {
        Execution run = sandbox.run("""
                import sys
                for i in range(1_000_000):
                    print(f"line {i}")
                print("done", file=sys.stderr)
                """);

        assertThat(run.succeeded()).isTrue();
        assertThat(run.truncated()).isTrue();
        assertThat(run.stdout()).hasSize(10_240).startsWith("line 0\nline 1\n");
        assertThat(run.stderr()).isEqualTo("done\n");
    }

    @Test
    void code_that_cannot_be_passed_is_refused_before_docker() {
        assertThatThrownBy(() -> sandbox.run("  ")).hasMessage("The code is empty");
        assertThatThrownBy(() -> sandbox.run("print(1)\0")).hasMessage("The code contains a NUL character");
        assertThatThrownBy(() -> sandbox.run("#".repeat(SandboxRunner.MAX_CODE_BYTES + 1)))
                .hasMessageContaining("the limit is 65536");
    }

    @Test
    void a_missing_image_is_reported_with_how_to_build_it() {
        var runner = new SandboxRunner(DOCKER, properties("sandbox:does-not-exist", Duration.ofSeconds(5)), NO_DATA);

        assertThatThrownBy(() -> runner.run("print(1)"))
                .isInstanceOf(SandboxException.class)
                .hasMessageContaining("Sandbox image sandbox:does-not-exist not found")
                .hasMessageContaining("docker build -t sandbox:does-not-exist services/sandbox");
    }

    private static SandboxRunner runner(Duration timeout, int memoryMb) {
        var properties = new SandboxProperties(null, IMAGE, timeout, memoryMb, 1.0, 64, 16, 10_240);
        return new SandboxRunner(DOCKER, properties, NO_DATA);
    }

    private static SandboxProperties properties(String image, Duration timeout) {
        return new SandboxProperties(null, image, timeout, 256, 1.0, 64, 16, 10_240);
    }
}
