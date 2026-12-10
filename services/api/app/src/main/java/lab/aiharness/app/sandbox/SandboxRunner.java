package lab.aiharness.app.sandbox;

import com.github.dockerjava.transport.DockerHttpClient.Response;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lab.aiharness.app.config.SandboxProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs a piece of Python in a fresh, locked-down container and reports how it went (ADR 0014).
 *
 * <p>One container per call: created, attached to (its output is read live), started, waited for
 * (killed if it runs out of time), and always removed, so nothing carries over from one call to
 * the next.
 */
public class SandboxRunner implements PythonSandbox {

    /** Every sandbox container carries this label, so leftovers can be found. */
    public static final String LABEL = "lab.aiharness.sandbox";

    /**
     * The code is passed as one command-line argument, and Linux caps one argument at 128 KiB.
     * Half of that is far more than any analysis needs.
     */
    public static final int MAX_CODE_BYTES = 64 * 1024;

    /** Where the data is mounted, read-only. */
    static final String DATA = "/data";

    /** How long to wait for a killed container to stop. */
    private static final Duration KILL_GRACE = Duration.ofSeconds(10);

    private static final Logger log = LoggerFactory.getLogger(SandboxRunner.class);

    private final DockerEngine docker;
    private final SandboxProperties properties;
    private final SandboxData data;

    SandboxRunner(DockerEngine docker, SandboxProperties properties, SandboxData data) {
        this.docker = docker;
        this.properties = properties;
        this.data = data;
    }

    /**
     * Runs {@code code} with {@code python -I -c}, with the current data at {@code /data}
     * (read-only; absent when no data has been imported).
     *
     * @throws IllegalArgumentException if the code is blank, too long or contains a NUL character
     * @throws SandboxException if the sandbox itself fails (Docker unreachable, image missing)
     */
    @Override
    public Execution run(String code) {
        check(code);
        long started = System.nanoTime();
        String id = docker.create(spec(code));
        try (Response attached = docker.attach(id)) {
            // Reads the output while the code runs, on its own virtual thread.
            var output =
                    new FutureTask<>(() -> DockerEngine.demultiplex(attached.getBody(), properties.outputLimitBytes()));
            Thread.ofVirtual().name("sandbox-output-" + id.substring(0, 12)).start(output);
            docker.start(id);
            // The wait call blocks until the container stops, so it runs on its own virtual
            // thread; this one waits for it with a time limit (like Promise.race with a timer).
            var exit = new FutureTask<>(() -> docker.await(id));
            Thread.ofVirtual().name("sandbox-wait-" + id.substring(0, 12)).start(exit);
            boolean timedOut = false;
            int exitCode;
            try {
                exitCode = exit.get(properties.timeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                timedOut = true;
                docker.kill(id);
                exitCode = exit.get(KILL_GRACE.toMillis(), TimeUnit.MILLISECONDS);
            }
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
            boolean outOfMemory = !timedOut && docker.oomKilled(id);
            // The output stream ends when the container stops.
            DockerEngine.Output printed = output.get(KILL_GRACE.toMillis(), TimeUnit.MILLISECONDS);
            var execution = new Execution(
                    exitCode, printed.stdout(), printed.stderr(), timedOut, outOfMemory, printed.truncated(), elapsed);
            // Code written by the model: logged by length only, like every prompt.
            log.info(
                    "Sandbox {} ran {} bytes of code: exit {}{}{}{} in {} ms",
                    id.substring(0, 12),
                    code.getBytes(StandardCharsets.UTF_8).length,
                    exitCode,
                    timedOut ? ", timed out" : "",
                    outOfMemory ? ", out of memory" : "",
                    printed.truncated() ? ", output cut" : "",
                    elapsed.toMillis());
            return execution;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SandboxException("Interrupted while the sandbox was running", e);
        } catch (ExecutionException | TimeoutException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof SandboxException sandbox) {
                throw sandbox;
            }
            throw new SandboxException("The sandbox did not stop: " + cause.getMessage(), cause);
        } finally {
            remove(id);
        }
    }

    private DockerEngine.ContainerSpec spec(String code) {
        return new DockerEngine.ContainerSpec(
                properties.image(),
                // -I (isolated): ignores PYTHON* environment variables and the current folder, so
                // nothing but the image decides what Python loads.
                List.of("python", "-I", "-c", code),
                Map.of(LABEL, "true"),
                properties.memoryMb(),
                properties.cpus(),
                properties.pids(),
                Map.of("/workspace", properties.workspaceMb(), "/tmp", 16),
                data.volume()
                        .map(v -> List.of(new DockerEngine.Mount(v, DATA, true)))
                        .orElse(List.of()));
    }

    private static void check(String code) {
        if (code.isBlank()) {
            throw new IllegalArgumentException("The code is empty");
        }
        int bytes = code.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_CODE_BYTES) {
            throw new IllegalArgumentException(
                    "The code is " + bytes + " bytes; the limit is " + MAX_CODE_BYTES + ": write shorter code");
        }
        if (code.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("The code contains a NUL character");
        }
    }

    /** Never throws: a failed clean-up is logged, and must not hide the run's own result. */
    private void remove(String id) {
        try {
            docker.remove(id);
        } catch (RuntimeException e) {
            log.warn("Sandbox {} could not be removed: {}", id.substring(0, 12), e.getMessage());
        }
    }
}
