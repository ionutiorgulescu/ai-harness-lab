package lab.aiharness.app.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The parts of the Docker client that need no Docker: the request body and the log format. */
class DockerEngineTest {

    private static final DockerEngine.ContainerSpec SPEC = new DockerEngine.ContainerSpec(
            "sandbox:test",
            List.of("python", "-I", "-c", "print(1)"),
            Map.of("lab.aiharness.sandbox", "true"),
            512,
            1.5,
            64,
            Map.of("/workspace", 64),
            List.of(new DockerEngine.Mount("harness-sandbox-data-1", "/data", true)));

    @Test
    @SuppressWarnings("unchecked")
    void every_lock_is_in_the_container_configuration() {
        Map<String, Object> body = DockerEngine.createBody(SPEC);
        Map<String, Object> host = (Map<String, Object>) body.get("HostConfig");

        assertThat(body)
                .containsEntry("Image", "sandbox:test")
                .containsEntry("Cmd", List.of("python", "-I", "-c", "print(1)"))
                .containsEntry("User", "10001:10001")
                .containsEntry("NetworkDisabled", true);
        assertThat(host)
                .containsEntry("NetworkMode", "none")
                .containsEntry("ReadonlyRootfs", true)
                .containsEntry("CapDrop", List.of("ALL"))
                .containsEntry("SecurityOpt", List.of("no-new-privileges"))
                .containsEntry("PidsLimit", 64)
                .containsEntry("Memory", 512L * 1024 * 1024)
                .containsEntry("MemorySwap", 512L * 1024 * 1024)
                .containsEntry("NanoCpus", 1_500_000_000L)
                .containsEntry("Tmpfs", Map.of("/workspace", "rw,size=64m,uid=10001,gid=10001,mode=0700"))
                .containsEntry("LogConfig", Map.of("Type", "none")) // output never written to disk
                .containsEntry(
                        "Mounts",
                        List.of(Map.of(
                                "Type",
                                "volume",
                                "Source",
                                "harness-sandbox-data-1",
                                "Target",
                                "/data",
                                "ReadOnly",
                                true)))
                .doesNotContainKeys("Binds", "Privileged", "CapAdd", "Devices"); // nothing from the host
    }

    @Test
    void the_log_stream_is_split_into_stdout_and_stderr() {
        byte[] stream = frames(frame(1, "hello "), frame(2, "oops\n"), frame(1, "world\n"));

        DockerEngine.Output output = DockerEngine.demultiplex(new ByteArrayInputStream(stream), 1024);

        assertThat(output).isEqualTo(new DockerEngine.Output("hello world\n", "oops\n", false));
    }

    @Test
    void each_stream_is_cut_at_the_limit() {
        byte[] stream = frames(frame(1, "a".repeat(30)), frame(2, "short"), frame(1, "b".repeat(30)));

        DockerEngine.Output output = DockerEngine.demultiplex(new ByteArrayInputStream(stream), 40);

        assertThat(output.stdout()).isEqualTo("a".repeat(30) + "b".repeat(10));
        assertThat(output.stderr()).isEqualTo("short");
        assertThat(output.truncated()).isTrue();
    }

    @Test
    void a_character_cut_in_half_becomes_a_replacement_character() {
        byte[] stream = frames(frame(1, "é")); // two bytes in UTF-8

        assertThat(DockerEngine.demultiplex(new ByteArrayInputStream(stream), 1).stdout())
                .isEqualTo("�");
    }

    @Test
    void docker_is_found_from_the_setting_then_the_environment_then_the_usual_sockets(@TempDir Path home)
            throws Exception {
        assertThat(SandboxConfiguration.dockerHost("tcp://docker:2375", "unix:///env.sock", home))
                .hasToString("tcp://docker:2375");
        assertThat(SandboxConfiguration.dockerHost("", "unix:///env.sock", home))
                .hasToString("unix:///env.sock");
        assertThat(SandboxConfiguration.dockerHost(null, null, home)).hasToString("unix:///var/run/docker.sock");

        Path desktop = home.resolve(".docker/run/docker.sock");
        java.nio.file.Files.createDirectories(desktop.getParent());
        java.nio.file.Files.createFile(desktop);
        assertThat(SandboxConfiguration.dockerHost(null, " ", home)).hasToString("unix://" + desktop);
    }

    private static byte[] frame(int stream, String text) {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(8 + payload.length)
                .put((byte) stream)
                .put(new byte[3])
                .putInt(payload.length)
                .put(payload)
                .array();
    }

    private static byte[] frames(byte[]... frames) {
        var out = new ByteArrayOutputStream();
        for (byte[] frame : frames) {
            out.writeBytes(frame);
        }
        return out.toByteArray();
    }
}
