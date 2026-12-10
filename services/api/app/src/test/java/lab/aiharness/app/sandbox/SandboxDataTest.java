package lab.aiharness.app.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lab.aiharness.app.config.SandboxProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The data volume against real Docker: what a run sees at /data, and when a new volume is made.
 * Run with {@code ./gradlew :app:sandboxTest}.
 */
@Tag("sandbox")
class SandboxDataTest {

    private static final String IMAGE = System.getProperty("harness.sandbox.test-image", "sandbox:test");
    private static final SandboxProperties PROPERTIES =
            new SandboxProperties(null, IMAGE, Duration.ofSeconds(10), 256, 1.0, 64, 16, 10_240);
    private static final DockerEngine DOCKER = SandboxConfiguration.engine(PROPERTIES);

    /** Volumes made by these tests, removed at the end. */
    private static final Set<String> CREATED = new HashSet<>();

    private final Files files = new Files();
    private final SandboxData data = new SandboxData(DOCKER, files, IMAGE);
    private final SandboxRunner sandbox = new SandboxRunner(DOCKER, PROPERTIES, data);

    @AfterAll
    static void clean_up() throws Exception {
        CREATED.forEach(DOCKER::removeVolume);
        assertThat(DOCKER.containersWithLabel(SandboxRunner.LABEL)).isEmpty();
        DOCKER.close();
    }

    @Test
    void the_data_can_be_read_but_not_changed() {
        files.set("v1", Map.of("prices/ACME.csv", "date,adj_close\n2022-12-30,98\n2023-12-29,124.95\n"));

        Execution run = sandbox.run("""
                import os, pandas as pd
                prices = pd.read_csv("/data/prices/ACME.csv", parse_dates=["date"], index_col="date")
                print(f"return {prices.adj_close.iloc[-1] / prices.adj_close.iloc[0] - 1:.2%}")
                print("files", sorted(os.listdir("/data")))
                for path in ("/data/prices/ACME.csv", "/data/new.csv"):
                    try:
                        open(path, "a").write("1")
                        print("WRITTEN", path)
                    except OSError as error:
                        print("refused", error.strerror)
                """);
        track();

        assertThat(run.stderr()).isEmpty();
        assertThat(run.stdout())
                .contains("return 27.50%")
                .contains("files ['.complete', 'prices']")
                .doesNotContain("WRITTEN")
                .contains("refused Read-only file system");
    }

    @Test
    void the_same_data_keeps_its_volume() {
        files.set("v1", Map.of("a.csv", "1\n"));
        String first = data.volume().orElseThrow();
        assertThat(data.volume()).hasValue(first);

        // A new fingerprint with the same content: the same volume, found by its hash.
        files.set("v2", Map.of("a.csv", "1\n"));
        assertThat(data.volume()).hasValue(first);
        track();
    }

    @Test
    void new_data_gets_a_new_volume_and_the_old_one_is_removed() {
        files.set("v1", Map.of("a.csv", "old\n"));
        String old = data.volume().orElseThrow();
        track();

        files.set("v2", Map.of("a.csv", "new\n"));
        String fresh = data.volume().orElseThrow();
        track();

        assertThat(fresh).isNotEqualTo(old);
        assertThat(DOCKER.volumesWithLabel(SandboxData.LABEL)).contains(fresh).doesNotContain(old);
        assertThat(sandbox.run("print(open('/data/a.csv').read())").stdout()).isEqualTo("new\n\n");
    }

    @Test
    void a_volume_deleted_outside_the_service_is_made_again() {
        files.set("v1", Map.of("a.csv", "kept\n"));
        String volume = data.volume().orElseThrow();
        assertThat(DOCKER.removeVolume(volume)).isTrue();

        assertThat(sandbox.run("print(open('/data/a.csv').read())").stdout()).isEqualTo("kept\n\n");
        track();
    }

    @Test
    void without_data_there_is_no_data_folder() {
        files.set(null, Map.of());

        assertThat(sandbox.run("import os; print(os.path.exists('/data'))").stdout())
                .isEqualTo("False\n");
    }

    private void track() {
        data.volume().ifPresent(CREATED::add);
    }

    /** Files the test sets; the fingerprint is whatever the test says. */
    private static final class Files implements SandboxFiles {

        private Optional<String> fingerprint = Optional.empty();
        private Map<String, byte[]> files = Map.of();

        void set(String fingerprint, Map<String, String> files) {
            this.fingerprint = Optional.ofNullable(fingerprint);
            var bytes = new java.util.TreeMap<String, byte[]>();
            files.forEach((path, text) -> bytes.put(path, text.getBytes(StandardCharsets.UTF_8)));
            this.files = bytes;
        }

        @Override
        public Optional<String> fingerprint() {
            return fingerprint;
        }

        @Override
        public Map<String, byte[]> files() {
            return files;
        }
    }
}
